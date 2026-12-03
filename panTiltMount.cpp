/*--------------------------------------------------------------------------------------------------------------------------------------------------------
 * Pongbot firmware: pan/tilt steppers, a ball turret driven by the slider stepper and two DC motors on a PCA9685.
 *
 * - Pan and tilt run at 1/8 step (precision). The step mode can be changed with the 'm' command.
 * - The slider stepper runs at full step (maximum torque per step) and turns the ball turret one ball at a time ('x' command).
 * - The automatic pan sweep ('p' command) and the turret take turns: the turret only advances while pan and tilt are still,
 *   and a queued sweep move waits until the turret has finished its advance and its pause.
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

#define PWM_MAX 4095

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
    100.0, //sliderMaxSpeed: about the speed of the old DC turret motor (one turn in 5.7 s)
    0, //invertPan
    0, //invertTilt
    0 //invertSlider
};

static Settings settings = DEFAULT_SETTINGS;

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Runtime state                                                                                                                                          */
/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/

static bool enable_state = true;

static float pan_steps_per_degree = 0; //Depend on the pan/tilt step mode, set by applyPanTiltScaling()
static float tilt_steps_per_degree = 0;

static const float SLIDER_STEPS_PER_MILLIMETRE = (STEPPER_STEPS_PER_REV * SLIDER_STEP_MODE * SLIDER_GEAR_RATIO) / (PI * SLIDER_WHEEL_DIAMETER_MM);
static const float SLIDER_STEPS_PER_BALL = SLIDER_STEPS_PER_MILLIMETRE * BALL_ADVANCE_MM; //Not a whole number: see nextBallSteps()

//Shared micro-step pins
static bool slider_owns_step_mode_pins = false;

//Ball feeder (turret on the slider stepper)
#define MAX_FEEDER_PAUSE_MS 30000L

static bool feeder_enabled = false;
static bool feeder_first_ball_pending = false; //The first ball after 'x' goes without the pause
static bool feeder_moving = false; //The slider is advancing a ball
static bool feeder_cycle_in_progress = false; //Advance + pause not finished yet: queued pan sweep moves wait for it
static unsigned long feeder_pause_ms = 500;
static unsigned long feeder_pause_start = 0;
static float feeder_step_remainder = 0; //Fraction of a step carried over to the next ball

//Automatic pan sweep
#define PAN_SWEEP_POSITION_STEPS 400L //Left = -400, centre = 0, right = +400 pan steps from home
#define PAN_AFTER_FEEDER_DELAY_MS 250 //Extra wait between the end of a turret cycle and a sweep move
#define MAX_PAN_SWEEP_DWELL_S 32767L

enum PanSweepState {
    PAN_SWEEP_IDLE,
    PAN_SWEEP_ARRIVE_POSITION,
    PAN_SWEEP_WAIT_POSITION
};

static bool pan_sweep_enabled = false;
static PanSweepState pan_sweep_state = PAN_SWEEP_IDLE;
static unsigned long pan_sweep_dwell_ms = 3000;
static unsigned long pan_sweep_timer = 0;
static bool pan_sweep_position_enabled[3] = {false, false, false}; //Index 0 = left, 1 = centre, 2 = right
static uint8_t pan_sweep_route[3];
static uint8_t pan_sweep_route_count = 0;
static int8_t pan_sweep_route_index = 0;
static int8_t pan_sweep_direction = 1;

static bool pan_sweep_move_pending = false; //A sweep move is waiting for the turret
static bool pan_sweep_delay_started = false;
static unsigned long pan_sweep_delay_start = 0;
static long pan_sweep_pending_target = 0; //Absolute pan position of the queued move

//Serial command reader
#define SERIAL_COMMAND_WINDOW_MS 20 //A command ends at '\n' / '\r' or this long after its first byte
#define LEGACY_PACKET_BYTES 6
#define LEGACY_PACKET_TIMEOUT_MS 50

static char command_instruction = 0; //0 = waiting for the next command
static char command_value[MAX_STRING_LENGTH + 1];
static uint8_t command_value_length = 0;
static uint8_t command_skip_bytes = 0; //Bytes of a legacy binary packet still to discard
static unsigned long command_start_ms = 0;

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
/*  - the slider borrows them, set to SLIDER_STEP_MODE (full step), for the length of each turret move.                                                   */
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

static void tiltMoveSteps(long steps){
    stepper_tilt.moveTo(stepper_tilt.targetPosition() - steps); //Positive values turn the tilt motor backwards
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

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* DC motors (PCA9685)                                                                                                                                    */
/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/

//speed: 0 (stop/coast) to PWM_MAX. The motors only turn one way: IN2 is driven, IN1 held low.
static void setDcMotor(uint8_t in1, uint8_t in2, long speed){
    speed = constrain(speed, 0, PWM_MAX);
    pca.setPWM(in1, 0, 0);
    pca.setPWM(in2, 0, (uint16_t)speed);
}

static void stopDcMotors(void){
    setDcMotor(DC_MOTOR_1_IN1, DC_MOTOR_1_IN2, 0);
    setDcMotor(DC_MOTOR_2_IN1, DC_MOTOR_2_IN2, 0);
    setDcMotor(DC_MOTOR_3_IN1, DC_MOTOR_3_IN2, 0);
}

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Ball feeder: the slider stepper turns the turret by one ball, then pauses                                                                             */
/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/

//A ball is a fractional number of steps: carry the remainder so the turret never drifts out of line with the balls.
static long nextBallSteps(void){
    feeder_step_remainder += SLIDER_STEPS_PER_BALL;
    long steps = (long)feeder_step_remainder;
    feeder_step_remainder -= steps;
    return steps;
}

static void startFeeder(unsigned long pauseMs){
    feeder_pause_ms = pauseMs;
    if(feeder_enabled) return; //Already feeding: only the pause changes
    feeder_enabled = true;
    feeder_first_ball_pending = true;
}

//A ball that is already moving finishes its advance, so the turret stays lined up. No new cycle starts.
static void stopFeeder(void){
    feeder_enabled = false;
    feeder_first_ball_pending = false;
    feeder_cycle_in_progress = false;
}

static void updateFeeder(unsigned long now){
    if(feeder_moving){
        if(stepper_slider.isRunning()) return;
        //Advance finished: hand the pins back to pan/tilt and start the pause
        feeder_moving = false;
        feeder_pause_start = now;
        returnStepModePinsToPanTilt();
        return;
    }

    if(!feeder_enabled) return;

    if(!feeder_first_ball_pending && now - feeder_pause_start < feeder_pause_ms) return;

    feeder_cycle_in_progress = false; //Advance + pause done

    if(pan_sweep_move_pending) return; //Let the queued pan sweep move go first
    if(!claimStepModePinsForSlider()) return; //Pan or tilt still moving

    stepper_slider.move(nextBallSteps());
    feeder_moving = true;
    feeder_cycle_in_progress = true;
    feeder_first_ball_pending = false;
}

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Automatic pan sweep: bounces between the enabled left/centre/right positions, pausing at each one                                                     */
/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/

static long panSweepPositionSteps(uint8_t position){
    return ((long)position - 1L) * PAN_SWEEP_POSITION_STEPS;
}

static void queuePanSweepMove(long target){
    pan_sweep_pending_target = target;
    pan_sweep_move_pending = true;
    pan_sweep_delay_started = false;
}

static void cancelPanSweep(void){
    pan_sweep_enabled = false;
    pan_sweep_state = PAN_SWEEP_IDLE;
    pan_sweep_move_pending = false;
    pan_sweep_delay_started = false;
}

static void stopPanSweep(void){
    cancelPanSweep();
    stepper_pan.stop(); //Decelerate to a stop
}

static void startPanSweep(const bool positionsEnabled[3], unsigned long dwellMs){
    pan_sweep_dwell_ms = dwellMs;

    bool sameRoute = pan_sweep_enabled;
    for(uint8_t i = 0; i < 3; i++){
        if(pan_sweep_position_enabled[i] != positionsEnabled[i]) sameRoute = false;
        pan_sweep_position_enabled[i] = positionsEnabled[i];
    }
    if(sameRoute) return; //Already sweeping these positions: only the pause changes

    pan_sweep_route_count = 0;
    for(uint8_t i = 0; i < 3; i++){
        if(positionsEnabled[i]) pan_sweep_route[pan_sweep_route_count++] = i;
    }
    if(pan_sweep_route_count == 0){
        cancelPanSweep();
        return;
    }

    pan_sweep_enabled = true;
    pan_sweep_state = PAN_SWEEP_IDLE;
    pan_sweep_route_index = 0;
    pan_sweep_direction = 1;
    queuePanSweepMove(panSweepPositionSteps(pan_sweep_route[0]));
}

static void updatePanSweep(unsigned long now){
    if(!pan_sweep_enabled) return;
    if(stepper_pan.isRunning()) return; //Wait for the current move to finish

    if(pan_sweep_move_pending){
        //Wait for the turret to finish its cycle, then PAN_AFTER_FEEDER_DELAY_MS more
        if(feeder_cycle_in_progress){
            pan_sweep_delay_started = false;
            return;
        }
        if(!pan_sweep_delay_started){
            pan_sweep_delay_start = now;
            pan_sweep_delay_started = true;
            return;
        }
        if(now - pan_sweep_delay_start < PAN_AFTER_FEEDER_DELAY_MS) return;

        pan_sweep_move_pending = false;
        pan_sweep_delay_started = false;
        pan_sweep_state = PAN_SWEEP_ARRIVE_POSITION;
        stepper_pan.moveTo(pan_sweep_pending_target);
        return;
    }

    switch(pan_sweep_state){
        case PAN_SWEEP_ARRIVE_POSITION:{
            pan_sweep_timer = now; //Start the pause at this position
            pan_sweep_state = PAN_SWEEP_WAIT_POSITION;
        }
        break;
        case PAN_SWEEP_WAIT_POSITION:{
            if(now - pan_sweep_timer < pan_sweep_dwell_ms) return;
            if(pan_sweep_route_count <= 1){ //Only one position: stay there
                pan_sweep_timer = now;
                return;
            }
            //Turn around at either end of the route
            int8_t next = pan_sweep_route_index + pan_sweep_direction;
            if(next < 0 || next >= pan_sweep_route_count){
                pan_sweep_direction = -pan_sweep_direction;
                next = pan_sweep_route_index + pan_sweep_direction;
            }
            pan_sweep_route_index = next;
            queuePanSweepMove(panSweepPositionSteps(pan_sweep_route[pan_sweep_route_index]));
        }
        break;
        case PAN_SWEEP_IDLE:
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

static void debugReport(void){
    printi(F("---Status---\n"));
    printi(F("Enable state: "), (int)enable_state);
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
    printi(F("Slider steps per ball: "), SLIDER_STEPS_PER_BALL, 3, F("\n"));
    printi(F("Ball feeder on: "), (int)feeder_enabled);
    printi(F("Ball feeder pause: "), feeder_pause_ms, F("ms\n"));
    printi(F("Pan sweep on: "), (int)pan_sweep_enabled);
    printi(F("Pan sweep pause: "), pan_sweep_dwell_ms, F("ms\n"));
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
        stopFeeder();
        printi(F("Slider stopped.\n"));
        return;
    }
    if(pauseMs > MAX_FEEDER_PAUSE_MS) pauseMs = MAX_FEEDER_PAUSE_MS;
    startFeeder((unsigned long)pauseMs);
    printi(F("Slider pause: "), (unsigned long)pauseMs, F(" ms\n"));
}

//Sweep format: three position flags (left, centre, right: '0' = stop there, 'x' = skip it) then the pause in seconds, e.g. "0x05".
static bool parsePanSweep(const char *value, bool positionsEnabled[3], long *dwellSeconds){
    size_t length = strlen(value);
    if(length < 4) return false;
    for(uint8_t i = 0; i < 3; i++){
        if(value[i] != '0' && value[i] != 'x') return false;
        positionsEnabled[i] = (value[i] == '0');
    }
    for(size_t i = 3; i < length; i++){
        if(value[i] < '0' || value[i] > '9') return false;
    }
    *dwellSeconds = atol(&value[3]);
    return true;
}

static void handlePanCommand(const char *value){
    if(strcmp(value, "0") == 0){
        stopPanSweep();
        printi(F("Pan sweep stopped.\n"));
        return;
    }

    bool positionsEnabled[3];
    long dwellSeconds = 0;
    if(parsePanSweep(value, positionsEnabled, &dwellSeconds)){
        if(dwellSeconds > 0 && (positionsEnabled[0] || positionsEnabled[1] || positionsEnabled[2])){
            if(dwellSeconds > MAX_PAN_SWEEP_DWELL_S) dwellSeconds = MAX_PAN_SWEEP_DWELL_S;
            startPanSweep(positionsEnabled, (unsigned long)dwellSeconds * 1000UL);
            printi(F("Pan sweep configured. Pause: "), dwellSeconds, F(" seconds.\n"));
        }
        else{
            printi(F("Invalid pan sweep command.\n"));
        }
        return;
    }

    //Manual relative move (p400, p-400): cancels the automatic sweep
    long steps = atol(value);
    cancelPanSweep();
    panMoveSteps(steps);
    printi(F("Manual pan movement: "), steps, F(" steps\n"));
}

static void handleCommand(char instruction, const char *value){
    long valueInt = atol(value);
    float valueFloat = atof(value);

    switch(instruction){
        case INSTRUCTION_SLIDER_FEED:{
            handleFeederCommand(valueInt);
        }
        break;
        case INSTRUCTION_DC_MOTOR_1_SPEED:{
            setDcMotor(DC_MOTOR_1_IN1, DC_MOTOR_1_IN2, valueInt);
        }
        break;
        case INSTRUCTION_DC_MOTOR_2_SPEED:{
            setDcMotor(DC_MOTOR_2_IN1, DC_MOTOR_2_IN2, valueInt);
        }
        break;
        case INSTRUCTION_PAN_MOVE:{
            handlePanCommand(value);
        }
        break;
        case INSTRUCTION_TILT_MOVE:{
            tiltMoveSteps(valueInt);
        }
        break;
        case INSTRUCTION_SET_HOME:{
            stepper_pan.setCurrentPosition(0);
            stepper_tilt.setCurrentPosition(0);
            if(!feeder_moving){
                stepper_slider.setCurrentPosition(0); //Never cut a turret move short
            }
        }
        break;
        case INSTRUCTION_ENABLE:{
            toggleSteppersEnabled();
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
    while(command_value_length > 0 && command_value[command_value_length - 1] == ' '){
        command_value[--command_value_length] = '\0';
    }
    handleCommand(instruction, command_value);
}

//Reads whatever has arrived without waiting, so the motors keep running while a command comes in.
static void pollSerial(unsigned long now){
    while(Serial.available() > 0){
        char c = (char)Serial.read();

        if(command_skip_bytes > 0){
            command_skip_bytes--;
        }
        else if(command_instruction == 0){
            if(c == INSTRUCTION_BYTES_SLIDER_PAN_TILT_SPEED){
                command_skip_bytes = LEGACY_PACKET_BYTES;
                command_start_ms = now;
            }
            else if(c != '\r' && c != '\n' && c != ' '){
                command_instruction = c;
                command_value_length = 0;
                command_value[0] = '\0';
                command_start_ms = now;
            }
        }
        else if(c == '\r' || c == '\n'){
            executeCommand();
        }
        else if(command_value_length < MAX_STRING_LENGTH){
            command_value[command_value_length++] = c;
            command_value[command_value_length] = '\0';
        }
    }

    if(command_skip_bytes > 0 && now - command_start_ms >= LEGACY_PACKET_TIMEOUT_MS){
        command_skip_bytes = 0; //Incomplete packet
    }
    if(command_instruction != 0 && now - command_start_ms >= SERIAL_COMMAND_WINDOW_MS){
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
    pinMode(PIN_SLIDER_HALL, INPUT_PULLUP);
    pinMode(PIN_SHUTTER_TRIGGER, OUTPUT);
    digitalWrite(PIN_SHUTTER_TRIGGER, LOW);

    loadSettings();

    writeStepModePins(settings.panTiltStepMode); //Pan/tilt own the shared pins whenever the slider isn't moving
    applyPanTiltScaling();
    stepper_slider.setMaxSpeed(sliderMillimetresToSteps(settings.sliderMaxSpeed));
    stepper_slider.setAcceleration(sliderMillimetresToSteps(SLIDER_ACCELERATION));
    setPanInverted(settings.invertPan);
    setTiltInverted(settings.invertTilt);
    setSliderInverted(settings.invertSlider);

    digitalWrite(PIN_ENABLE, LOW); //Enable the stepper drivers
    enable_state = true;

    Wire.begin();
    pca.begin();
    pca.setPWMFreq(PCA9685_PWM_FREQUENCY);
    stopDcMotors();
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

    updatePanSweep(now);
    updateFeeder(now);
}

void mainLoop(void){
    while(true){
        mainLoopIteration();
    }
}

/*--------------------------------------------------------------------------------------------------------------------------------------------------------*/
