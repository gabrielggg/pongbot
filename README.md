# pongbot

Arduino Nano firmware for pongbot, in the [`arduino`](arduino) folder. It drives:

- a **pan/tilt head** on two stepper motors,
- a **ball turret** on a third stepper motor (the board's "slider" output). For each ball it turns until a **ball switch** reports the ball fired, then stops for a while,
- **two launcher wheels** (DC motors) through a PCA9685 PWM board. They can turn either way, and the speed difference between the top and bottom wheel gives the ball topspin or backspin.

A **ball program** such as `p353-2` fires 3 balls to the left, 5 to the center and 3 to the right, one ball every 2 seconds.

A **shot program** sends each ball where you choose: up to 16 shots, each with its own pan and tilt position, wheel speeds (spin) and number of balls.

You control it with short text commands over serial at 9600 baud, through USB or the Bluetooth module, or with the [Android app](#android-app) or the [iPhone app](#iphone-app).

- [Android app](#android-app)
- [iPhone app](#iphone-app)
- [Hardware](#hardware)
- [Building and uploading](#building-and-uploading)
- [Serial commands](#serial-commands)
- [How feeding works](#how-feeding-works)
- [Step modes](#step-modes)
- [Settings saved in EEPROM](#settings-saved-in-eeprom)
- [Settings in the code](#settings-in-the-code)
- [How the code works](#how-the-code-works)

## Android app

The [`android`](android) folder has an app that controls the robot over Bluetooth. You tap targets anywhere on a picture of the table, each with topspin, backspin or no spin, and the app sends them as a shot program. It works out pan and tilt for each spot from your tested shots, and corrects them from test balls you mark on the table. It also runs the left, center and right ball programs, sets the spin, aims the robot and changes its settings. A demo mode lets you try it without the robot. See [android/README.md](android/README.md) to install and use it.

## iPhone app

The [`ios`](ios) folder has the same app for iPhone, built from the Android app's code with Compose Multiplatform. GitHub's Mac runners build it, and the unsigned IPA is kept in [`ios/ipa`](ios/ipa): install it with AltStore or Sideloadly. An iPhone reaches the robot over Bluetooth Low Energy, so the robot needs a dual-mode JDY-33 module in place of the JDY-31. The Android app works with the JDY-33 too. See [ios/README.md](ios/README.md).

## Hardware

| What | Arduino Nano pin |
|---|---|
| Pan stepper: STEP / DIR | D4 / D3 |
| Tilt stepper: STEP / DIR | D6 / D5 |
| Turret ("slider") stepper: STEP / DIR | D8 / D7 |
| Enable for all three stepper drivers (LOW = on) | D12 |
| Step mode MS1 / MS2 / MS3, shared by all three drivers | D11 / D10 / D9 |
| Ball switch | D2 |
| PCA9685 PWM board (I2C address 0x40): SDA / SCL | A4 / A5 |

The stepper drivers are A4988s and the motors are 200 steps per turn (1.8° per step). The board's other Hall sensor pins and its camera shutter pin aren't used.

**Ball switch.** The balls sit in a row in the turret, and the ball in position presses the switch: it keeps it pressed while the turret is stopped, until the turret moves it on and the next ball takes its place. Wire the switch to D2, the slider Hall sensor input on the original board.

- **Wiring:** the switch is a microswitch with three terminals, C, NO and NC, like the SV-166-1C25 roller lever switch from the AR3 arm. Wire C to GND and NO to D2, and leave NC free. This is the only wiring the firmware supports. D2 has its internal pull-up on, so it reads HIGH at rest and LOW while the switch is pressed.
- **Between two balls** the switch is released only for a moment, as the gap between them passes it: the firmware catches that even if it lasts a fraction of a millisecond (see [How feeding works](#how-feeding-works)).
- **Checking it:** while the robot isn't feeding, each press prints `Ball switch pressed.`. `R` shows whether the switch reads `pressed` or `released` right now, and the presses counted since power-on.
- **Noise:** run the switch wires away from the motor wires and twist them together. Electrical noise on a long switch wire can hide a press or look like one.

The DC motors are driven from PCA9685 channels at 1 kHz:

| DC motor | PCA9685 channels (IN1 / IN2) |
|---|---|
| Bottom launcher wheel, motor 1 (`b` command) | 0 / 1 |
| Top launcher wheel, motor 2 (`B` command) | 2 / 3 |
| Motor 3, the old turret motor | 4 / 5 (always off) |

## Building and uploading

1. Open `arduino/pan_tilt_mount_nano_code_pcb/pan_tilt_mount_nano_code_pcb.ino` in the Arduino IDE. That folder holds the whole firmware: the sketch, `panTiltMount.h` and `panTiltMount.cpp`. Keep the folder's name: the Arduino IDE only opens a sketch from a folder named after it.
2. Install the libraries:
   - **AccelStepper** by Mike McCauley, from the Library Manager.
   - **Adafruit PWM Servo Driver Library**, from the Library Manager. Accept its dependency, Adafruit BusIO.
   - **Iibrary** by isaac879: download https://github.com/isaac879/Iibrary and copy its inner `Iibrary` folder (the one containing `Iibrary.h`) into your Arduino `libraries` folder.

   `EEPROM` and `Wire` come with the Arduino AVR boards package.
3. Select **Arduino Nano** with processor **ATmega328P**. Many clone boards need **ATmega328P (Old Bootloader)** instead. Then upload.

The first boot after uploading saves the default settings to EEPROM.

## Serial commands

Use 9600 baud. Each command is one letter followed by an optional value, for example `p400` or `x1500`.

- Letters are case-sensitive: `s` and `S` are different commands.
- End each command with a line ending (newline, carriage return or both), or wait at least 50 ms before sending the next one. Without a line ending, a command ends once nothing more has arrived for 50 ms, and anything sent sooner gets joined onto it.
- A value can be up to 32 characters, and a number up to 9 digits. A longer command isn't run: the reply is `Invalid command: longer than 32 characters.`
- Unknown letters are ignored.

**Calibrate first.** After power-on the robot won't move: put it at home by hand, the gun resting on its stop and pointing straight down the middle of the table, then send `h`. Until then it refuses anything that moves it. See [Calibration](#calibration-drivers-and-step-mode-h-e-m).

### Quick reference

| Command | What it does |
|---|---|
| `p<L><C><R>-<seconds>` | Ball program: balls at the left, center and right, one ball every `<seconds>` |
| `p<steps>` | Move pan by a number of steps |
| `p0` | Stop the ball program |
| `n` | Clear the shot program |
| `a<pan>,<tilt>,<top>,<bottom>,<balls>` | Add a shot to the shot program |
| `g<seconds>` | Run the shot program, one ball every `<seconds>` |
| `g0` | Stop the shot program |
| `x<ms>` | Feed balls at the current pan position, stopping the turret `<ms>` after each ball |
| `x0` | Stop all feeding |
| `t<steps>` | Move tilt by a number of steps |
| `h` | Calibrate: the robot is at home. Nothing moves until it's sent |
| `e` | Turn the stepper drivers off (then calibrate again), or back on |
| `m<mode>` | Pan/tilt step mode: 1, 2, 4, 8 or 16 |
| `s<°/s>` | Pan maximum speed |
| `S<°/s>` | Tilt maximum speed |
| `X<mm/s>` | Turret maximum speed |
| `i<0 or 1>` | Pan direction: normal or reversed |
| `I<0 or 1>` | Tilt direction: normal or reversed |
| `j<0 or 1>` | Turret direction: normal or reversed |
| `B<-2048 to 2048>` | Top wheel speed (negative turns it backwards), at most half power |
| `b<-2048 to 2048>` | Bottom wheel speed (negative turns it backwards), at most half power |
| `U` | Save the settings to EEPROM |
| `R` | Print a status report |

Example session:

```
h          calibrate: the robot is at home (nothing moves before this)
B750       top wheel at about 18 %
b0         bottom wheel stopped: topspin
t500       aim a little higher
p353-2     3 balls left, 5 center, 3 right, one ball every 2 s, repeating
p353-1.5   same balls, one every 1.5 s
p0         stop the program
B0         top wheel off
```

### Ball program: `p<L><C><R>-<seconds>`

**`p353-2`** fires 3 balls at the left, then 5 at the center, then 3 at the right, one ball every 2 seconds. Then it starts again from the left. It keeps going until you send `p0`, `x0` or a manual pan move. If the turret runs out of balls, it keeps turning, looking for the next one, until you stop it.

- The three digits are the number of balls at the left, center and right, 0 to 9 each. A 0 skips that side: `p303-2` alternates between left and right.
- The number after `-` is the time per ball in seconds, up to 60. Decimals work: `p132-1.5`.
- The `-<seconds>` part is required. Without it, `p353` is a manual pan move of 353 steps.
- Pan moves to the next side 250 ms after the last ball at a side has been fired. The turret waits for pan to arrive.
- Sending the same three digits with a different time per ball changes the rate from the next ball, without starting over. Different digits start a new program from the left.
- Every ball is counted by the ball switch, so a side gets exactly its number of balls.

| Position | Pan steps from home | Angle at 1/8 step |
|---|---|---|
| Left | −400 | about −10.6° |
| Center | 0 | 0°, straight down the center line |
| Right | +400 | about +10.6° |

Replies, with the default turret speed:

```
Ball program: left 3, center 5, right 3, 2.00 s per ball.
Turret per ball: about 391 ms turning, 1609 ms stopped.
Left 1/3. Turret stop: 1609 ms
Left 2/3. Turret stop: 1610 ms
Left 3/3. Turret stop: 1610 ms
Center 1/5. Turret stop: 1610 ms
...
```

`Invalid ball program.` means all three digits were 0, or the time per ball wasn't more than 0 and at most 60 seconds.

### Time per ball and turret speed

Each ball takes the time the turret turns until the switch is pressed, plus the time it then stays stopped:

**time per ball = turning time + stop time**

The turret turns at a fixed speed, so the firmware sets the rate with the stop time. After every ball it works out:

**stop time = time per ball − turning time**

For the turning time it starts from a calculated value (391 ms at the default turret speed) and then uses the average of the real turning times it measures, so it adapts to your turret. If the time per ball is shorter than the turning time, the turret doesn't stop at all, and the program reply adds `Too fast for the turret: the fastest is about 0.39 s per ball.`

At fast rates, moving to another side takes longer than the stop time (the 250 ms wait plus the pan move), so the first ball at the new side comes a little late. In the simulation it was about 0.15 s late at 1 s per ball, and on time at 1.5 s per ball or more.

The turret speed is the `X` setting. These numbers are calculated by the firmware for a 40 mm gap between balls:

| Turret speed (`X`) | Turret turns per second | Turning per ball | Fastest rate | Stop at 2 s per ball |
|---|---|---|---|---|
| 50 mm/s | 0.09 | 756 ms | 79 balls/min | 1244 ms |
| 75 mm/s | 0.13 | 505 ms | 119 balls/min | 1495 ms |
| **100 mm/s (default)** | 0.17 | 391 ms | 154 balls/min | 1609 ms |
| 150 mm/s | 0.26 | 296 ms | 202 balls/min | 1704 ms |
| 200 mm/s | 0.34 | 270 ms | 222 balls/min | 1730 ms |

The default of 100 mm/s is a good balance. A stepper's torque only drops at speeds well above 34 steps per second, so turning slower wouldn't give the turret more torque, it would only lower the fastest rate. Turning faster barely helps either: each ball is a short move that's mostly spent speeding up, so doubling the speed only saves about 0.12 s per ball.

### Shot program: `n`, `a`, `g`

A shot program sends each ball where you want it. Each shot has its own pan and tilt position, top and bottom wheel speeds and number of balls, so it sets the place, the length and the spin. A program can have up to 16 shots. The [Android app](#android-app) works out these numbers from the spots you tap on the table.

```
n                        clear the shot list
a-400,500,750,0,2        shot 1: left, tilt 500, topspin (B750 b0), 2 balls
a0,450,500,600,1         shot 2: center, tilt 450, backspin (B500 b600), 1 ball
a400,300,600,-300,3      shot 3: right, lower, stronger topspin, 3 balls
g2                       run it, one ball every 2 s, repeating
g1.5                     same shots, one ball every 1.5 s
g0                       stop
```

**`n`** clears the shot list, and stops the program if it's running. Reply: `Shot program cleared.`

**`a<pan>,<tilt>,<top>,<bottom>,<balls>`** adds a shot to the end of the list.

| Value | Meaning | Range |
|---|---|---|
| pan | Pan position in steps from home, the same way round as `p`. 0 is straight down the center line, −400 is the ball program's left side (−10.6° at 1/8 step) and 400 its right (+10.6°) | −3000 to 3000 |
| tilt | Tilt position in steps from home, the same way round as `t`: `500` is where `t500` takes the tilt from home (`406` is level on pongbot, 30° up from its rest). Never below home, never above `t700` at 1/8 step | 0 to 700 at 1/8 step (0 to 1400 at 1/16) |
| top, bottom | Wheel speeds, as for `B` and `b` | −2048 to 2048 |
| balls | Balls fired in a row at this shot | 1 to 9 |

- Reply: `Shot 1: pan -400, tilt 500, top 750, bottom 0, 2 balls`
- `Invalid shot.` means a value is missing, isn't a whole number or is out of range.
- `Invalid shot: the program is full.` after 16 shots.
- `Invalid shot: stop the program first.` while it's running. Send `g0` or `n` first.
- Send the `a` commands one at a time and wait for each reply. A reply takes about 50 ms to send at 9600 baud, and commands sent faster than the firmware answers them can overflow the Arduino's 64-byte input buffer. The app does this for you.

**`g<seconds>`** runs the list from the first shot, one ball every `<seconds>`. The time can be more than 0 and at most 60 seconds, and decimals work: `g1.5`. After the last shot it starts again from the first. It keeps going until you send `g0`, `n`, `p0`, `x0` or a manual pan move. If the turret runs out of balls, it keeps turning until you stop it. Sending `g` again while it runs only changes the rate, from the next ball.

```
Shot program: 3 shots, 6 balls per round, 2.00 s per ball.
Turret per ball: about 391 ms turning, 1609 ms stopped.
Shot 1 1/2. Turret stop: 1609 ms
Shot 1 2/2. Turret stop: 1609 ms
Shot 2 1/1. Turret stop: 1609 ms
...
```

- `Invalid shot program: add shots with 'a' first.` means the list is empty.
- `Invalid shot program: the time per ball must be more than 0 and at most 60 seconds.` means the time is wrong.

**`g0`** stops the program. The turret stops at once. Reply: `Ball program stopped.`

Between two shots:

1. After the last ball of a shot, the robot waits 250 ms for the ball to clear, then moves pan and tilt to the next shot. The turret waits until they've stopped.
2. If the next shot has different wheel speeds, the wheels are changed at the same time, and its first ball waits 1 s for them to get up to speed. If a wheel has to change direction, it brakes for 500 ms first, so the wait is 1.5 s. A slow wheel's 0.2 s kick-start (see [Launcher wheels](#launcher-wheels-and-spin-b-b)) fits in that wait.

So the first ball after a change of place or spin comes later than the time per ball. The balls within a shot keep the rhythm, and shots with the same wheel speeds don't wait for the wheels.

- Positions are counted from home, in steps of the current step mode (1/8 by default). Pan's home points straight down the table's center line (on pongbot the gun is centered on it), and tilt's home is the gun's rest position, 30° below level (see [Tilt](#tilt-t)).
- The wheels keep their last speeds when the program stops. Send `B0` and `b0` to stop them.
- A `p` ball program replaces the shot list, and `a` after a `p` program starts a new list.
- The list isn't saved: it's empty after every power-on.

### Feeding at one position: `x`

**`x<ms>`** feeds balls at the current pan position. The turret turns until the switch reports a ball, stops for `<ms>` milliseconds, and repeats. The first ball goes straight away.

- The pause can be 1 to 30000 ms. Larger values are capped at 30000.
- Sending `x` again while feeding only changes the pause.
- `x` ends a running ball program.
- Each ball also takes the turning time, about 0.4 s at the default speed, so `x1500` fires a ball roughly every 1.9 s.
- Replies: `Slider pause: 1500 ms`, then `Ball fired. Turret stop: 1500 ms` after each ball.

**`x0`** stops all feeding, including a ball program. The turret stops at once. Reply: `Slider stopped.`

### When no ball reaches the switch

The turret turns until the switch is pressed, however far that is: there's no limit. If the turret is empty, or the switch isn't connected or isn't pressed by the balls, it keeps turning until you stop feeding with `x0`, `p0` or `g0`. `R` shows whether the switch reads `pressed` or `released` right now, which helps when checking the wiring.

Firmware before 3.8.0 stopped feeding instead after 120 mm of turning without a ball, and printed `No ball reached the switch: feeding stopped.`

### Pan: `p<steps>` and `p0`

**`p<steps>`** moves pan by `<steps>`, counted from where it's already heading. Negative values move the other way. It ends a running ball program. At 1/8 step, one step is about 0.027° (144:17 pan gears), so `p400` turns pan 10.6°. From home, which points exactly down the table's center line, `p400` takes it to +10.6° and `p-400` to −10.6°. Reply: `Manual pan movement: 400 steps`

**`p0`** stops the ball program. The turret stops at once and pan slows down and stops. Reply: `Ball program stopped.`

Any other `p` value is rejected with `Invalid pan command.`

### Tilt: `t`

**`t<steps>`** moves tilt by `<steps>`, counted from where it's already heading. Positive values turn the tilt motor backwards (as in the original firmware). Use `I1` to flip the direction. At 1/8 step, one step is about 0.074°, so `t100` is about 7.4°. No reply.

Tilt never goes below home. On pongbot, tilt's home is where the gun rests on its stop: 30° below level, 60° up from straight down (measured). With the tilt's 64/21 gears, 400 steps turn the gun 29.5°, so `t406` makes it level. The stop is a physical limit, so a `t` move that would go below home stops at home, instead of pushing against the stop and losing steps. For the same reason, calibrate (`h`) with the gun resting on its stop.

Tilt never goes above `t700` either, counted at 1/8 step from that rest position: 51.7° up from rest, 21.7° above level (`TILT_MAX_EIGHTH_STEPS`). A `t` move that would go higher stops at `t700`, and a shot asking for more is refused. In other step modes the top is the same angle: `t1400` at 1/16 step, `t350` at 1/4 step.

### Calibration, drivers and step mode: `h`, `e`, `m`

**`h`** calibrates: it tells the robot it's at home. Put it there by hand first: the gun resting on its stop and pointing straight down the middle of the table. Pan and tilt then count from there (the turret too), the stepper drivers turn on if they were off, and the robot may move. Ball program and shot positions are measured from home. Replies: `Motors enabled.` (if they were off) and `Home set: pan and tilt count from here.` If the robot was feeding, it stops first (`Slider stopped.`), so a running program can't carry on from a home that moved.

Until it's calibrated, the robot refuses anything that moves it, with `Not calibrated: put the robot at home and send h.`:

- `p` moves and ball programs, `t`, `x`, `g`, and `B` or `b` other than 0.
- Stopping always works (`p0`, `g0`, `x0`, `B0`, `b0`), and so do the shot list (`n`, `a`), the settings, `U` and `R`.

At power-on the robot isn't calibrated, and its stepper drivers are off so that pan and tilt can be turned by hand to home. It says so: `Motors disabled.` and `Not calibrated: put the robot at home and send h.` The status report shows `Calibrated: 0` or `1`.

**`e`** turns all three stepper drivers off, or back on. Replies: `Motors disabled.` and `Motors enabled.` While they're off, pan and tilt can be turned by hand, so turning them off also stops feeding and the wheels (`Slider stopped.`, `Top motor: 0`, `Bottom motor: 0`) and forgets home (`Not calibrated: ...`). Send `h` once the robot is back at home: `e` alone turns the drivers back on but doesn't calibrate, while `h` does both.

**`m<mode>`** sets the pan/tilt step mode: `1`, `2`, `4`, `8` or `16`, meaning full step to 1/16 step. The default is 8. The turret always stays at full step. Reply: `Set to 16 step mode.`

- Pan and tilt positions are converted, so their angles stay the same. Speeds in °/s stay the same too.
- It cancels any pan or tilt move in progress, so send it while they're still.
- `p` and `t` values are counted in steps of the current mode, and so are the ball program positions (±400) and the shot positions. At 1/16 step, `p400` and the program's sides cover half the angle they do at 1/8.
- An invalid mode is rejected: `Invalid step mode... Enter a 1, 2, 4, 8, 16 for corresponding step mode.`

### Speeds and directions: `s`, `S`, `X`, `i`, `I`, `j`

| Command | Sets | Default | Reply |
|---|---|---|---|
| `s<°/s>` | Pan maximum speed | 2000 | `Max pan speed: 90.0 º/s.` |
| `S<°/s>` | Tilt maximum speed | 2000 | `Max tilt speed: 90.0 º/s.` |
| `X<mm/s>` | Turret maximum speed, measured at the rim | 100 | `Max slider speed: 150.0 mm/s.` |

- Speeds must be above 0 and below 100000. Other values are rejected with `Invalid pan speed.`, `Invalid tilt speed.` or `Invalid slider speed.`
- The pan and tilt default of 2000 °/s means "as fast as possible". The Nano can make about 4000 steps per second (AccelStepper's documented limit on a 16 MHz board), which is roughly 100 °/s for pan or 370 °/s for tilt at 1/8 step.
- For the turret speed, see [Time per ball and turret speed](#time-per-ball-and-turret-speed).

| Command | Sets | Reply |
|---|---|---|
| `i0` / `i1` | Pan direction normal / reversed | `Pan inversion: 1` |
| `I0` / `I1` | Tilt direction normal / reversed | `Tilt inversion: 1` |
| `j0` / `j1` | Turret direction normal / reversed | `Slider inversion: 1` |

Speeds and directions take effect straight away. Send `U` to keep them after a restart.

### Launcher wheels and spin: `B`, `b`

**`B<speed>`** sets the top wheel and **`b<speed>`** the bottom wheel, as a PWM duty out of 4095. 0 stops the wheel (it coasts). The wheels never go above half power, `B2048` (`DC_MOTOR_MAX_PWM`): stronger makes the robot vibrate too much.

- Positive values turn a wheel the way it has always turned. Negative values turn it the opposite way.
- When a wheel has to change direction, it's braked for 500 ms first, then started the other way. A new speed sent during those 500 ms is applied when the braking ends.
- About 500 is the least that starts a wheel turning by itself. So a wheel asked for 650 or less from standstill (or after braking to change direction) gets 800 for 0.2 s first to break it loose, then drops to the speed asked for. A wheel that's already turning changes speed straight away. During the kick, another speed of 650 or less waits for the kick to end, while 0 or more than 650 applies at once.
- Values outside −2048 to 2048 are clamped, and a shot asking for more is refused.
- The wheels are off at every power-on, and their speeds aren't saved.
- Replies: `Top motor: 750`, or `Bottom motor: -300 (braking first)` when the wheel has to change direction. They give the speed asked for, kick-start or not, and so does the status report.

The speed difference between the wheels gives the ball its spin:

- **Topspin:** the top wheel turns faster than the bottom one. Tested from video: `B750 b0 t500` (the gun about 9° up) bounces about 2.03 m from the robot's end line, 66 cm past the net.
- **Backspin:** the bottom wheel turns faster than the top one. Tested from video: `B500 b600 t450` (about 5° up) bounces about 2.2 m from the robot's end line, 83 cm past the net: a long ball. `B0 b600 t500` (about 9° up, bottom wheel only, strong backspin) bounces about 1.96 m out, 59 cm past the net: a short ball.
- **Stronger spin:** turn the slower wheel backwards, for example `B750 b-300`. The ball comes out slower but spins more.

The bigger the difference between the two wheels, the more spin. The faster both turn, the faster the ball. `t` sets the height of the shot (see [Tilt](#tilt-t)).

### Save and status: `U`, `R`

**`U`** saves the settings to EEPROM (see [Settings saved in EEPROM](#settings-saved-in-eeprom)). Reply: `Saved to EEPROM.`

**`R`** prints a status report. The motors pause while it prints (about a second), so send it when nothing is moving. This is the report right after power-on with the default settings, before calibrating:

```
---Status---
Enable state: 0
Calibrated: 0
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
Feeding: off
Turret per ball: about 391 ms turning.
Balls fired: 0
Ball switch: released
Ball switch presses: 0
Top motor: 0
Bottom motor: 0
Version: 3.9.4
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

The part above `---EEPROM---` is the live state. While feeding, it also shows the ball program or shot program and the current stop time, and "Balls fired" counts the balls since feeding started. The part below `---EEPROM---` is what's saved in EEPROM, or `No valid saved settings.`

### Old joystick packet

A byte with the value 4 followed by 6 more bytes is the speed packet from the original pan/tilt app. It's read and ignored.

## How feeding works

For each ball, the turret:

1. stays stopped for its stop time, worked out from the time per ball, with the ball in position pressing the switch,
2. turns at its set speed: that ball moves on and is fired, and the gap behind it passes the switch, releasing it for a moment,
3. when the next ball presses the switch, however far that is, makes one more full step and stops. The turret moves in full steps of 2.9 mm and finishes the step the switch closed in, so the ball ends up 2.9 to 5.8 mm past the point where the switch closed, not at its edge, where it could slip back. At the turret's default speed that step takes about 30 ms.

The stop time starts when the turret stops. The turning time it's worked out from is measured up to that moment, extra steps included, so the balls still come out at the time per ball you set.

How the switch is read:

- The main loop reads it on every pass, every few hundredths of a millisecond.
- While the turret turns, the switch reading released for 0.2 ms is the gap between two balls. The turret moves in full steps of about 3 mm, so a narrow gap passes the switch in a fraction of a millisecond, and 0.2 ms catches it. The next press after the gap stops the turret.
- Every turn starts by waiting for that gap, since the ball in position still presses the switch. So one ball is one stop, and the turret can't stop on the ball it's moving on.
- While the turret is stopped the switch doesn't count: the ball rests on it, and vibration making it chatter isn't a ball.
- A press counts once the switch has read pressed for 0.2 ms. Shorter readings are electrical noise: they don't count and don't hold up the gap.
- While the robot isn't feeding, each press prints `Ball switch pressed.` (after 20 ms released, so contact bounce doesn't count twice), to help check the switch.

In a ball program, pan moves to the next side only between balls, after the last ball at a side. So pan never moves while a ball is on its way, and every ball at a side leaves from the same position. A shot program works the same way, and also moves tilt and changes the wheel speeds between shots.

The turret and pan/tilt never move at the same time (see [Step modes](#step-modes)). A `t` command sent while the turret is turning pauses the turret: tilt moves first, then the turret carries on turning until the switch is pressed. The same goes for a `p` move during `x` feeding. A `p` move during a ball program ends the program and stops the turret at once.

## Step modes

The pan and tilt motors use 1/8 step for precision. The turret uses full step, where each step is a strong 1.8° pull, which suits pushing balls.

The step-mode pins (MS1 to MS3) are wired to all three A4988 drivers together, so the drivers can't each have a different mode at once. The firmware shares the pins:

- Normally the pins are set to the pan/tilt mode (1/8).
- For each ball, the turret switches the pins to full step, turns until the ball is fired, then switches them back.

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

These aren't saved and are reset at every power-on: feeding, ball programs and the shot list (off and empty), the launcher wheels (off), the positions and the calibration (the robot waits for `h`, with the stepper drivers off).

## Settings in the code

In `panTiltMount.h`:

| Constant | Default | Meaning |
|---|---|---|
| `PIN_BALL_SWITCH` | 2 | Ball switch pin: C to GND, NO to D2 |
| `SLIDER_WHEEL_DIAMETER_MM` | 185 | Turret diameter in mm |
| `SLIDER_GEAR_RATIO` | 1.0 | Motor turns per turret turn (1.0 means the motor drives the turret directly) |
| `BALL_ADVANCE_MM` | 40 | Gap between balls at the turret's rim, used to calculate the turning time before any is measured |
| `BALL_SEARCH_AHEAD_MM` | 100 | While the turret looks for a ball, how far ahead its target is kept, on top of its stopping distance, so it never slows down before the switch is pressed. The turret has no limit on how far it turns |
| `BALL_PAST_SWITCH_STEPS` | 1 | After the next ball presses the switch, how many more full steps (2.9 mm each) the turret makes before it stops: the ball ends 2.9 to 5.8 mm past where the switch closed, not at its edge |
| `SLIDER_ACCELERATION` | 600 | Turret acceleration, mm/s² at the rim |
| `PAN_ACCELERATION` | 300 | Pan acceleration, °/s² |
| `TILT_ACCELERATION` | 150 | Tilt acceleration, °/s² (about 2030 steps/s² at 1/8 step), as in the original firmware |
| `PAN_GEAR_RATIO` | 144/17 | Pan gear reduction (teeth), as counted on pongbot: `p400` turns pan 10.6° at 1/8 step |
| `TILT_GEAR_RATIO` | 3.048 | Tilt motor turns per tilt turn: 64/21 teeth, as on the original head, so 400 steps turn the gun 29.5° at 1/8 step. On pongbot the gun rests 30° below level (measured), so `t406` makes it level. To set it from your own measurement: steps for the turn × 360 ÷ (degrees turned × 1600) |
| `DEFAULT_PAN_TILT_STEP_MODE` | `EIGHTH_STEP` | Pan/tilt step mode in the default settings |
| `BAUD_RATE` | 9600 | Serial speed |
| `MAX_STRING_LENGTH` | 32 | Longest command value. A longer command is rejected |

In `panTiltMount.cpp`:

| Constant | Default | Meaning |
|---|---|---|
| `DEFAULT_SETTINGS` | See above | Defaults for the settings saved in EEPROM |
| `PAN_SIDE_STEPS` | 400 | Distance of the left and right program positions from home, in pan steps: 10.6° at 1/8 step, so left is −10.6° and right +10.6° from the center line |
| `PAN_AFTER_BALL_DELAY_MS` | 250 | Wait after the last ball at a side or shot before pan and tilt move on |
| `WHEEL_SPIN_UP_MS` | 1000 | Wait for the wheels after a shot changes their speeds, before its first ball |
| `MAX_PROGRAM_STEPS` | 16 | Most shots in a shot program |
| `MAX_SHOT_POSITION` | 3000 | Largest pan position a shot can ask for, in steps from home |
| `TILT_MAX_EIGHTH_STEPS` | 700 | Highest tilt, in steps from home at 1/8 step (scaled for other step modes): 21.7° above level on pongbot |
| `DC_MOTOR_MAX_PWM` | 2048 | Highest wheel speed, half the PCA9685's 4095: stronger makes the robot vibrate too much |
| `BALL_SWITCH_GAP_US` | 200 | While the turret turns: how long the switch must read released to be the gap between two balls, after which the next press stops the turret |
| `BALL_SWITCH_RELEASE_MS` | 20 | While the robot isn't feeding: how long the switch must read released before its next press counts |
| `BALL_SWITCH_PRESS_US` | 200 | How long the switch must read pressed for a press to count; shorter readings are electrical noise |
| `MAX_FEED_PAUSE_MS` | 30000 | Longest `x` pause |
| `MAX_PROGRAM_SECONDS_PER_BALL` | 60 | Longest time per ball in a ball program or shot program |
| `SERIAL_COMMAND_IDLE_MS` | 50 | A command without a line ending ends once nothing more has arrived for this long |
| `PCA9685_PWM_FREQUENCY` | 1000 | DC motor PWM frequency in Hz |
| `DC_MOTOR_REVERSE_BRAKE_MS` | 500 | How long a wheel brakes before it changes direction |
| `DC_MOTOR_KICK_UP_TO` | 650 | A wheel started from standstill at this speed or less gets a kick first (about 500 is the least that starts one by itself) |
| `DC_MOTOR_KICK_PWM` | 800 | The kick that starts a slow wheel |
| `DC_MOTOR_KICK_MS` | 200 | How long the kick lasts before the wheel drops to its speed |

## How the code works

The firmware is in [`arduino/pan_tilt_mount_nano_code_pcb`](arduino/pan_tilt_mount_nano_code_pcb):

| File | Contents |
|---|---|
| `pan_tilt_mount_nano_code_pcb.ino` | Arduino entry point: `setup()` calls `initPanTilt()` and `loop()` calls `mainLoop()` |
| `panTiltMount.h` | Pin map, step modes, mechanical constants and command letters |
| `panTiltMount.cpp` | Everything else |

The main loop never waits. On each pass it reads any serial bytes that have arrived, sends step pulses to the motors that currently own the step-mode pins (the turret, or pan and tilt), re-arms the ball switch if it has been released, updates the feeding, restarts a wheel that has finished braking, and drops a kick-started wheel to its speed.

The functions in `panTiltMount.cpp`, by section:

**Setup and main loop**

- `initPanTilt()`: starts serial, sets up the pins, loads the settings, sets the pins to the pan/tilt step mode, applies speeds, accelerations and directions, leaves the stepper drivers off until calibrated, starts the PCA9685, turns the DC motors off and says the robot needs calibrating.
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

**Ball switch**

- `updateBallSwitch()`: reads the switch on every pass of the main loop. A press counts once it has read pressed for 0.2 ms, if the switch has read released long enough since the last one: 0.2 ms while the turret turns (the gap between two balls), 20 ms otherwise.
- `takeBallSwitchEvent()`: true once for each ball the switch reported.
- `ballSwitchPressed()`: reads the switch.

**Turret**

- `startTurretSearch(now)`: takes the step-mode pins and starts turning. The switch then waits for the gap behind the ball in position before a press counts. Refuses while pan or tilt are moving.
- `keepTurretSearching()`: keeps the turret's target ahead of it while it looks for a ball, so it turns on at its speed until the switch is pressed.
- `stopTurret()`: stops the turret at once and gives the pins back to pan and tilt.

**Ball feeding**

- `startContinuousFeeding(pauseMs)`: the `x` command.
- `startBallProgram(counts, periodMs)`: builds a side program (one step per side with balls) and starts it, or only changes the rate if the same program is running.
- `startShotProgram(periodMs)`: starts the shot list, or only changes the rate if it's running.
- `startProgram()`: starts the loaded program from its first step.
- `aimAtStep(index, now)`: moves pan to a step, and for a shot also tilt and the wheel speeds, setting how long the wheels need to spin up.
- `stopFeeding()`: stops all feeding (`x0`, `p0`, `g0`, `n` or a manual pan move).
- `updateFeeding(now)`: the feeding cycle: wait for the stop time and the wheels, turn until the next ball presses the switch (pausing while a manual pan or tilt move goes first), make `BALL_PAST_SWITCH_STEPS` more steps and stop, and in a program aim at the next step when a step is done.
- `ballFired(now)`: runs after each ball. Updates the average turning time, works out the stop time, counts the balls at the current step and moves on to the next step.
- `nominalBallMoveMs()`: calculated turning time for one ball, using the same speed-up as AccelStepper.
- `programStopMs()`: stop time = time per ball − average turning time, or 0 if the turret can't keep up.
- `resetMoveEstimateIfSpeedChanged()`: goes back to the calculated turning time when the turret speed changes.
- `programBallsPerRound()`: the balls in one round of the program.
- `sidePanSteps(side)`: the pan position of the left, center and right sides.
- `printBallProgram()`, `printShotProgram()`, `printTurretTiming(stopMs)` and `printSideName(side)`: the replies.

**Pan, tilt and drivers**

- `panMoveSteps(steps)` and `tiltMoveSteps(steps)`: relative moves, for the `p` and `t` commands. Tilt stops at home rather than going below it.
- `setPanInverted()`, `setTiltInverted()` and `setSliderInverted()`: the `i`, `I` and `j` commands.
- `toggleSteppersEnabled()`: turns the stepper drivers on or off.
- `calibratedOrRefuse()` and `printNotCalibrated()`: the calibration lock. Everything that moves the robot asks first, and until `h` the answer is no, with the reason.
- `panDegreesToSteps()`, `tiltDegreesToSteps()`, `panStepsToDegrees()`, `tiltStepsToDegrees()`, `sliderMillimetresToSteps()` and `sliderStepsToMillimetres()`: unit conversions.

**Launcher wheels**

- `handleWheelCommand(motor, speed)`: the `B` and `b` commands.
- `setDcMotorSpeed(motor, speed)`: sets a wheel's speed and direction. Brakes the wheel first if it has to change direction.
- `startDcMotor(motor, speed, now)`: starts a wheel from standstill. A speed of 650 or less (`needsKick`) gets 800 for 0.2 s first.
- `updateDcMotor(motor, now)`: starts a braked wheel the new way once the 500 ms are over, and ends a kick after 0.2 s.
- `writeDcMotor(in1, in2, speed)`: drives the two PCA9685 channels of a motor for a speed and direction.
- `dcMotorTarget(motor)`: the speed a wheel is set to, for the status report.
- `stopDcMotors()`: turns all three DC motor outputs off.

**Serial commands**

- `pollSerial(now)`: collects the bytes that have arrived into a command without waiting, and skips the old joystick packet.
- `executeCommand()`: runs the collected command, or rejects it if it was too long.
- `handleCommand(instruction, value)`: chooses what to do for each command letter.
- `handlePanCommand(value)`: the `p` command: ball program, manual move or `p0`.
- `handleSetHome()`: the `h` command: stops feeding, sets home, turns the drivers on and unlocks the robot.
- `handleEnableCommand()`: the `e` command. Turning the drivers off also stops feeding and the wheels and locks the robot until `h`.
- `stopFeedingAndSay()`: stops any feeding and says so, for `h` and `e`.
- `parseBallProgram(value, counts, secondsPerBall)` and `isInteger(value)`: check the `p` value.
- `handleFeederCommand(pauseMs)`: the `x` command.
- `handleNewShotProgram()`, `handleAddShot(value)` and `handleGo(value)`: the `n`, `a` and `g` commands.
- `parseNumberList(text, numbers, count)` and `isDecimal(text)`: check the `a` and `g` values.

**Settings and status**

- `loadSettings()`: runs at power-on. Loads the saved settings, or saves the defaults if nothing valid is saved or the defaults have changed.
- `saveSettings()`: the `U` command.
- `readSavedSettings(out)`: reads the saved settings and checks them.
- `defaultsFingerprint()`: a hash of `DEFAULT_SETTINGS`, saved with the settings so a change of defaults can be detected.
- `settingsAreValid(s)` and `isValidSpeed(speed)`: sanity checks for loaded and received values.
- `debugReport()`, `printFeedingStatus()` and `printSettings(s)`: the `R` report.

## Credits

Based on isaac879's pan/tilt mount firmware.
