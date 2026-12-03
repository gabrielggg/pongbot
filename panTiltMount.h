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
#define PIN_SLIDER_HALL 2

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

#define PAN_GEAR_RATIO 8.4705882352941176470588235294118 //144/17 teeth
#define TILT_GEAR_RATIO 3.047619047619047619047619047619 //64/21 teeth

//The slider stepper drives the ball turret. Each ball advances the turret by BALL_ADVANCE_MM measured at the rim.
//Slider distances and speeds (the 'X' command, the debug report) are in millimetres at the turret rim.
#define SLIDER_WHEEL_DIAMETER_MM 185.0
#define BALL_ADVANCE_MM 40.0
#define SLIDER_GEAR_RATIO 1.0 //Motor turns per turret turn: 1.0 = motor drives the turret directly

#define PAN_ACCELERATION 300.0 //degrees/second^2
#define TILT_ACCELERATION 150.0 //degrees/second^2
#define SLIDER_ACCELERATION 600.0 //mm/second^2 at the turret rim

/*------------------------------------------------------------------------------------------------------------------------------------------------------*/
/* Serial commands: one instruction character followed by an optional value, e.g. "p400", "x1500"                                                       */
/*------------------------------------------------------------------------------------------------------------------------------------------------------*/

#define MAX_STRING_LENGTH 10 //Longest command value; extra characters are dropped

#define INSTRUCTION_BYTES_SLIDER_PAN_TILT_SPEED 4 //Legacy binary joystick packet (4 + 6 bytes): read and ignored
#define INSTRUCTION_STEP_MODE 'm' //Pan/tilt step mode: m1, m2, m4, m8, m16 (the slider always stays at full step)
#define INSTRUCTION_PAN_MOVE 'p' //p<steps> relative move; p<L><C><R><seconds> sweep ('0' = stop at left/centre/right, 'x' = skip), e.g. p0x05; p0 stops the sweep
#define INSTRUCTION_TILT_MOVE 't' //t<steps> relative move
#define INSTRUCTION_SET_HOME 'h'
#define INSTRUCTION_ENABLE 'e' //Toggle the stepper drivers on/off
#define INSTRUCTION_SET_PAN_SPEED 's' //degrees/second
#define INSTRUCTION_SET_TILT_SPEED 'S' //degrees/second
#define INSTRUCTION_SET_SLIDER_SPEED 'X' //mm/second at the turret rim
#define INSTRUCTION_INVERT_PAN 'i'
#define INSTRUCTION_INVERT_TILT 'I'
#define INSTRUCTION_INVERT_SLIDER 'j'
#define INSTRUCTION_DEBUG_STATUS 'R'
#define INSTRUCTION_SAVE_TO_EEPROM 'U'
#define INSTRUCTION_SLIDER_FEED 'x' //x<pause ms> start feeding balls with the slider stepper, x0 stop
#define INSTRUCTION_DC_MOTOR_1_SPEED 'b' //PWM 0-4095
#define INSTRUCTION_DC_MOTOR_2_SPEED 'B' //PWM 0-4095

/*------------------------------------------------------------------------------------------------------------------------------------------------------*/

#define VERSION_NUMBER "3.3.0"

/*------------------------------------------------------------------------------------------------------------------------------------------------------*/

void initPanTilt(void);
void mainLoop(void);
void mainLoopIteration(void);

/*------------------------------------------------------------------------------------------------------------------------------------------------------*/

#endif
