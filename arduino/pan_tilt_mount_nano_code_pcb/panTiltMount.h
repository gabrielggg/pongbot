#ifndef PANTILTMOUNT_H
#define PANTILTMOUNT_H

/*------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Pin map (Arduino Nano PCB, 3x A4988 stepper drivers, PCA9685 for the DC motors on I2C)                                                               */
/*------------------------------------------------------------------------------------------------------------------------------------------------------*/

#define BAUD_RATE 9600

#define PIN_SHUTTER_TRIGGER A1
#define PIN_PAN_HALL A3
#define PIN_TILT_HALL A4
#define PIN_ENABLE 12 //Shared by all three drivers, LOW = enabled
#define PIN_MS1 11    //MS1..MS3 are shared by all three drivers, see "Shared micro-step pins" in panTiltMount.cpp
#define PIN_MS2 10
#define PIN_MS3 9
#define PIN_STEP_SLIDER 8
#define PIN_DIRECTION_SLIDER 7
#define PIN_STEP_TILT 6
#define PIN_DIRECTION_TILT 5
#define PIN_STEP_PAN 4
#define PIN_DIRECTION_PAN 3
#define PIN_BALL_SWITCH 2 //Limit switch pressed by the ball in position: each ball keeps it pressed until the turret moves it on
//Wiring: the microswitch's C (COM) to GND, NO to D2, NC left free. D2's internal pull-up holds it HIGH at rest, and a press pulls it LOW.

/*------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Step modes                                                                                                                                           */
/*------------------------------------------------------------------------------------------------------------------------------------------------------*/

#define FULL_STEP 1
#define HALF_STEP 2
#define QUARTER_STEP 4
#define EIGHTH_STEP 8
#define SIXTEENTH_STEP 16

#define DEFAULT_PAN_TILT_STEP_MODE EIGHTH_STEP //Pan and tilt: precision (can be changed with the 'm' command)
#define SLIDER_STEP_MODE FULL_STEP //Slider: full step, maximum torque per step (fixed)

/*------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Mechanics                                                                                                                                            */
/*------------------------------------------------------------------------------------------------------------------------------------------------------*/

#define STEPPER_STEPS_PER_REV 200.0 //1.8 degree stepper motors

#define PAN_GEAR_RATIO 8.4705882352941176470588235294118 //144/17 teeth, as counted on pongbot: p400 turns pan 10.6 degrees at 1/8 step
#define TILT_GEAR_RATIO 3.047619047619047619047619047619 //64/21 teeth, the original pan/tilt head's: t400 turns the gun 29.5 degrees at 1/8 step. On pongbot the gun rests 30 degrees below level (measured), so t406 makes it level

//The slider stepper drives the ball turret. It turns until the ball switch reports a ball, however far that is, then stops.
//Slider distances and speeds (the 'X' command, the debug report) are in millimetres at the turret rim.
#define SLIDER_WHEEL_DIAMETER_MM 185.0
#define SLIDER_GEAR_RATIO 1.0 //Motor turns per turret turn: 1.0 = motor drives the turret directly
#define BALL_ADVANCE_MM 40.0 //Ball spacing at the turret rim: only used to estimate the turret's move time for the first ball
#define BALL_SEARCH_AHEAD_MM 100.0 //While the turret searches for a ball its target is kept at least this far ahead, plus its stopping distance, so it never slows down before the switch is pressed
#define BALL_PAST_SWITCH_STEPS 1 //When the next ball presses the switch the turret makes this many more full steps (2.9 mm each), then stops: the ball ends 2.9 to 5.8 mm past where the switch closed, not at its edge

#define PAN_ACCELERATION 300.0 //degrees/second^2
#define TILT_MAX_EIGHTH_STEPS 700L //Highest tilt, in steps from home (the rest stop) at 1/8 step: t700 is 51.7 degrees up from rest, 21.7 above level
#define TILT_ACCELERATION 150.0 //degrees/second^2 (about 2030 steps/s^2 at 1/8 step), as in the original firmware
#define SLIDER_ACCELERATION 600.0 //mm/second^2 at the turret rim

/*------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Serial commands: one instruction character followed by an optional value, e.g. "p400", "x1500"                                                       */
/*------------------------------------------------------------------------------------------------------------------------------------------------------*/

#define MAX_STRING_LENGTH 32 //Longest command value; a longer command is rejected

#define INSTRUCTION_BYTES_SLIDER_PAN_TILT_SPEED 4 //Legacy binary joystick packet (4 + 6 bytes): read and ignored
#define INSTRUCTION_STEP_MODE 'm' //Pan/tilt step mode: m1, m2, m4, m8, m16 (the slider always stays at full step)
#define INSTRUCTION_PAN_MOVE 'p' //p<steps> relative move; p<L><C><R>-<seconds> ball program, e.g. p353-2 = 3 left, 5 center, 3 right, 2 s per ball; p0 stops
#define INSTRUCTION_TILT_MOVE 't' //t<steps> relative move
#define INSTRUCTION_SET_HOME 'h' //Calibrate: the robot has been put at home by hand. Until then nothing moves (see calibrated)
#define INSTRUCTION_ENABLE 'e' //Toggle the stepper drivers on/off. Off also stops feeding and the wheels, and needs calibrating again
#define INSTRUCTION_SET_PAN_SPEED 's' //degrees/second
#define INSTRUCTION_SET_TILT_SPEED 'S' //degrees/second
#define INSTRUCTION_SET_SLIDER_SPEED 'X' //mm/second at the turret rim
#define INSTRUCTION_INVERT_PAN 'i'
#define INSTRUCTION_INVERT_TILT 'I'
#define INSTRUCTION_INVERT_SLIDER 'j'
#define INSTRUCTION_DEBUG_STATUS 'R'
#define INSTRUCTION_SAVE_TO_EEPROM 'U'
#define INSTRUCTION_NEW_SHOT_PROGRAM 'n' //Clears the shot program (and stops a running program)
#define INSTRUCTION_ADD_SHOT 'a' //a<pan>,<tilt>,<top>,<bottom>,<balls>: adds a shot, e.g. a-400,500,750,0,3 (pan and tilt in steps from home; tilt 0 or more)
#define INSTRUCTION_RUN_SHOT_PROGRAM 'g' //g<seconds per ball> runs the shot program, e.g. g2; g0 stops
#define INSTRUCTION_SLIDER_FEED 'x' //x<pause ms> feed balls at the current pan position, stopping the turret <pause ms> after each ball; x0 stops all feeding
#define INSTRUCTION_BOTTOM_MOTOR_SPEED 'b' //Bottom launcher wheel, PWM -2048 to 2048: at most half power (negative = opposite direction)
#define INSTRUCTION_TOP_MOTOR_SPEED 'B' //Top launcher wheel, PWM -2048 to 2048: at most half power (negative = opposite direction)

/*------------------------------------------------------------------------------------------------------------------------------------------------------*/

#define VERSION_NUMBER "3.9.4"

/*------------------------------------------------------------------------------------------------------------------------------------------------------*/

void initPanTilt(void);
void mainLoop(void);
void mainLoopIteration(void);

/*------------------------------------------------------------------------------------------------------------------------------------------------------*/

#endif
