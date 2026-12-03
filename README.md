# pongbot

Arduino Nano firmware for pongbot. It drives:

- a **pan/tilt head** on two stepper motors,
- a **ball turret** on a third stepper motor (the board's "slider" output), which advances one ball at a time,
- **two DC motors** through a PCA9685 PWM board.

You control it with short text commands over serial at 9600 baud, through USB or the Bluetooth module.

- [Hardware](#hardware)
- [Building and uploading](#building-and-uploading)
- [Serial commands](#serial-commands)
- [How feeding and the pan sweep share time](#how-feeding-and-the-pan-sweep-share-time)
- [Step modes](#step-modes)
- [Settings saved in EEPROM](#settings-saved-in-eeprom)
- [Settings in the code](#settings-in-the-code)
- [How the code works](#how-the-code-works)
- [Test sketches](#test-sketches)

## Hardware

| What | Arduino Nano pin |
|---|---|
| Pan stepper: STEP / DIR | D4 / D3 |
| Tilt stepper: STEP / DIR | D6 / D5 |
| Turret ("slider") stepper: STEP / DIR | D8 / D7 |
| Enable for all three stepper drivers (LOW = on) | D12 |
| Step mode MS1 / MS2 / MS3, shared by all three drivers | D11 / D10 / D9 |
| PCA9685 PWM board (I2C address 0x40): SDA / SCL | A4 / A5 |

The stepper drivers are A4988s and the motors are 200 steps per turn (1.8° per step). The board's Hall sensor and camera shutter pins aren't used.

The DC motors are driven from PCA9685 channels at 1 kHz:

| DC motor | PCA9685 channels (IN1 / IN2) |
|---|---|
| Motor 1 (`b` command) | 0 / 1 |
| Motor 2 (`B` command) | 2 / 3 |
| Motor 3, the old turret motor | 4 / 5 (always off) |

## Building and uploading

1. Put these three files in a folder named `pan_tilt_mount_nano_code_pcb`:
   - `pan_tilt_mount_nano_code_pcb.ino`
   - `panTiltMount.h`
   - `panTiltMount.cpp`

   Keep `dcmotorspwm.ino` and `noreverseandspintest.ino` out of that folder. The Arduino IDE compiles every `.ino` file in a folder together, so the build would fail.
2. Install the libraries:
   - **AccelStepper** by Mike McCauley, from the Library Manager.
   - **Adafruit PWM Servo Driver Library**, from the Library Manager. Accept its dependency, Adafruit BusIO.
   - **Iibrary** by isaac879: download https://github.com/isaac879/Iibrary and copy its inner `Iibrary` folder (the one containing `Iibrary.h`) into your Arduino `libraries` folder.

   `EEPROM` and `Wire` come with the Arduino AVR boards package.
3. Select **Arduino Nano** with processor **ATmega328P**. Many clone boards need **ATmega328P (Old Bootloader)** instead. Then upload.

The first boot after uploading saves the default settings to EEPROM.

## Serial commands

Use 9600 baud. Each command is one letter followed by an optional number, for example `p400` or `x1500`.

- Letters are case-sensitive: `s` and `S` are different commands.
- End each command with a line ending (newline, carriage return or both), or wait at least 20 ms before sending the next one. Without a line ending, a command ends 20 ms after its first character, and anything sent sooner gets joined onto it.
- Values longer than 10 characters are cut off.
- Unknown letters are ignored.

### Quick reference

| Command | What it does |
|---|---|
| `x<ms>` | Start feeding balls, pausing `<ms>` milliseconds between balls |
| `x0` | Stop feeding balls |
| `p<steps>` | Move pan by a number of steps |
| `p<L><C><R><seconds>` | Start the automatic pan sweep |
| `p0` | Stop the automatic pan sweep |
| `t<steps>` | Move tilt by a number of steps |
| `h` | Make the current position home |
| `e` | Turn the stepper drivers off, or back on |
| `m<mode>` | Pan/tilt step mode: 1, 2, 4, 8 or 16 |
| `s<°/s>` | Pan maximum speed |
| `S<°/s>` | Tilt maximum speed |
| `X<mm/s>` | Turret maximum speed |
| `i<0 or 1>` | Pan direction: normal or reversed |
| `I<0 or 1>` | Tilt direction: normal or reversed |
| `j<0 or 1>` | Turret direction: normal or reversed |
| `b<0-4095>` | DC motor 1 speed |
| `B<0-4095>` | DC motor 2 speed |
| `U` | Save the settings to EEPROM |
| `R` | Print a status report |

Example session:

```
b3000     DC motor 1 at about 73 %
B3000     DC motor 2 at about 73 %
x1500     feed a ball, pause 1.5 s, repeat
p00005    sweep left, centre and right, 5 s at each
x0        stop feeding
p0        stop the sweep
b0        DC motor 1 off
B0        DC motor 2 off
```

### Ball turret: `x`

**`x<ms>`** starts feeding. The turret advances by one ball, waits `<ms>` milliseconds, and repeats. The first ball goes straight away.

- The pause can be 1 to 30000 ms. Larger values are capped at 30000.
- Sending `x` again while feeding only changes the pause.
- An advance takes about 0.43 s with the default speed, so `x1500` feeds a ball roughly every 1.9 s. The turret also waits while pan or tilt are moving (see [How feeding and the pan sweep share time](#how-feeding-and-the-pan-sweep-share-time)).
- Reply: `Slider pause: 1500 ms`

**`x0`** stops feeding. A ball that's already moving finishes its advance, so the turret stays lined up with the balls. Reply: `Slider stopped.`

With the default settings, one ball is 40 mm at the rim of the 185 mm turret: 13.77 full steps, or about 24.8° of turret rotation. That isn't a whole number of steps, so each advance is 13 or 14 steps and the leftover fraction is carried over to the next ball. The turret never drifts out of line with the balls.

### Pan: `p`

The value after `p` is read in one of three ways.

**`p<steps>`: manual move.** Moves pan by `<steps>`, counted from where it's already heading. Negative values move the other way. A manual move cancels the automatic sweep. At 1/8 step, one step is about 0.027°, so `p400` is about 10.6°. Reply: `Manual pan movement: 400 steps`

**`p<L><C><R><seconds>`: automatic sweep.** The first three characters choose the positions to stop at, in the order left, centre, right: `0` means stop there and `x` means skip it. The rest is the pause at each position, in seconds (1 to 32767).

| Position | Pan steps from home | Angle at 1/8 step |
|---|---|---|
| Left | −400 | about −10.6° |
| Centre | 0 | 0° |
| Right | +400 | about +10.6° |

Pan bounces between the chosen positions (left, centre, right, centre, left, …) and pauses at each one. With only one position chosen, it goes there and stays.

| Example | Result |
|---|---|
| `p00005` | Left, centre and right, 5 s at each |
| `p0x010` | Left and right only, 10 s at each |
| `px0x03` | Go to the centre and stay |

- Sending the same positions with a different pause only changes the pause. Different positions restart the sweep from the leftmost chosen position.
- Reply: `Pan sweep configured. Pause: 5 seconds.`, or `Invalid pan sweep command.` if all three positions are skipped or the pause is 0.
- A value only counts as a sweep if its first three characters are all `0` or `x` and at least one digit follows. Anything else is a manual move, so to move 10 steps send `p10`: `p00010` would start a sweep.

**`p0`: stop the sweep.** Pan slows down and stops. Reply: `Pan sweep stopped.`

### Tilt: `t`

**`t<steps>`** moves tilt by `<steps>`, counted from where it's already heading. Positive values turn the tilt motor backwards (as in the original firmware). Use `I1` to flip the direction. At 1/8 step, one step is about 0.074°, so `t100` is about 7.4°. No reply.

### Home, drivers and step mode: `h`, `e`, `m`

**`h`** makes the current position home (0) for pan and tilt, and for the turret unless it's in the middle of an advance. Sweep positions are measured from pan's home. At power-on, home is wherever the motors happen to be. No reply.

**`e`** turns all three stepper drivers off, or back on. Replies: `Motors disabled.` and `Motors enabled.` While the drivers are off, the motors can be turned by hand without the firmware noticing, and any moves you send are counted but not made. Send `h` after turning them back on if anything moved.

**`m<mode>`** sets the pan/tilt step mode: `1`, `2`, `4`, `8` or `16`, meaning full step to 1/16 step. The default is 8. The turret always stays at full step. Reply: `Set to 16 step mode.`

- Pan and tilt positions are converted, so their angles stay the same. Speeds in °/s stay the same too.
- It cancels any pan or tilt move in progress, so send it while they're still.
- `p` and `t` values are counted in steps of the current mode, and so are the sweep positions (±400). At 1/16 step, `p400` and the sweep cover half the angle they do at 1/8.
- An invalid mode is rejected: `Invalid step mode... Enter a 1, 2, 4, 8, 16 for corresponding step mode.`

### Speeds and directions: `s`, `S`, `X`, `i`, `I`, `j`

| Command | Sets | Default | Reply |
|---|---|---|---|
| `s<°/s>` | Pan maximum speed | 2000 | `Max pan speed: 90.0 º/s.` |
| `S<°/s>` | Tilt maximum speed | 2000 | `Max tilt speed: 90.0 º/s.` |
| `X<mm/s>` | Turret maximum speed, measured at the rim | 100 | `Max slider speed: 150.0 mm/s.` |

- Speeds must be above 0 and below 100000. Other values are rejected with `Invalid pan speed.`, `Invalid tilt speed.` or `Invalid slider speed.`
- The pan and tilt default of 2000 °/s means "as fast as possible". The Nano can make about 4000 steps per second (AccelStepper's documented limit on a 16 MHz board), which is roughly 100 °/s for pan or 300 °/s for tilt at 1/8 step.
- The turret default of 100 mm/s is one turn in about 5.8 s, close to the speed of the old DC turret motor. A stepper has the most torque at low speed, so raise `X` gradually if you want faster advances.

| Command | Sets | Reply |
|---|---|---|
| `i0` / `i1` | Pan direction normal / reversed | `Pan inversion: 1` |
| `I0` / `I1` | Tilt direction normal / reversed | `Tilt inversion: 1` |
| `j0` / `j1` | Turret direction normal / reversed | `Slider inversion: 1` |

Speeds and directions take effect straight away. Send `U` to keep them after a restart.

### DC motors: `b`, `B`

**`b<0-4095>`** sets DC motor 1's PWM duty: 0 stops it (it coasts), 4095 is full speed, and `b2048` is about 50 %. **`B<0-4095>`** does the same for DC motor 2.

- Values outside 0 to 4095 are clamped.
- The motors only turn one way.
- They're off at every power-on, and their speeds aren't saved.
- No reply.

### Save and status: `U`, `R`

**`U`** saves the settings to EEPROM (see [Settings saved in EEPROM](#settings-saved-in-eeprom)). Reply: `Saved to EEPROM.`

**`R`** prints a status report. The motors pause while it prints (about half a second), so send it when nothing is moving. This is the report right after power-on with the default settings:

```
---Status---
Enable state: 1
Pan/tilt step mode: 8
Slider step mode: 1
Pan angle: 0.000º
Tilt angle: 0.000º
Slider position: 0.000mm
Pan max steps/s: 75294.117
Tilt max steps/s: 27089.947
Slider max steps/s: 34.412
Pan max speed: 2000.000º/s
Tilt max speed: 2000.000º/s
Slider max speed: 100.000mm/s
Slider steps per ball: 13.765
Ball feeder on: 0
Ball feeder pause: 500ms
Pan sweep on: 0
Pan sweep pause: 3000ms
Version: 3.3.0
---EEPROM---
Pan/tilt step mode: 8
Pan max speed: 2000.000º/s
Tilt max speed: 2000.000º/s
Slider max speed: 100.000mm/s
Pan invert: 0
Tilt invert: 0
Slider invert: 0
-------
```

The part above `---EEPROM---` is the live state. The part below it is what's saved in EEPROM, or `No valid saved settings.`

### Old joystick packet

A byte with the value 4 followed by 6 more bytes is the speed packet from the original pan/tilt app. It's read and ignored.

## How feeding and the pan sweep share time

The turret feeds in cycles: advance one ball, then pause for the `x` time. The turret and pan/tilt take turns:

1. The turret only starts an advance when pan and tilt are still and no sweep move is waiting.
2. When the sweep's pause at a position ends, the move to the next position waits for the turret's current cycle (advance and pause) to finish, then waits 250 ms more.
3. Pan moves. The turret starts the next ball once pan has stopped.

So pan never moves while a ball is being advanced, and a long `x` pause also slows down the sweep. Manual `p` and `t` commands don't wait for the pause. They only wait for an advance that's already under way, which takes about 0.4 s at the default turret speed.

## Step modes

The pan and tilt motors use 1/8 step for precision. The turret uses full step, where each step is a strong 1.8° pull, which is better for pushing balls.

The step-mode pins (MS1 to MS3) are wired to all three A4988 drivers together, so the drivers can't each have a different mode at once. The firmware shares the pins:

- Normally the pins are set to the pan/tilt mode (1/8).
- For each ball, the turret switches the pins to full step, makes its advance, then switches them back.

An A4988 only applies a new step mode on its next step pulse, and pan and tilt are never sent a pulse while the pins are at full step, so they aren't affected. This is why the turret and pan/tilt never move at the same time.

The most torque a stepper can give is still set by its driver's current limit (the Vref potentiometer). If the turret stalls, raise Vref on the turret's driver, staying within the motor's rated current.

## Settings saved in EEPROM

| Setting | Default | Command |
|---|---|---|
| Pan/tilt step mode | 8 (1/8 step) | `m` |
| Pan maximum speed | 2000 °/s | `s` |
| Tilt maximum speed | 2000 °/s | `S` |
| Turret maximum speed | 100 mm/s | `X` |
| Pan, tilt and turret directions | Normal | `i`, `I`, `j` |

- Settings take effect straight away but are only kept after a restart if you send `U`.
- At power-on, the saved settings are loaded.
- If you change a default in `DEFAULT_SETTINGS` (in `panTiltMount.cpp`) and upload again, the next power-on replaces the saved settings with the new defaults.

These aren't saved and are reset at every power-on: ball feeding (off), the pan sweep (off), the DC motors (off) and the positions (home is wherever the motors are).

## Settings in the code

In `panTiltMount.h`:

| Constant | Default | Meaning |
|---|---|---|
| `SLIDER_WHEEL_DIAMETER_MM` | 185 | Turret diameter in mm |
| `BALL_ADVANCE_MM` | 40 | How far the turret's rim moves for each ball, in mm |
| `SLIDER_GEAR_RATIO` | 1.0 | Motor turns per turret turn (1.0 means the motor drives the turret directly) |
| `SLIDER_ACCELERATION` | 600 | Turret acceleration, mm/s² at the rim |
| `PAN_ACCELERATION` | 300 | Pan acceleration, °/s² |
| `TILT_ACCELERATION` | 150 | Tilt acceleration, °/s² |
| `PAN_GEAR_RATIO` | 144/17 | Pan gear reduction (teeth) |
| `TILT_GEAR_RATIO` | 64/21 | Tilt gear reduction (teeth) |
| `DEFAULT_PAN_TILT_STEP_MODE` | `EIGHTH_STEP` | Pan/tilt step mode in the default settings |
| `BAUD_RATE` | 9600 | Serial speed |

In `panTiltMount.cpp`:

| Constant | Default | Meaning |
|---|---|---|
| `DEFAULT_SETTINGS` | See above | Defaults for the settings saved in EEPROM |
| `PAN_SWEEP_POSITION_STEPS` | 400 | Distance of the left and right sweep positions from home, in pan steps |
| `PAN_AFTER_FEEDER_DELAY_MS` | 250 | Extra wait between the end of a turret cycle and a sweep move |
| `MAX_FEEDER_PAUSE_MS` | 30000 | Longest `x` pause |
| `SERIAL_COMMAND_WINDOW_MS` | 20 | How long a command without a line ending can take to arrive |
| `PCA9685_PWM_FREQUENCY` | 1000 | DC motor PWM frequency in Hz |

If you change the turret constants, send `R` and check that "Slider steps per ball" is right for your turret.

## How the code works

| File | Contents |
|---|---|
| `pan_tilt_mount_nano_code_pcb.ino` | Arduino entry point: `setup()` calls `initPanTilt()` and `loop()` calls `mainLoop()` |
| `panTiltMount.h` | Pin map, step modes, mechanical constants and command letters |
| `panTiltMount.cpp` | Everything else |
| `dcmotorspwm.ino`, `noreverseandspintest.ino` | Separate DC motor test programs (see [Test sketches](#test-sketches)) |

The main loop never waits. On each pass it reads any serial bytes that have arrived, sends step pulses to the motors that currently own the step-mode pins (the turret, or pan and tilt), then updates the pan sweep and the ball feeder.

The functions in `panTiltMount.cpp`, by section:

**Setup and main loop**

- `initPanTilt()`: starts serial, sets up the pins, loads the settings, sets the pins to the pan/tilt step mode, applies speeds, accelerations and directions, turns the stepper drivers on, starts the PCA9685 and turns the DC motors off.
- `mainLoop()`: runs `mainLoopIteration()` forever.
- `mainLoopIteration()`: one pass of the main loop, as described above.

**Shared step-mode pins**

- `writeStepModePins(mode)`: sets MS1 to MS3 for a step mode, using the A4988 table.
- `isValidStepMode(mode)`: true for 1, 2, 4, 8 and 16.
- `panTiltMoving()`: true while pan or tilt still have steps to make.
- `claimStepModePinsForSlider()`: switches the pins to full step for the turret. Refuses while pan or tilt are moving.
- `returnStepModePinsToPanTilt()`: switches the pins back to the pan/tilt step mode.
- `applyPanTiltScaling()`: works out steps per degree for the current step mode and applies the pan/tilt speeds and accelerations.
- `setPanTiltStepMode(mode)`: the `m` command.

**Ball feeder**

- `startFeeder(pauseMs)` and `stopFeeder()`: the `x` command.
- `updateFeeder(now)`: runs the feed cycle. It ends an advance and starts the pause, or starts the next advance once the pause is over, pan and tilt are still and no sweep move is waiting.
- `nextBallSteps()`: the number of steps for the next ball, carrying the leftover fraction of a step over to the next one.

**Pan sweep**

- `startPanSweep(positions, dwellMs)`: builds the route from the chosen positions and queues the move to the first one.
- `updatePanSweep(now)`: waits for pan to arrive, holds each position for the pause, queues the next move, and lets a queued move go once the turret's cycle has ended and 250 ms have passed.
- `queuePanSweepMove(target)`: queues a move to a pan position, in steps from home.
- `panSweepPositionSteps(position)`: turns left, centre and right into −400, 0 and +400 steps.
- `cancelPanSweep()`: turns the sweep off and leaves the current move alone.
- `stopPanSweep()`: turns the sweep off and slows pan to a stop (the `p0` command).

**Pan, tilt and drivers**

- `panMoveSteps(steps)` and `tiltMoveSteps(steps)`: relative moves, for the `p` and `t` commands.
- `setPanInverted()`, `setTiltInverted()` and `setSliderInverted()`: the `i`, `I` and `j` commands.
- `toggleSteppersEnabled()`: the `e` command.
- `panDegreesToSteps()`, `tiltDegreesToSteps()`, `panStepsToDegrees()`, `tiltStepsToDegrees()`, `sliderMillimetresToSteps()` and `sliderStepsToMillimetres()`: unit conversions.

**DC motors**

- `setDcMotor(in1, in2, speed)`: sets one DC motor's PWM (0 to 4095) on the PCA9685.
- `stopDcMotors()`: turns all three DC motor outputs off.

**Serial commands**

- `pollSerial(now)`: collects the bytes that have arrived into a command without waiting, and skips the old joystick packet.
- `executeCommand()`: runs the collected command.
- `handleCommand(instruction, value)`: chooses what to do for each command letter.
- `handlePanCommand(value)` and `parsePanSweep(...)`: the three forms of the `p` command.
- `handleFeederCommand(pauseMs)`: the `x` command.

**Settings and status**

- `loadSettings()`: runs at power-on. Loads the saved settings, or saves the defaults if nothing valid is saved or the defaults have changed.
- `saveSettings()`: the `U` command.
- `readSavedSettings(out)`: reads the saved settings and checks them.
- `defaultsFingerprint()`: a hash of `DEFAULT_SETTINGS`, saved with the settings so a change of defaults can be detected.
- `settingsAreValid(s)` and `isValidSpeed(speed)`: sanity checks for loaded and received values.
- `debugReport()` and `printSettings(s)`: the `R` report.

## Test sketches

These are separate programs for testing DC motors 1 and 2 on the PCA9685. Each one needs its own folder with the same name as the file, for example `dcmotorspwm/dcmotorspwm.ino`. Uploading one replaces the pongbot firmware until you upload the firmware again.

- `dcmotorspwm.ino`: runs both motors together at four speeds (PWM 3000, 3350, 3700 and 4095). At each speed it runs 5 s forwards and then 5 s backwards, braking for 0.5 s before each change of direction.
- `noreverseandspintest.ino`: keeps motor 1 at full speed and steps motor 2 through 75 %, 50 % and 25 %, 5 s each, repeating.

## Credits

Based on isaac879's pan/tilt mount firmware.
