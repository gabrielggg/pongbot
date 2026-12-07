/*--------------------------------------------------------------------------------------------------------------------------------------------------------
 * Pongbot firmware: pan/tilt steppers, a ball turret driven by the slider stepper, a ball switch and two DC motors on a PCA9685.
 *
 * - Pan and tilt run at 1/8 step (precision). The step mode can be changed with the 'm' command.
 * - The slider stepper runs at full step (maximum torque per step) and turns the ball turret. For each ball it turns until the ball switch
 *   reports the ball fired, however far that is, stops for a while, then turns again.
 * - 'x' feeds balls at the current pan position with a fixed stop time. A side program ('p', e.g. p353-2) fires a number of balls at the
 *   left, center and right pan positions; a shot program ('n', 'a', 'g') fires at any pan and tilt with its own wheel speeds. Both run
 *   at a set rate: the turret's stop time after each ball is worked out from it.
 * - The turret and pan/tilt take turns, because they share the drivers' step-mode pins (see "Shared micro-step pins").
 * - The two launcher wheels can turn either way: the speed difference between the top and bottom wheel gives the ball its spin.
 *
 * See panTiltMount.h for the pin map, the mechanical constants and the list of serial commands.
 *--------------------------------------------------------------------------------------------------------------------------------------------------------*/

#include "panTiltMount.h"
#include <Iibrary.h> //printi() helpers: https://github.com/isaac879/Iibrary
#include <AccelStepper.h> //http://www.airspayce.com/mikem/arduino/AccelStepper/
#include <EEPROM.h>
#include <Wire.h>
#include <Adafruit_PWMServoDriver.h>

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Hardware                                                                                                                                               */
/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/

#define PCA9685_ADDRESS 0x40
#define PCA9685_PWM_FREQUENCY 1000 //Hz

//PCA9685 channels connected to the DC motor drivers' IN1/IN2 inputs
#define DC_MOTOR_1_IN1 0
#define DC_MOTOR_1_IN2 1
#define DC_MOTOR_2_IN1 2
#define DC_MOTOR_2_IN2 3
#define DC_MOTOR_3_IN1 4 //Former turret motor, replaced by the slider stepper: kept switched off
#define DC_MOTOR_3_IN2 5

#define PWM_MAX 4095 //The PCA9685's full duty
#define DC_MOTOR_MAX_PWM 2048 //The wheels never go above half power: stronger makes the robot vibrate too much

static AccelStepper stepper_pan(AccelStepper::DRIVER, PIN_STEP_PAN, PIN_DIRECTION_PAN);
static AccelStepper stepper_tilt(AccelStepper::DRIVER, PIN_STEP_TILT, PIN_DIRECTION_TILT);
static AccelStepper stepper_slider(AccelStepper::DRIVER, PIN_STEP_SLIDER, PIN_DIRECTION_SLIDER);

static Adafruit_PWMServoDriver pca(PCA9685_ADDRESS);

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Settings saved to EEPROM with the 'U' command                                                                                                          */
/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/

struct Settings {
    int16_t panTiltStepMode;
    float panMaxSpeed; //degrees/second
    float tiltMaxSpeed; //degrees/second
    float sliderMaxSpeed; //mm/second at the turret rim
    uint8_t invertPan;
    uint8_t invertTilt;
    uint8_t invertSlider;
};

//Editing a default here makes the next boot replace the saved settings with the new defaults.
static const Settings DEFAULT_SETTINGS = {
    DEFAULT_PAN_TILT_STEP_MODE, //panTiltStepMode
    2000.0, //panMaxSpeed
    2000.0, //tiltMaxSpeed
    100.0, //sliderMaxSpeed: one turret turn in 5.8 s, like the old DC turret motor. Low enough for close to full motor torque.
    0, //invertPan
    0, //invertTilt
    0 //invertSlider
};

static Settings settings = DEFAULT_SETTINGS;

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Runtime state                                                                                                                                          */
/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/

static bool enable_state = false; //The stepper drivers start off: pan and tilt can be turned by hand until calibrated

//Pan and tilt only count from home once 'h' has said the robot is there, so until then nothing that moves the robot runs:
//pan, tilt, programs, feeding and the wheels. False at power-on, and again whenever the motors are turned off, since the
//robot can then be moved by hand.
static bool calibrated = false;

static float pan_steps_per_degree = 0; //Depend on the pan/tilt step mode, set by applyPanTiltScaling()
static float tilt_steps_per_degree = 0;

static const float SLIDER_STEPS_PER_MILLIMETRE = (STEPPER_STEPS_PER_REV * SLIDER_STEP_MODE * SLIDER_GEAR_RATIO) / (PI * SLIDER_WHEEL_DIAMETER_MM);

//Shared micro-step pins
static bool slider_owns_step_mode_pins = false;

//Ball switch
#define BALL_SWITCH_RELEASE_MS 20 //After a press, the switch must read released this long before the next press counts
#define BALL_SWITCH_BLIP_US 500 //Shorter readings of "pressed" (electrical noise) don't hold up re-arming after a press, and don't count by themselves
#define BALL_SWITCH_WAIT_NOTE_MS 1000 //The turret has waited this long for the switch to be released: say so, once
#define BALL_SWITCH_LEARN_MS 100 //How long the switch is read at power-on and at 'h' to learn the level it rests at

static volatile bool ball_switch_armed = false; //A press now counts as a ball
static volatile bool ball_switch_event = false; //A ball was reported and hasn't been handled yet
static bool ball_switch_release_timing = false;
static unsigned long ball_switch_released_since = 0;
static bool ball_switch_reads_pressed = false; //As last read by updateBallSwitch()
static volatile uint8_t ball_switch_pressed_level = LOW; //What D2 reads while the switch is pressed: the other level from the one it rests at
static unsigned long ball_switch_presses = 0; //Presses counted since power-on, for the report
static unsigned long ball_switch_pressed_since_us = 0;
static unsigned long feed_switch_wait_since_ms = 0; //When the turret started waiting for the switch to be released
static bool feed_switch_waiting = false;
static bool feed_switch_wait_noted = false;

//Ball feeding
#define MAX_FEED_PAUSE_MS 30000L
#define MAX_PROGRAM_SECONDS_PER_BALL 60.0
#define PAN_SIDE_STEPS 400L //Pan positions of the side program: left = -400, center = 0 (home, on the table's center line), right = +400 pan steps from home. At 1/8 step 400 steps are 10.6 degrees, so left is -10.6 and right +10.6
#define PAN_AFTER_BALL_DELAY_MS 250 //Wait after the last ball of a step before pan and tilt move to the next step
#define WHEEL_SPIN_UP_MS 1000 //Wait after a shot changes the wheel speeds, before its first ball
#define MAX_PROGRAM_STEPS 16
#define MAX_SHOT_POSITION 3000L //Largest pan or tilt position a shot can ask for, in steps from home

enum FeedMode {
    FEED_OFF,
    FEED_CONTINUOUS, //'x': balls at the current pan position, fixed stop time
    FEED_PROGRAM //A side program ('p') or a shot program ('g'): steps fired in turn, one ball every program_period_ms
};

enum FeedState {
    FEED_WAITING, //Turret stopped until feed_next_search_ms
    FEED_SEARCHING, //Turret turning until the ball switch reports a ball
    FEED_STEP_DELAY, //Program: waiting PAN_AFTER_BALL_DELAY_MS before aiming at the next step
    FEED_STEP_MOVING //Program: pan (and tilt) moving to the next step
};

//A program is a list of steps, fired in order and then from the start again. A step aims pan and fires a number of balls there;
//a shot program's steps also set the tilt and the two wheels.
struct ProgramStep {
    int16_t pan; //Pan position, steps from home
    int16_t tilt; //Tilt position, 't' steps from home (shot program)
    int16_t top; //Wheel speeds, -4095..4095 (shot program)
    int16_t bottom;
    uint8_t balls; //1..9
    uint8_t side; //0 = left, 1 = center, 2 = right (side program)
};

static FeedMode feed_mode = FEED_OFF;
static FeedState feed_state = FEED_WAITING;
static unsigned long feed_pause_ms = 500; //'x': turret stop after each ball
static unsigned long feed_next_search_ms = 0; //When the turret may start turning for the next ball
static unsigned long feed_search_start_ms = 0;
static long turret_search_ahead_steps = 0; //How far ahead of the turret its target is kept while it searches, see keepTurretSearching()
static unsigned long feed_last_ball_ms = 0;
static float feed_move_ms = 0; //Average time the turret turns for one ball, updated after every ball
static float feed_move_speed = 0; //Turret speed feed_move_ms belongs to
static bool feed_first_ball = false; //The turret may have stopped anywhere before the first ball, so that one isn't averaged in
static unsigned long balls_fired = 0; //Since feeding started

static ProgramStep program_steps[MAX_PROGRAM_STEPS];
static uint8_t program_step_count = 0;
static bool program_is_shots = false; //The steps are a shot program ('n', 'a', 'g') rather than a side program ('p')
static uint8_t program_counts[3] = {0, 0, 0}; //Side program: balls at the left, center and right
static unsigned long program_period_ms = 2000;
static uint8_t program_step = 0; //Step being fired
static uint8_t program_step_balls = 0; //Balls fired at this step in this round
static unsigned long feed_wheels_ready_ms = 0; //When the wheels have spun up after a shot changed them

//Serial command reader
#define SERIAL_COMMAND_IDLE_MS 50 //A command ends at '\n' / '\r', or once no byte has come for this long
#define LEGACY_PACKET_BYTES 6
#define LEGACY_PACKET_TIMEOUT_MS 50

static char command_instruction = 0; //0 = waiting for the next command
static char command_value[MAX_STRING_LENGTH + 1];
static uint8_t command_value_length = 0;
static uint8_t command_skip_bytes = 0; //Bytes of a legacy binary packet still to discard
static bool command_too_long = false; //Characters were dropped: the command is rejected rather than run cut short
static unsigned long command_last_byte_ms = 0;

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Unit conversions                                                                                                                                       */
/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/

static float panDegreesToSteps(float degrees){
    return degrees * pan_steps_per_degree;
}

static float tiltDegreesToSteps(float degrees){
    return degrees * tilt_steps_per_degree;
}

static float panStepsToDegrees(float steps){
    return steps / pan_steps_per_degree;
}

static float tiltStepsToDegrees(float steps){
    return steps / tilt_steps_per_degree;
}

static float sliderMillimetresToSteps(float mm){
    return mm * SLIDER_STEPS_PER_MILLIMETRE;
}

static float sliderStepsToMillimetres(float steps){
    return steps / SLIDER_STEPS_PER_MILLIMETRE;
}

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Shared micro-step pins                                                                                                                                 */
/*                                                                                                                                                        */
/* MS1..MS3 go to all three A4988 drivers, so the drivers can't be set to different step modes at the same time. The pins are shared out instead:         */
/*  - pan and tilt own them by default, set to settings.panTiltStepMode (1/8);                                                                            */
/*  - the slider borrows them, set to SLIDER_STEP_MODE (full step), while the turret turns.                                                               */
/* An A4988 only applies a new MSx value on its next STEP rising edge, so a driver that is not being stepped ignores the change. It is safe as long as    */
/* pan/tilt are never stepped while the slider has the pins and the slider is never stepped while it doesn't: mainLoopIteration() enforces this.         */
/* The slider driver only ever steps at full step, so it always sits on a full-step position, which every step mode shares.                              */
/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/

static bool isValidStepMode(int mode){
    return mode == FULL_STEP || mode == HALF_STEP || mode == QUARTER_STEP || mode == EIGHTH_STEP || mode == SIXTEENTH_STEP;
}

static void writeStepModePins(int mode){
    //A4988 truth table: full = LLL, 1/2 = HLL, 1/4 = LHL, 1/8 = HHL, 1/16 = HHH
    digitalWrite(PIN_MS1, (mode == HALF_STEP || mode == EIGHTH_STEP || mode == SIXTEENTH_STEP) ? HIGH : LOW);
    digitalWrite(PIN_MS2, (mode == QUARTER_STEP || mode == EIGHTH_STEP || mode == SIXTEENTH_STEP) ? HIGH : LOW);
    digitalWrite(PIN_MS3, (mode == SIXTEENTH_STEP) ? HIGH : LOW);
}

static bool panTiltMoving(void){
    return stepper_pan.isRunning() || stepper_tilt.isRunning();
}

//Gives the pins to the slider at full step. Fails while pan or tilt still have steps to make.
static bool claimStepModePinsForSlider(void){
    if(slider_owns_step_mode_pins) return true;
    if(panTiltMoving()) return false;
    writeStepModePins(SLIDER_STEP_MODE);
    slider_owns_step_mode_pins = true;
    return true;
}

static void returnStepModePinsToPanTilt(void){
    if(!slider_owns_step_mode_pins) return;
    writeStepModePins(settings.panTiltStepMode);
    slider_owns_step_mode_pins = false;
}

static void applyPanTiltScaling(void){
    pan_steps_per_degree = (STEPPER_STEPS_PER_REV * settings.panTiltStepMode * PAN_GEAR_RATIO) / 360.0;
    tilt_steps_per_degree = (STEPPER_STEPS_PER_REV * settings.panTiltStepMode * TILT_GEAR_RATIO) / 360.0;
    stepper_pan.setMaxSpeed(panDegreesToSteps(settings.panMaxSpeed));
    stepper_tilt.setMaxSpeed(tiltDegreesToSteps(settings.tiltMaxSpeed));
    stepper_pan.setAcceleration(panDegreesToSteps(PAN_ACCELERATION));
    stepper_tilt.setAcceleration(tiltDegreesToSteps(TILT_ACCELERATION));
}

//Changes the pan/tilt step mode only. The slider stays at full step.
static void setPanTiltStepMode(int newMode){
    if(!isValidStepMode(newMode)){
        printi(F("Invalid step mode... Enter a 1, 2, 4, 8, 16 for corresponding step mode.\n"));
        return;
    }
    float stepRatio = (float)newMode / (float)settings.panTiltStepMode;
    settings.panTiltStepMode = newMode;
    if(!slider_owns_step_mode_pins){
        writeStepModePins(newMode); //Otherwise applied when the slider hands the pins back
    }
    //Keep the same physical position in the new step units
    stepper_pan.setCurrentPosition(lround(stepper_pan.currentPosition() * stepRatio));
    stepper_tilt.setCurrentPosition(lround(stepper_tilt.currentPosition() * stepRatio));
    applyPanTiltScaling();
    printi(F("Set to "), newMode, F(" step mode.\n"));
}

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Pan / tilt                                                                                                                                             */
/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/

static void panMoveSteps(long steps){
    stepper_pan.moveTo(stepper_pan.targetPosition() + steps);
}

//The highest tilt, in steps from home in the current step mode: TILT_MAX_EIGHTH_STEPS at 1/8 step.
static long tiltMaxSteps(){
    return TILT_MAX_EIGHTH_STEPS * settings.panTiltStepMode / 8;
}

//Tilt stays between home and tiltMaxSteps(). On pongbot home is where the gun rests on its stop at power-on, and pushing
//past the stop would make the motor skip steps and lose its position; above t700 (at 1/8 step) the gun points too far
//up. The robot counts tilt the other way round from 't', so positions at or below 0 are at or above home.
static void tiltMoveSteps(long steps){
    long target = stepper_tilt.targetPosition() - steps; //Positive values turn the tilt motor backwards
    if(target > 0) target = 0;
    if(target < -tiltMaxSteps()) target = -tiltMaxSteps();
    stepper_tilt.moveTo(target);
}

static void setPanInverted(bool invert){
    printi(F("Pan inversion: "), (int)invert);
    settings.invertPan = invert;
    stepper_pan.setPinsInverted(invert, false, false);
}

static void setTiltInverted(bool invert){
    printi(F("Tilt inversion: "), (int)invert);
    settings.invertTilt = invert;
    stepper_tilt.setPinsInverted(invert, false, false);
}

static void setSliderInverted(bool invert){
    printi(F("Slider inversion: "), (int)invert);
    settings.invertSlider = invert;
    stepper_slider.setPinsInverted(invert, false, false);
}

static void toggleSteppersEnabled(void){
    enable_state = !enable_state;
    digitalWrite(PIN_ENABLE, enable_state ? LOW : HIGH);
    if(enable_state){
        printi(F("Motors enabled.\n"));
    }
    else{
        printi(F("Motors disabled.\n"));
    }
}

static void printNotCalibrated(void){
    printi(F("Not calibrated: put the robot at home and send h.\n"));
}

//Anything that moves the robot asks this first: until 'h', it says why not and refuses
static bool calibratedOrRefuse(void){
    if(!calibrated) printNotCalibrated();
    return calibrated;
}

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Launcher wheels (DC motors on the PCA9685)                                                                                                             */
/*                                                                                                                                                        */
/* 'b' sets the bottom wheel (DC motor 1) and 'B' the top wheel (DC motor 2), from -2048 to 2048: DC_MOTOR_MAX_PWM keeps them at half power at most,      */
/* since stronger makes the robot vibrate too much. Positive values turn a wheel the way it has always turned (IN2 driven, IN1 low); negative values turn */
/* it the opposite way (IN1 driven), for stronger spin. Topspin: top wheel faster than the bottom one; backspin: the other way round. A motor that has to */
/* change direction is braked for DC_MOTOR_REVERSE_BRAKE_MS first, so the driver never has to reverse a motor that is still spinning fast.                */
/*                                                                                                                                                        */
/* About 500 is the least that starts a wheel turning by itself. So a wheel asked for DC_MOTOR_KICK_UP_TO (650) or less from standstill (or after         */
/* braking) gets DC_MOTOR_KICK_PWM for DC_MOTOR_KICK_MS first, to break it loose, and then drops to what it was asked for. The kick fits in the           */
/* WHEEL_SPIN_UP_MS a shot program waits after changing the wheels, and the replies don't change: they say what the wheel was asked for.                  */
/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/

#define DC_MOTOR_REVERSE_BRAKE_MS 500
#define DC_MOTOR_KICK_UP_TO 650 //A wheel started at this speed or less gets a kick first: about 500 is the least that starts one by itself
#define DC_MOTOR_KICK_PWM 800 //The kick...
#define DC_MOTOR_KICK_MS 200 //...lasts this long, then the wheel drops to what it was asked for
#define PCA9685_FULL_ON 4096 //An "on" time of 4096 sets the channel fully on

struct DcMotor {
    uint8_t in1;
    uint8_t in2;
    int16_t speed; //What the motor is set to now: -DC_MOTOR_MAX_PWM..DC_MOTOR_MAX_PWM, 0 = coasting
    int16_t pendingSpeed; //Applied when braking ends
    bool braking;
    bool kicking; //Driven at DC_MOTOR_KICK_PWM to start it, until DC_MOTOR_KICK_MS after kickStart
    unsigned long brakeStart;
    unsigned long kickStart;
};

static DcMotor bottom_wheel = {DC_MOTOR_1_IN1, DC_MOTOR_1_IN2, 0, 0, false, false, 0, 0};
static DcMotor top_wheel = {DC_MOTOR_2_IN1, DC_MOTOR_2_IN2, 0, 0, false, false, 0, 0};

static void writeDcMotor(uint8_t in1, uint8_t in2, int speed){
    if(speed > 0){
        pca.setPWM(in1, 0, 0);
        pca.setPWM(in2, 0, (uint16_t)speed);
    }
    else if(speed < 0){
        pca.setPWM(in2, 0, 0);
        pca.setPWM(in1, 0, (uint16_t)(-speed));
    }
    else{ //Coast
        pca.setPWM(in1, 0, 0);
        pca.setPWM(in2, 0, 0);
    }
}

static bool needsKick(long speed){
    return speed != 0 && speed >= -DC_MOTOR_KICK_UP_TO && speed <= DC_MOTOR_KICK_UP_TO;
}

//Starts a motor from standstill: a slow speed gets a kick first, to break the wheel loose
static void startDcMotor(DcMotor &motor, int speed, unsigned long now){
    motor.speed = speed;
    motor.kicking = needsKick(speed);
    if(motor.kicking){
        motor.kickStart = now;
        writeDcMotor(motor.in1, motor.in2, speed > 0 ? DC_MOTOR_KICK_PWM : -DC_MOTOR_KICK_PWM);
    }
    else{
        writeDcMotor(motor.in1, motor.in2, speed);
    }
}

//Returns true if the motor has to brake before it can turn the new way
static bool setDcMotorSpeed(DcMotor &motor, long speed){
    speed = constrain(speed, -DC_MOTOR_MAX_PWM, DC_MOTOR_MAX_PWM);
    if(motor.braking){
        motor.pendingSpeed = speed;
        return true;
    }
    if((speed > 0 && motor.speed < 0) || (speed < 0 && motor.speed > 0)){
        pca.setPWM(motor.in1, PCA9685_FULL_ON, 0); //Both inputs on: the driver brakes the motor
        pca.setPWM(motor.in2, PCA9685_FULL_ON, 0);
        motor.braking = true;
        motor.kicking = false;
        motor.brakeStart = millis();
        motor.pendingSpeed = speed;
        motor.speed = 0;
        return true;
    }
    if(motor.speed == 0){
        startDcMotor(motor, speed, millis());
    }
    else if(motor.kicking && needsKick(speed)){
        motor.speed = speed; //Still being kicked loose: drops to the new speed when the kick ends
    }
    else{
        motor.kicking = false;
        motor.speed = speed;
        writeDcMotor(motor.in1, motor.in2, speed);
    }
    return false;
}

static void updateDcMotor(DcMotor &motor, unsigned long now){
    if(motor.braking && now - motor.brakeStart >= DC_MOTOR_REVERSE_BRAKE_MS){
        motor.braking = false;
        startDcMotor(motor, motor.pendingSpeed, now); //Braked to a standstill
    }
    else if(motor.kicking && now - motor.kickStart >= DC_MOTOR_KICK_MS){
        motor.kicking = false;
        writeDcMotor(motor.in1, motor.in2, motor.speed);
    }
}

static int dcMotorTarget(const DcMotor &motor){
    return motor.braking ? motor.pendingSpeed : motor.speed;
}

static void handleWheelCommand(DcMotor &motor, long speed){
    speed = constrain(speed, -DC_MOTOR_MAX_PWM, DC_MOTOR_MAX_PWM);
    if(speed != 0 && !calibratedOrRefuse()) return; //Stopping a wheel always works
    bool braking = setDcMotorSpeed(motor, speed);
    printi((&motor == &top_wheel) ? F("Top motor: ") : F("Bottom motor: "), speed, braking ? F(" (braking first)\n") : F("\n"));
}

static void stopDcMotors(void){
    DcMotor *wheels[2] = {&bottom_wheel, &top_wheel};
    for(uint8_t i = 0; i < 2; i++){
        wheels[i]->braking = false;
        wheels[i]->kicking = false;
        wheels[i]->speed = 0;
        writeDcMotor(wheels[i]->in1, wheels[i]->in2, 0);
    }
    writeDcMotor(DC_MOTOR_3_IN1, DC_MOTOR_3_IN2, 0);
}

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Ball switch                                                                                                                                            */
/*                                                                                                                                                        */
/* Every ball that is fired presses the switch once. A press is caught by an interrupt the moment it starts, so even a very short one isn't missed, and  */
/* the main loop also counts the switch reading pressed, in case an edge slipped by. After a press nothing else counts until the switch has read        */
/* released for BALL_SWITCH_RELEASE_MS, so contact bounce or a ball resting on the switch can't count twice; blips of electrical noise shorter than     */
/* BALL_SWITCH_BLIP_US don't hold that up. An edge that no longer reads pressed when the interrupt reads the pin, microseconds later, was a spike.      */
/* Which level is "pressed" is learned at power-on and at each 'h': the level the switch rests at is "released", whichever way it's wired.             */
/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/

static bool ballSwitchPressed(void){
    return digitalRead(PIN_BALL_SWITCH) == ball_switch_pressed_level;
}

//Reads the switch for BALL_SWITCH_LEARN_MS and takes the level it reads most as its rest level: nothing may press it meanwhile.
//A normally open switch to GND rests HIGH (the pull-up); a normally closed one, or a sensor module that outputs LOW until pressed, rests LOW.
static void learnBallSwitchRestLevel(void){
    unsigned int high = 0, low = 0;
    unsigned long start = millis();
    while(millis() - start < BALL_SWITCH_LEARN_MS){
        if(digitalRead(PIN_BALL_SWITCH) == HIGH) high++;
        else low++;
        delayMicroseconds(200);
    }
    noInterrupts();
    ball_switch_pressed_level = high >= low ? LOW : HIGH;
    ball_switch_armed = false; //Armed again once it has read released for BALL_SWITCH_RELEASE_MS
    ball_switch_event = false;
    interrupts();
    ball_switch_release_timing = false;
    ball_switch_reads_pressed = false;
    if(ball_switch_pressed_level == HIGH) printi(F("Ball switch rests LOW: a press reads HIGH.\n"));
}

static void ballSwitchInterrupt(void){
    //Still pressed a few microseconds after the edge: a press (a spike of noise is already gone). Contact bounce makes more edges, and one counts.
    if(ball_switch_armed && ballSwitchPressed()){
        ball_switch_armed = false;
        ball_switch_event = true;
    }
}

//Counts a press the interrupt didn't, and re-arms the switch once it has been released for BALL_SWITCH_RELEASE_MS
static void updateBallSwitch(unsigned long now){
    bool pressed = ballSwitchPressed();
    unsigned long nowUs = micros();
    if(pressed && !ball_switch_reads_pressed) ball_switch_pressed_since_us = nowUs;
    ball_switch_reads_pressed = pressed;
    bool held = pressed && nowUs - ball_switch_pressed_since_us >= BALL_SWITCH_BLIP_US; //Pressed for longer than a blip of noise

    if(ball_switch_armed){
        if(held){ //A press the interrupt missed: it counts now
            noInterrupts();
            if(ball_switch_armed){
                ball_switch_armed = false;
                ball_switch_event = true;
            }
            interrupts();
        }
        return;
    }
    if(held){
        ball_switch_release_timing = false; //Still pressed: wait for the release
    }
    else if(!ball_switch_release_timing){
        ball_switch_release_timing = true;
        ball_switch_released_since = now;
    }
    else if(now - ball_switch_released_since >= BALL_SWITCH_RELEASE_MS){
        ball_switch_release_timing = false;
        ball_switch_armed = true; //From now on a press counts. One already under way is counted on the next pass, by the check above.
    }
}

static bool takeBallSwitchEvent(void){
    if(!ball_switch_event) return false;
    ball_switch_event = false;
    ball_switch_presses++;
    return true;
}

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Turret                                                                                                                                                 */
/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/

//Starts turning the turret towards the next ball. It turns until the switch is pressed (see keepTurretSearching()). Fails while pan or tilt are moving.
static bool startTurretSearch(unsigned long now){
    if(!claimStepModePinsForSlider()) return false;
    //The target stays more than the turret's stopping distance ahead, so it never starts slowing down: twice that distance plus BALL_SEARCH_AHEAD_MM,
    //topped up whenever less than half of it is left
    float maxSpeed = stepper_slider.maxSpeed();
    long stoppingSteps = (long)(maxSpeed * maxSpeed / (2.0 * sliderMillimetresToSteps(SLIDER_ACCELERATION))) + 1;
    turret_search_ahead_steps = 2 * stoppingSteps + lround(sliderMillimetresToSteps(BALL_SEARCH_AHEAD_MM));
    stepper_slider.move(turret_search_ahead_steps);
    feed_search_start_ms = now;
    return true;
}

//Keeps the turret turning at its speed while it searches for a ball, however long it takes: there is no limit on how far it turns.
static void keepTurretSearching(void){
    if(stepper_slider.distanceToGo() < turret_search_ahead_steps / 2) stepper_slider.move(turret_search_ahead_steps);
}

//Stops the turret at once (at its low speed the motor stops within a step) and hands the step-mode pins back to pan/tilt.
static void stopTurret(void){
    stepper_slider.setCurrentPosition(stepper_slider.currentPosition());
    returnStepModePinsToPanTilt();
}

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Ball feeding                                                                                                                                           */
/*                                                                                                                                                        */
/* For each ball the turret turns until the ball switch reports the ball fired, then stops:                                                               */
/*  - 'x': for the pause given with the command;                                                                                                          */
/*  - program: for the program's time per ball minus the time the turret turns to bring the next ball round, so one ball comes out every                  */
/*    program_period_ms. The turning time is averaged over the last balls.                                                                                */
/* A program is a list of steps, each fired a number of balls in a row: a side program ('p353-2') has a step per side and only moves pan;                 */
/* a shot program ('n', 'a', 'g') has a step per shot and also sets tilt and the wheel speeds. Between steps pan and tilt move after                      */
/* PAN_AFTER_BALL_DELAY_MS, and changed wheels get WHEEL_SPIN_UP_MS before the next ball.                                                                 */
/* The turret only starts turning while pan and tilt are still. It turns until a ball presses the switch, however far that is: with the turret empty it */
/* keeps turning until feeding is stopped. A manual pan or tilt move while it turns pauses it until pan and tilt are still, then it carries on.           */
/* Every press while feeding is a ball, also one while the turret is stopped. The turret doesn't start turning while the switch is still pressed: it    */
/* waits for the release, like at a limit switch. Presses from before feeding started don't count.                                                       */
/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/

static long sidePanSteps(uint8_t side){
    return ((long)side - 1L) * PAN_SIDE_STEPS;
}

//Expected time to turn BALL_ADVANCE_MM from standstill (the turret stops at once at the switch). Follows AccelStepper's speed-up:
//the first step goes straight away, then the step interval shrinks each step until it reaches the turret's maximum speed.
static float nominalBallMoveMs(void){
    float minIntervalMs = 1000.0 / sliderMillimetresToSteps(settings.sliderMaxSpeed);
    float intervalMs = 0.676 * sqrt(2.0 / sliderMillimetresToSteps(SLIDER_ACCELERATION)) * 1000.0;
    long steps = (long)ceil(sliderMillimetresToSteps(BALL_ADVANCE_MM));
    float totalMs = 0;
    for(long n = 1; n < steps; n++){
        intervalMs -= 2.0 * intervalMs / (4.0 * n + 1.0);
        if(intervalMs < minIntervalMs) intervalMs = minIntervalMs;
        totalMs += intervalMs;
    }
    return totalMs;
}

//Starts the turning-time estimate again from nominalBallMoveMs() when the turret speed has changed
static void resetMoveEstimateIfSpeedChanged(void){
    if(feed_move_speed != settings.sliderMaxSpeed){
        feed_move_speed = settings.sliderMaxSpeed;
        feed_move_ms = nominalBallMoveMs();
    }
}

//Turret stop after each ball so that one ball comes out every program_period_ms: 0 if the turret can't keep up
static unsigned long programStopMs(void){
    if(feed_move_ms >= program_period_ms) return 0;
    return (unsigned long)(program_period_ms - feed_move_ms + 0.5);
}

static unsigned int programBallsPerRound(void){
    unsigned int balls = 0;
    for(uint8_t i = 0; i < program_step_count; i++){
        balls += program_steps[i].balls;
    }
    return balls;
}

static void stopFeeding(void){
    if(feed_state == FEED_SEARCHING) stopTurret();
    feed_mode = FEED_OFF;
    feed_state = FEED_WAITING;
    feed_switch_waiting = false;
}

static void startContinuousFeeding(unsigned long pauseMs){
    feed_pause_ms = pauseMs;
    if(feed_mode == FEED_CONTINUOUS) return; //Already feeding: only the pause changes
    stopFeeding();
    resetMoveEstimateIfSpeedChanged();
    balls_fired = 0;
    feed_first_ball = true;
    ball_switch_event = false; //A press from before feeding started isn't a ball
    feed_mode = FEED_CONTINUOUS;
    feed_next_search_ms = millis(); //First ball straight away
}

//Aims at a step: pan, and for a shot program the tilt and the wheels. Changed wheels need WHEEL_SPIN_UP_MS before the next ball.
static void aimAtStep(uint8_t index, unsigned long now){
    const ProgramStep &step = program_steps[index];
    stepper_pan.moveTo(step.pan);
    if(!program_is_shots) return;
    long tilt = step.tilt;
    if(tilt > tiltMaxSteps()) tilt = tiltMaxSteps(); //In case the step mode changed since the shot was added
    stepper_tilt.moveTo(-tilt); //The robot counts tilt the other way round from 't', see tiltMoveSteps()
    bool changed = false;
    bool braking = false;
    if(dcMotorTarget(top_wheel) != step.top){
        braking |= setDcMotorSpeed(top_wheel, step.top);
        changed = true;
    }
    if(dcMotorTarget(bottom_wheel) != step.bottom){
        braking |= setDcMotorSpeed(bottom_wheel, step.bottom);
        changed = true;
    }
    if(changed){
        unsigned long ready = now + WHEEL_SPIN_UP_MS + (braking ? DC_MOTOR_REVERSE_BRAKE_MS : 0);
        if((long)(ready - feed_wheels_ready_ms) > 0) feed_wheels_ready_ms = ready;
    }
}

//Starts the loaded program from its first step
static void startProgram(void){
    stopFeeding();
    program_step = 0;
    program_step_balls = 0;
    resetMoveEstimateIfSpeedChanged();
    balls_fired = 0;
    feed_first_ball = true;
    ball_switch_event = false; //A press from before feeding started isn't a ball
    feed_mode = FEED_PROGRAM;
    unsigned long now = millis();
    feed_next_search_ms = now; //First ball as soon as the robot is aimed
    feed_wheels_ready_ms = now;
    aimAtStep(program_step, now);
    feed_state = FEED_STEP_MOVING;
}

static void startBallProgram(const uint8_t counts[3], unsigned long periodMs){
    program_period_ms = periodMs;
    if(feed_mode == FEED_PROGRAM && !program_is_shots && counts[0] == program_counts[0] && counts[1] == program_counts[1] && counts[2] == program_counts[2]){
        return; //Same balls: only the rate changes, from the next ball
    }
    stopFeeding();
    program_is_shots = false;
    program_step_count = 0;
    for(uint8_t side = 0; side < 3; side++){
        program_counts[side] = counts[side];
        if(counts[side] == 0) continue;
        ProgramStep &step = program_steps[program_step_count++];
        step.pan = sidePanSteps(side);
        step.tilt = 0;
        step.top = 0;
        step.bottom = 0;
        step.balls = counts[side];
        step.side = side;
    }
    startProgram();
}

//Runs the shot program, or only changes its rate if it is already running
static void startShotProgram(unsigned long periodMs){
    program_period_ms = periodMs;
    if(feed_mode == FEED_PROGRAM && program_is_shots) return;
    startProgram();
}

static void printSideName(uint8_t side){
    if(side == 0){
        printi(F("Left "));
    }
    else if(side == 1){
        printi(F("Center "));
    }
    else{
        printi(F("Right "));
    }
}

static void printTurretTiming(unsigned long stopMs){
    printi(F("Turret per ball: about "), (unsigned long)(feed_move_ms + 0.5), F(" ms turning, "));
    printi(F(""), stopMs, F(" ms stopped.\n"));
}

static void printBallProgram(void){
    printi(F("Ball program: left "), (int)program_counts[0], F(", center "));
    printi(F(""), (int)program_counts[1], F(", right "));
    printi(F(""), (int)program_counts[2], F(", "));
    printi(F(""), program_period_ms / 1000.0f, 2, F(" s per ball.\n"));
    unsigned long stopMs = programStopMs();
    printTurretTiming(stopMs);
    if(stopMs == 0){
        printi(F("Too fast for the turret: the fastest is about "), feed_move_ms / 1000.0f, 2, F(" s per ball.\n"));
    }
}

static void printShotProgram(void){
    printi(F("Shot program: "), (int)program_step_count, F(" shots, "));
    printi(F(""), programBallsPerRound(), F(" balls per round, "));
    printi(F(""), program_period_ms / 1000.0f, 2, F(" s per ball.\n"));
    unsigned long stopMs = programStopMs();
    printTurretTiming(stopMs);
    if(stopMs == 0){
        printi(F("Too fast for the turret: the fastest is about "), feed_move_ms / 1000.0f, 2, F(" s per ball.\n"));
    }
}

static void ballFired(unsigned long now){
    balls_fired++;
    //Running average of the turning time per ball. A gap of missing balls counts as at most twice the expected time.
    if(!feed_first_ball){
        float turnedMs = now - feed_search_start_ms;
        float limitMs = 2.0 * nominalBallMoveMs();
        if(turnedMs > limitMs) turnedMs = limitMs;
        feed_move_ms += (turnedMs - feed_move_ms) * 0.25;
    }
    feed_first_ball = false;
    feed_last_ball_ms = now;

    if(feed_mode == FEED_CONTINUOUS){
        feed_next_search_ms = now + feed_pause_ms;
        feed_state = FEED_WAITING;
        printi(F("Ball fired. Turret stop: "), feed_pause_ms, F(" ms\n"));
        return;
    }

    unsigned long stopMs = programStopMs();
    feed_next_search_ms = now + stopMs;
    program_step_balls++;
    const ProgramStep &step = program_steps[program_step];
    if(program_is_shots){
        printi(F("Shot "), (int)(program_step + 1), F(" "));
    }
    else{
        printSideName(step.side);
    }
    printi(F(""), (int)program_step_balls, F("/"));
    printi(F(""), (int)step.balls, F(". Turret stop: "));
    printi(F(""), stopMs, F(" ms\n"));

    if(program_step_balls < step.balls){
        feed_state = FEED_WAITING;
        return;
    }
    //This step is done: on to the next one, and back to the first after the last
    program_step_balls = 0;
    uint8_t next = (program_step + 1) % program_step_count;
    if(next == program_step){ //A single step: stay there
        feed_state = FEED_WAITING;
        return;
    }
    program_step = next;
    feed_state = FEED_STEP_DELAY;
}

//The turret is ready to turn, but the switch is still pressed: it waits for the release, and says so once if that takes a while
static void waitForSwitchRelease(unsigned long now){
    if(!feed_switch_waiting){
        feed_switch_waiting = true;
        feed_switch_wait_noted = false;
        feed_switch_wait_since_ms = now;
    }
    else if(!feed_switch_wait_noted && now - feed_switch_wait_since_ms >= BALL_SWITCH_WAIT_NOTE_MS){
        feed_switch_wait_noted = true;
        printi(F("Waiting for the ball switch to be released.\n"));
    }
}

static void updateFeeding(unsigned long now){
    if(feed_mode == FEED_OFF){
        if(takeBallSwitchEvent()) printi(F("Ball switch pressed.\n")); //Not feeding: say so, which helps when checking the switch
        return;
    }

    //A press while the turret is stopped is a ball too, counted at once
    if(feed_state != FEED_SEARCHING && takeBallSwitchEvent()){
        feed_first_ball = true; //It came without the turret turning: nothing to learn about the turning time
        ballFired(now);
        return;
    }

    switch(feed_state){
        case FEED_STEP_DELAY:{
            if(now - feed_last_ball_ms < PAN_AFTER_BALL_DELAY_MS) return;
            aimAtStep(program_step, now);
            feed_state = FEED_STEP_MOVING;
        }
        break;
        case FEED_STEP_MOVING:{
            if(panTiltMoving()) return;
            feed_state = FEED_WAITING;
        }
        break;
        case FEED_WAITING:{
            if((long)(now - feed_next_search_ms) < 0) return; //Turret still stopped
            if(feed_mode == FEED_PROGRAM && (long)(now - feed_wheels_ready_ms) < 0) return; //Wheels still spinning up
            if(!ball_switch_armed){ //Still pressed, or only just released
                waitForSwitchRelease(now);
                return;
            }
            if(startTurretSearch(now)){ //Fails while pan or tilt are moving
                feed_switch_waiting = false;
                feed_state = FEED_SEARCHING;
            }
        }
        break;
        case FEED_SEARCHING:{
            if(takeBallSwitchEvent()){
                stopTurret();
                ballFired(now);
            }
            else if(panTiltMoving()){ //A manual pan or tilt move ('x' feeding goes on): pan and tilt need the shared pins, so the turret waits
                stopTurret();
                feed_state = FEED_WAITING; //Turns again once pan and tilt are still
            }
            else{
                keepTurretSearching(); //No ball yet: on it turns, until the switch is pressed
            }
        }
        break;
    }
}

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* EEPROM                                                                                                                                                 */
/*                                                                                                                                                        */
/* The saved settings carry a fingerprint of DEFAULT_SETTINGS. At boot they are loaded if the fingerprint still matches; if a default was edited (or the  */
/* EEPROM holds anything else) the defaults are used and saved instead. So 'U' keeps settings across reboots and new defaults in the code still apply.  */
/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/

#define EEPROM_SETTINGS_ADDRESS 0
#define EEPROM_SETTINGS_MAGIC 0x5042

struct StoredSettings {
    uint16_t magic;
    uint32_t defaultsFingerprint;
    Settings settings;
};

static uint32_t defaultsFingerprint(void){
    //FNV-1a hash of the default values
    const uint8_t *bytes = (const uint8_t *)&DEFAULT_SETTINGS;
    uint32_t hash = 2166136261UL;
    for(size_t i = 0; i < sizeof(DEFAULT_SETTINGS); i++){
        hash = (hash ^ bytes[i]) * 16777619UL;
    }
    return hash;
}

static bool isValidSpeed(float speed){
    return speed > 0 && speed < 100000.0; //Also false for NaN
}

static bool settingsAreValid(const Settings &s){
    return isValidStepMode(s.panTiltStepMode)
        && isValidSpeed(s.panMaxSpeed)
        && isValidSpeed(s.tiltMaxSpeed)
        && isValidSpeed(s.sliderMaxSpeed)
        && s.invertPan <= 1
        && s.invertTilt <= 1
        && s.invertSlider <= 1;
}

static void saveSettings(void){
    StoredSettings stored;
    stored.magic = EEPROM_SETTINGS_MAGIC;
    stored.defaultsFingerprint = defaultsFingerprint();
    stored.settings = settings;
    EEPROM.put(EEPROM_SETTINGS_ADDRESS, stored); //Only bytes that changed are written
}

static bool readSavedSettings(Settings *out){
    StoredSettings stored;
    EEPROM.get(EEPROM_SETTINGS_ADDRESS, stored);
    if(stored.magic != EEPROM_SETTINGS_MAGIC) return false;
    if(stored.defaultsFingerprint != defaultsFingerprint()) return false;
    if(!settingsAreValid(stored.settings)) return false;
    *out = stored.settings;
    return true;
}

static void loadSettings(void){
    if(readSavedSettings(&settings)){
        printi(F("EEPROM values set.\n"));
    }
    else{
        settings = DEFAULT_SETTINGS;
        saveSettings();
        printi(F("EEPROM set to the firmware defaults.\n"));
    }
}

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Status report                                                                                                                                          */
/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/

static void printSettings(const Settings &s){
    printi(F("Pan/tilt step mode: "), (int)s.panTiltStepMode);
    printi(F("Pan max speed: "), s.panMaxSpeed, 3, F("º/s\n"));
    printi(F("Tilt max speed: "), s.tiltMaxSpeed, 3, F("º/s\n"));
    printi(F("Slider max speed: "), s.sliderMaxSpeed, 3, F("mm/s\n"));
    printi(F("Pan invert: "), (int)s.invertPan);
    printi(F("Tilt invert: "), (int)s.invertTilt);
    printi(F("Slider invert: "), (int)s.invertSlider);
}

static void printFeedingStatus(void){
    if(feed_mode == FEED_OFF){
        printi(F("Feeding: off\n"));
        printi(F("Turret per ball: about "), (unsigned long)(feed_move_ms + 0.5), F(" ms turning.\n"));
    }
    else if(feed_mode == FEED_CONTINUOUS){
        printi(F("Feeding: x\n"));
        printTurretTiming(feed_pause_ms);
    }
    else{
        printi(F("Feeding: ball program\n"));
        if(program_is_shots){
            printShotProgram();
        }
        else{
            printBallProgram();
        }
    }
    printi(F("Balls fired: "), balls_fired);
    if(ballSwitchPressed()){
        printi(F("Ball switch: pressed\n"));
    }
    else{
        printi(F("Ball switch: released\n"));
    }
    printi(ball_switch_pressed_level == LOW ? F("Ball switch rests: HIGH\n") : F("Ball switch rests: LOW\n"));
    printi(F("Ball switch presses: "), ball_switch_presses);
}

static void debugReport(void){
    printi(F("---Status---\n"));
    printi(F("Enable state: "), (int)enable_state);
    printi(F("Calibrated: "), (int)calibrated);
    printi(F("Pan/tilt step mode: "), (int)settings.panTiltStepMode);
    printi(F("Slider step mode: "), (int)SLIDER_STEP_MODE);
    printi(F("Pan angle: "), panStepsToDegrees(stepper_pan.currentPosition()), 3, F("º\n"));
    printi(F("Tilt angle: "), tiltStepsToDegrees(stepper_tilt.currentPosition()), 3, F("º\n"));
    printi(F("Slider position: "), sliderStepsToMillimetres(stepper_slider.currentPosition()), 3, F("mm\n"));
    printi(F("Pan max steps/s: "), stepper_pan.maxSpeed());
    printi(F("Tilt max steps/s: "), stepper_tilt.maxSpeed());
    printi(F("Slider max steps/s: "), stepper_slider.maxSpeed());
    printi(F("Pan max speed: "), panStepsToDegrees(stepper_pan.maxSpeed()), 3, F("º/s\n"));
    printi(F("Tilt max speed: "), tiltStepsToDegrees(stepper_tilt.maxSpeed()), 3, F("º/s\n"));
    printi(F("Slider max speed: "), sliderStepsToMillimetres(stepper_slider.maxSpeed()), 3, F("mm/s\n"));
    printFeedingStatus();
    printi(F("Top motor: "), dcMotorTarget(top_wheel));
    printi(F("Bottom motor: "), dcMotorTarget(bottom_wheel));
    printi(F("Version: "));
    printi(F(VERSION_NUMBER));
    printi(F("\n"));
    printi(F("---EEPROM---\n"));
    Settings saved;
    if(readSavedSettings(&saved)){
        printSettings(saved);
    }
    else{
        printi(F("No valid saved settings.\n"));
    }
    printi(F("-------\n"));
}

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Serial commands                                                                                                                                        */
/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/

static void handleFeederCommand(long pauseMs){
    if(pauseMs <= 0){
        stopFeeding();
        printi(F("Slider stopped.\n"));
        return;
    }
    if(!calibratedOrRefuse()) return;
    if(pauseMs > MAX_FEED_PAUSE_MS) pauseMs = MAX_FEED_PAUSE_MS;
    startContinuousFeeding((unsigned long)pauseMs);
    printi(F("Slider pause: "), (unsigned long)pauseMs, F(" ms\n"));
}

static bool isDigit(char c){
    return c >= '0' && c <= '9';
}

//Whole number with an optional sign, e.g. "400" or "-400"
//At most 9 digits, so the value always fits in a long
static bool isInteger(const char *value){
    if(*value == '-' || *value == '+') value++;
    if(*value == '\0' || strlen(value) > 9) return false;
    for(; *value != '\0'; value++){
        if(!isDigit(*value)) return false;
    }
    return true;
}

//Ball program format: three digits (balls at the left, center and right) then '-' and the time per ball in seconds, e.g. "353-2" or "132-1.5".
static bool parseBallProgram(const char *value, uint8_t counts[3], float *secondsPerBall){
    size_t length = strlen(value);
    if(length < 5 || value[3] != '-') return false;
    for(uint8_t i = 0; i < 3; i++){
        if(!isDigit(value[i])) return false;
        counts[i] = value[i] - '0';
    }
    bool digit = false;
    bool point = false;
    for(size_t i = 4; i < length; i++){
        if(isDigit(value[i])){
            digit = true;
        }
        else if(value[i] == '.' && !point){
            point = true;
        }
        else{
            return false;
        }
    }
    if(!digit) return false;
    *secondsPerBall = atof(&value[4]);
    return true;
}

static void handlePanCommand(const char *value){
    if(strcmp(value, "0") == 0){
        if(feed_mode == FEED_PROGRAM) stopFeeding();
        stepper_pan.stop(); //Decelerate to a stop
        printi(F("Ball program stopped.\n"));
        return;
    }
    if(!calibratedOrRefuse()) return;

    uint8_t counts[3];
    float secondsPerBall = 0;
    if(parseBallProgram(value, counts, &secondsPerBall)){
        if(counts[0] + counts[1] + counts[2] == 0 || secondsPerBall <= 0 || secondsPerBall > MAX_PROGRAM_SECONDS_PER_BALL){
            printi(F("Invalid ball program.\n"));
            return;
        }
        startBallProgram(counts, (unsigned long)(secondsPerBall * 1000.0 + 0.5));
        printBallProgram();
        return;
    }

    if(!isInteger(value)){
        printi(F("Invalid pan command.\n"));
        return;
    }
    //Manual relative move (p400, p-400): ends a ball program
    long steps = atol(value);
    if(feed_mode == FEED_PROGRAM) stopFeeding();
    panMoveSteps(steps);
    printi(F("Manual pan movement: "), steps, F(" steps\n"));
}

//Comma-separated whole numbers, each with an optional sign: exactly 'count' of them
static bool parseNumberList(const char *text, long *numbers, uint8_t count){
    for(uint8_t i = 0; i < count; i++){
        const char *start = text;
        if(*text == '-' || *text == '+') text++;
        const char *digits = text;
        while(isDigit(*text)) text++;
        if(text == digits || text - digits > 9) return false;
        numbers[i] = atol(start);
        if(i + 1 < count){
            if(*text != ',') return false;
            text++;
        }
    }
    return *text == '\0';
}

//Digits with at most one decimal point, e.g. "2" or "1.25"
static bool isDecimal(const char *text){
    bool digit = false;
    bool point = false;
    for(; *text != '\0'; text++){
        if(isDigit(*text)){
            digit = true;
        }
        else if(*text == '.' && !point){
            point = true;
        }
        else{
            return false;
        }
    }
    return digit;
}

static void handleNewShotProgram(void){
    if(feed_mode == FEED_PROGRAM) stopFeeding();
    program_is_shots = true;
    program_step_count = 0;
    printi(F("Shot program cleared.\n"));
}

//a<pan>,<tilt>,<top>,<bottom>,<balls>
static void handleAddShot(const char *value){
    if(feed_mode == FEED_PROGRAM){
        printi(F("Invalid shot: stop the program first.\n"));
        return;
    }
    if(!program_is_shots){ //A side program was loaded: start a new shot list
        program_is_shots = true;
        program_step_count = 0;
    }
    if(program_step_count >= MAX_PROGRAM_STEPS){
        printi(F("Invalid shot: the program is full.\n"));
        return;
    }
    long n[5];
    if(!parseNumberList(value, n, 5)
        || n[0] < -MAX_SHOT_POSITION || n[0] > MAX_SHOT_POSITION
        || n[1] < 0 || n[1] > tiltMaxSteps() //Tilt between home and its highest, see tiltMoveSteps()
        || n[2] < -DC_MOTOR_MAX_PWM || n[2] > DC_MOTOR_MAX_PWM //Wheels at most half power
        || n[3] < -DC_MOTOR_MAX_PWM || n[3] > DC_MOTOR_MAX_PWM
        || n[4] < 1 || n[4] > 9){
        printi(F("Invalid shot.\n"));
        return;
    }
    ProgramStep &step = program_steps[program_step_count++];
    step.pan = n[0];
    step.tilt = n[1];
    step.top = n[2];
    step.bottom = n[3];
    step.balls = n[4];
    step.side = 0;
    printi(F("Shot "), (int)program_step_count, F(": pan "));
    printi(F(""), (int)step.pan, F(", tilt "));
    printi(F(""), (int)step.tilt, F(", top "));
    printi(F(""), (int)step.top, F(", bottom "));
    printi(F(""), (int)step.bottom, F(", "));
    printi(F(""), (int)step.balls, step.balls == 1 ? F(" ball\n") : F(" balls\n"));
}

//g<seconds per ball> runs the shot program; g0 stops it
static void handleGo(const char *value){
    if(strcmp(value, "0") == 0){
        if(feed_mode == FEED_PROGRAM) stopFeeding();
        printi(F("Ball program stopped.\n"));
        return;
    }
    if(!calibratedOrRefuse()) return;
    float seconds = atof(value);
    if(!isDecimal(value) || seconds <= 0 || seconds > MAX_PROGRAM_SECONDS_PER_BALL){
        printi(F("Invalid shot program: the time per ball must be more than 0 and at most 60 seconds.\n"));
        return;
    }
    if(!program_is_shots || program_step_count == 0){
        printi(F("Invalid shot program: add shots with 'a' first.\n"));
        return;
    }
    startShotProgram((unsigned long)(seconds * 1000.0 + 0.5));
    printShotProgram();
}

static void stopFeedingAndSay(void){
    if(feed_mode == FEED_OFF) return;
    stopFeeding();
    printi(F("Slider stopped.\n"));
}

//h: the robot has been put at home by hand, the gun resting on its stop and pointing straight down the table. Pan and
//tilt count from here, the motors hold it there, and from now on it may move.
static void handleSetHome(void){
    stopFeedingAndSay(); //A program running on would send its next shots astray
    stepper_pan.setCurrentPosition(0);
    stepper_tilt.setCurrentPosition(0);
    if(feed_state != FEED_SEARCHING){
        stepper_slider.setCurrentPosition(0); //Never interrupt the turret while it is turning
    }
    if(!enable_state) toggleSteppersEnabled();
    calibrated = true;
    learnBallSwitchRestLevel(); //The robot is at rest now, so is the switch: learn its level again, in case something pressed it at power-on
    printi(F("Home set: pan and tilt count from here.\n"));
}

//e: turns the stepper drivers off, or back on. While they're off pan and tilt can be turned by hand, so the robot no
//longer knows where home is: feeding and the wheels stop, and nothing moves again until 'h'.
static void handleEnableCommand(void){
    toggleSteppersEnabled();
    if(enable_state) return;
    stopFeedingAndSay();
    stepper_pan.setCurrentPosition(stepper_pan.currentPosition()); //Stop where they are: the drivers are off
    stepper_tilt.setCurrentPosition(stepper_tilt.currentPosition());
    if(dcMotorTarget(top_wheel) != 0) handleWheelCommand(top_wheel, 0);
    if(dcMotorTarget(bottom_wheel) != 0) handleWheelCommand(bottom_wheel, 0);
    calibrated = false;
    printNotCalibrated();
}

static void handleCommand(char instruction, const char *value){
    long valueInt = atol(value);
    float valueFloat = atof(value);

    switch(instruction){
        case INSTRUCTION_SLIDER_FEED:{
            handleFeederCommand(valueInt);
        }
        break;
        case INSTRUCTION_BOTTOM_MOTOR_SPEED:{
            handleWheelCommand(bottom_wheel, valueInt);
        }
        break;
        case INSTRUCTION_TOP_MOTOR_SPEED:{
            handleWheelCommand(top_wheel, valueInt);
        }
        break;
        case INSTRUCTION_PAN_MOVE:{
            handlePanCommand(value);
        }
        break;
        case INSTRUCTION_NEW_SHOT_PROGRAM:{
            handleNewShotProgram();
        }
        break;
        case INSTRUCTION_ADD_SHOT:{
            handleAddShot(value);
        }
        break;
        case INSTRUCTION_RUN_SHOT_PROGRAM:{
            handleGo(value);
        }
        break;
        case INSTRUCTION_TILT_MOVE:{
            if(calibratedOrRefuse()) tiltMoveSteps(valueInt);
        }
        break;
        case INSTRUCTION_SET_HOME:{
            handleSetHome();
        }
        break;
        case INSTRUCTION_ENABLE:{
            handleEnableCommand();
        }
        break;
        case INSTRUCTION_STEP_MODE:{
            setPanTiltStepMode(valueInt);
        }
        break;
        case INSTRUCTION_SET_PAN_SPEED:{
            if(isValidSpeed(valueFloat)){
                settings.panMaxSpeed = valueFloat;
                stepper_pan.setMaxSpeed(panDegreesToSteps(valueFloat));
                printi(F("Max pan speed: "), valueFloat, 1, F(" º/s.\n"));
            }
            else{
                printi(F("Invalid pan speed.\n"));
            }
        }
        break;
        case INSTRUCTION_SET_TILT_SPEED:{
            if(isValidSpeed(valueFloat)){
                settings.tiltMaxSpeed = valueFloat;
                stepper_tilt.setMaxSpeed(tiltDegreesToSteps(valueFloat));
                printi(F("Max tilt speed: "), valueFloat, 1, F(" º/s.\n"));
            }
            else{
                printi(F("Invalid tilt speed.\n"));
            }
        }
        break;
        case INSTRUCTION_SET_SLIDER_SPEED:{
            if(isValidSpeed(valueFloat)){
                settings.sliderMaxSpeed = valueFloat;
                stepper_slider.setMaxSpeed(sliderMillimetresToSteps(valueFloat));
                resetMoveEstimateIfSpeedChanged();
                printi(F("Max slider speed: "), valueFloat, 1, F(" mm/s.\n"));
            }
            else{
                printi(F("Invalid slider speed.\n"));
            }
        }
        break;
        case INSTRUCTION_INVERT_PAN:{
            setPanInverted(valueInt != 0);
        }
        break;
        case INSTRUCTION_INVERT_TILT:{
            setTiltInverted(valueInt != 0);
        }
        break;
        case INSTRUCTION_INVERT_SLIDER:{
            setSliderInverted(valueInt != 0);
        }
        break;
        case INSTRUCTION_SAVE_TO_EEPROM:{
            saveSettings();
            printi(F("Saved to EEPROM.\n"));
        }
        break;
        case INSTRUCTION_DEBUG_STATUS:{
            debugReport();
        }
        break;
    }
}

static void executeCommand(void){
    char instruction = command_instruction;
    command_instruction = 0;
    if(command_too_long){
        printi(F("Invalid command: longer than "), MAX_STRING_LENGTH, F(" characters.\n"));
        return;
    }
    while(command_value_length > 0 && command_value[command_value_length - 1] == ' '){
        command_value[--command_value_length] = '\0';
    }
    handleCommand(instruction, command_value);
}

//Reads whatever has arrived without waiting, so the motors keep running while a command comes in.
static void pollSerial(unsigned long now){
    while(Serial.available() > 0){
        char c = (char)Serial.read();
        command_last_byte_ms = now;

        if(command_skip_bytes > 0){
            command_skip_bytes--;
        }
        else if(command_instruction == 0){
            if(c == INSTRUCTION_BYTES_SLIDER_PAN_TILT_SPEED){
                command_skip_bytes = LEGACY_PACKET_BYTES;
            }
            else if(c != '\r' && c != '\n' && c != ' '){
                command_instruction = c;
                command_value_length = 0;
                command_value[0] = '\0';
                command_too_long = false;
            }
        }
        else if(c == '\r' || c == '\n'){
            executeCommand();
        }
        else if(command_value_length < MAX_STRING_LENGTH){
            command_value[command_value_length++] = c;
            command_value[command_value_length] = '\0';
        }
        else{
            command_too_long = true;
        }
    }

    if(command_skip_bytes > 0 && now - command_last_byte_ms >= LEGACY_PACKET_TIMEOUT_MS){
        command_skip_bytes = 0; //Incomplete packet
    }
    if(command_instruction != 0 && now - command_last_byte_ms >= SERIAL_COMMAND_IDLE_MS){
        executeCommand();
    }
}

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Setup and main loop                                                                                                                                    */
/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/

void initPanTilt(void){
    Serial.begin(BAUD_RATE);
    pinMode(PIN_MS1, OUTPUT);
    pinMode(PIN_MS2, OUTPUT);
    pinMode(PIN_MS3, OUTPUT);
    pinMode(PIN_ENABLE, OUTPUT);
    pinMode(PIN_PAN_HALL, INPUT_PULLUP);
    pinMode(PIN_TILT_HALL, INPUT_PULLUP);
    pinMode(PIN_SHUTTER_TRIGGER, OUTPUT);
    digitalWrite(PIN_SHUTTER_TRIGGER, LOW);
    pinMode(PIN_BALL_SWITCH, INPUT_PULLUP);
    learnBallSwitchRestLevel();
    attachInterrupt(digitalPinToInterrupt(PIN_BALL_SWITCH), ballSwitchInterrupt, CHANGE); //Either way round: the interrupt checks the level

    loadSettings();

    writeStepModePins(settings.panTiltStepMode); //Pan/tilt own the shared pins whenever the turret isn't turning
    applyPanTiltScaling();
    stepper_slider.setMaxSpeed(sliderMillimetresToSteps(settings.sliderMaxSpeed));
    stepper_slider.setAcceleration(sliderMillimetresToSteps(SLIDER_ACCELERATION));
    resetMoveEstimateIfSpeedChanged();
    setPanInverted(settings.invertPan);
    setTiltInverted(settings.invertTilt);
    setSliderInverted(settings.invertSlider);

    digitalWrite(PIN_ENABLE, HIGH); //Stepper drivers off until calibrated, so pan and tilt can be turned by hand to home
    enable_state = false;

    Wire.begin();
    pca.begin();
    pca.setPWMFreq(PCA9685_PWM_FREQUENCY);
    stopDcMotors();
    printi(F("Motors disabled.\n"));
    printNotCalibrated();
}

void mainLoopIteration(void){
    unsigned long now = millis();

    pollSerial(now);

    //Only the motors that own the shared micro-step pins may step
    if(slider_owns_step_mode_pins){
        stepper_slider.run();
    }
    else{
        stepper_pan.run();
        stepper_tilt.run();
    }

    updateBallSwitch(now);
    updateFeeding(now);
    updateDcMotor(bottom_wheel, now);
    updateDcMotor(top_wheel, now);
}

void mainLoop(void){
    while(true){
        mainLoopIteration();
    }
}

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
