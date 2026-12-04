# Pongbot Android app

A remote control for pongbot over Bluetooth. Put targets anywhere on the table, each with topspin, backspin or no spin, and the robot works out how to aim at them and learns from test balls. You can also run the simple left, center and right drills, set the spin, aim the robot and tune its settings. Every command the firmware understands is available, and the app follows what the robot reports back.

| Targets | Marking a test ball | Zones | Spin |
|---|---|---|---|
| <img src="app/screenshots/targets.png" width="200"> | <img src="app/screenshots/targets-marking.png" width="200"> | <img src="app/screenshots/drill-running.png" width="200"> | <img src="app/screenshots/spin.png" width="200"> |

More screenshots are in [`app/screenshots`](app/screenshots).

## Install

You need a phone with Android 8.0 or newer.

- **From an APK:** download [`apk/pongbot-1.1-debug.apk`](apk/pongbot-1.1-debug.apk) ([direct link](https://github.com/gabrielggg/pongbot/raw/claude/hopeful-planck-gihxvc/android/apk/pongbot-1.1-debug.apk)) on the phone and open it. Android asks you to allow installing apps from that source (your browser or file manager) the first time. It's a debug build: if Android won't install it over an older copy built on another computer, uninstall the old one first.
- **From the source:** run `./gradlew assembleDebug` in this folder. The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. You need JDK 17 or newer and the Android SDK; opening this folder in Android Studio sets both up.

## Connect to the robot

1. Switch the robot on.
2. In Android's Bluetooth settings, pair **JDY-31**. Its PIN is usually 1234 or 0000.
3. In the app, tap **Connect** at the top right and pick it. The first time, the app asks for permission to use Bluetooth.

The app finds the robot among your paired devices and highlights it. When it connects, it asks the robot for a status report and shows its settings, its launcher wheels and whether it's feeding.

No robot at hand? Tap **Try the demo robot** in the same sheet. It's a pretend robot that answers exactly like the firmware, with the same timing, so you can try everything.

## The tabs

Each control sends one of the firmware's serial commands, shown here in brackets. See the main [README](../README.md#serial-commands) for the commands themselves.

### Drill

At the top, pick **Targets** (any spot, any spin) or **Zones** (left, center and right). Targets need firmware 3.6.0 or newer.

#### Targets

A program of up to 16 targets anywhere on the player's half. Each target has its own spin and number of balls. The robot fires them in order, round after round, until the turret is empty.

- **Where the balls go:** tap the table to add a target, tap a target to pick it, and drag it to move it. With **Grid** on, targets snap to nine spots: short, mid and long, by left, center and right. Turn it off to put a target anywhere. The color is the spin: orange topspin, blue backspin, grey none.
- **The picked target:** its spin, from your shots (Topspin, Backspin, No spin and the ones you saved in the Spin tab), the balls in a row (1 to 9), and its place in the order. It shows the pan and tilt the robot will use, and warns about spots it may not reach.
- **Order:** the targets in firing order. Each change of spin between two targets costs about a second while the wheels speed up.
- **Rhythm:** seconds per ball, as for zones.
- **Aim:** what the app has learned from test balls (see below).
- **Programs:** built-in programs (Long corners, Short then long, Falkenberg, Mixed spin) and your own. Tap to load, **Save** to keep the current one, long-press one of yours to delete it.
- **Start** sends the program one command at a time and waits for each answer: `n`, then `a<pan>,<tilt>,<top>,<bottom>,<balls>` for each target, then `g<seconds>`. **Stop** sends `g0`. While it runs, the target being fired at glows. Moving the rhythm slider sends a new `g` without starting over. Changing the targets shows **Apply**, which sends the program again.

#### How the robot aims at a target

Pan turns the robot towards the spot. Tilt sets how far the ball flies, and that depends on the spin:

- The starting point is your tested shots. Topspin (`B750 b0 t500`) and Backspin (`B500 b600 t450`) both land about 15 cm before the end line. A shot without a tested tilt starts in between.
- For shorter balls the app lowers the tilt. How much comes from a flight model of a table tennis ball with drag and spin. At `t500` the gun is about level and the tested shots still land long, so the balls are fast (about 10 to 19 m/s, depending on how high the gun is). A degree of tilt then moves the landing about 14 cm with topspin, 16 with no spin and 20 with strong backspin; a degree is about 13.5 tilt steps. Before any test balls, a mid-table topspin ball goes at about `t462` and a short one at about `t426`, against `t500` for a long one.
- A fast ball can't come down steeply. Lowering the tilt sends it into the net before it lands much shorter than mid-table, so tilt alone reaches roughly 1.8 to 2.5 m from the robot's end line, depending on the gun's height. For short balls, save a slower shot in the Spin tab (lower wheel speeds) and use it for the short targets: it learns its own heights from its own test balls. The app warns about targets shorter than 2 m until a test ball has landed there.
- These are estimates until you fire **test balls**. Pick a target, tap **Fire a test ball here**, and when the ball is out, tap where it landed (or **In the net** or **Went long**). The robot fires exactly one ball and stops.
- Each mark corrects the height for that pair of wheel speeds, and left and right for all of them. The nearer a test ball landed to a target, the more it counts there, so test the long and the short end of each spin you use. A few balls per spin are usually enough. The picked target shows its test balls as small rings.
- **Aim** shows how many test balls the app has learned from and the left/right correction. **Undo last** removes a mark you got wrong, and **Start over** forgets them all.
- **The robot**, in the same card, says how the gun moves. Angles count from straight down (0°) to level (90°):
  - **Gun level at:** the tilt that makes the gun level, `t500` on pongbot.
  - **Gun at rest:** the gun's angle at power-on, which is home. Until you set it, it comes from the gear ratio (64/21 gives 53°: 500 steps turn the gun about 37°). If you measure it, for example with a phone's level app, set it here: from 37.5° the same 500 steps would be 52.5°, about 9.5 steps per degree instead of 13.5.
  - **Behind its end line:** where the ball leaves the robot, 10 cm unless you change it.
  - Test balls are kept in steps, so changing these keeps them. Only the starting guess for heights without test balls changes.

#### Zones

- **Where the balls go:** tap a zone on the table to add a ball there, or use − and + under it (0 to 9 per side). The round preview underneath shows the firing order.
- **Rhythm:** seconds per ball, from 0.4 to 6, with presets. The bar underneath shows how each ball's time splits between the turret turning and waiting. That's the same calculation the firmware does, and it warns you when you ask for more than the turret can do.
- **Spin:** pick a shot to set up when the drill starts. The app sets the wheels and height, then waits 1.5 s for the wheels to speed up before the first ball.
- **Drills:** built-in drills and your own. Tap to load one, tap **Save** to keep the current one, and long-press one of yours to delete it.
- **Start** sends the ball program, for example `p353-2`, and **Stop** sends `p0`. The program repeats until the turret runs out of balls.

While a drill runs, the zone being fired at glows, its balls tick off, and each ball flies across the table. The bar at the bottom shows the ball count, the side and the turret's stop time. Moving the rhythm slider changes the rate straight away without starting over. Changing the balls shows an **Apply** button, which restarts the drill with the new balls. If the turret runs out of balls, the app tells you.

### Spin

- **Spin view:** both wheels turn at their real speed and direction, and the ball shows its spin. Below it you get the spin (topspin, backspin or none) and the ball speed.
- **Launcher wheels:** the top wheel (`B`) and the bottom wheel (`b`), from −4095 to 4095. Left of the middle turns a wheel backwards, for stronger spin; that needs firmware 3.5.0 or newer. Use − and + for exact values in steps of 25. **Swap spin** swaps the two wheels, and **Stop wheels** turns both off.
- **Height:** the tilt (`t`), in steps from home, and the gun's angle against level. **Level** makes the gun level (`t500`).
- **Shots:** **Topspin** (`B750 b0 t500`) and **Backspin** (`B500 b600 t450`) are the tested settings. **No spin** runs both wheels at 600. Tap a shot to apply it, and tap **Save** to keep the current wheels and height as your own shot.

### Aim

- **Pan** (`p<steps>`) and **tilt** (`t<steps>`), in steps you choose (10 to 400). Pan shows its angle from home, tilt the gun's angle against level. **To home** goes back to home. Moving pan during a drill ends the drill.
- **Make this position home** (`h`).
- **Feed here** (`x<ms>`, `x0`): balls at the current position with a fixed pause after each one.

### Robot

- **Status** (`R`): firmware version, ball switch, feeding, wheels. The robot's motors pause for about a second while it answers.
- **Stepper motors** on or off (`e`).
- **Turret speed** (`X`), with the turning time per ball and the fastest rate it allows.
- **Pan and tilt speed** (`s`, `S`), **step mode** (`m`) and **directions** (`i`, `I`, `j`).
- **Save on the robot** (`U`) keeps the settings after the robot is switched off.

### Console

Everything the app sends and the robot answers. Quick buttons send common commands, and you can type any command.

## Things to know

- The app reads the robot's own steps per degree from its status report, so its positions stay right even if the firmware is built with another gear ratio.
- The firmware doesn't answer the tilt command, so the app counts tilt steps itself from home. The robot's status report and `h` set it right again. After a target program ends, the app asks for a status report, because the robot may already have turned to the next target.
- Targets are aimed from home. Make home the same every time: the robot pointing at the middle of the table, at the tilt you tested the shots from. That's normally where it rests when you switch it on. Test balls learned with one home are wrong for another.
- If left and right look swapped after a few test balls, the app says so. Turn on **Reverse pan** in the Robot tab and undo those test balls.
- The screen stays on while balls are flying.
- Your drills, target programs, shots and test balls are kept on the phone.

## Code

Kotlin with Jetpack Compose (Material 3), in a single activity.

| File | What it does |
|---|---|
| `robot/Protocol.kt` | Builds the commands and turns the robot's replies, including the status report, into events |
| `robot/Geometry.kt` | The robot's mechanics and the turret timing (the same calculation as the firmware's `nominalBallMoveMs()`) |
| `robot/RobotLink.kt` | Bluetooth Classic serial (SPP) connection to the JDY-31 |
| `robot/DemoRobot.kt` | The demo robot |
| `model/Presets.kt` | Built-in drills and shots, spin calculation, saving presets, programs and test balls |
| `model/Targets.kt` | The table, targets, target programs and the built-in ones |
| `model/AimModel.kt` | Pan and tilt for any spot: the tested shots, the flight model's slopes and what test balls taught it |
| `ui/State.kt` | App state and `RobotReducer`, which applies each robot event |
| `ui/PongbotViewModel.kt` | Connection, sending commands in order, sending programs one answered command at a time, test balls, presets |
| `ui/PongbotApp.kt` | App frame, tabs, connection sheet, out-of-balls dialog |
| `ui/screens/` | Drill (with `TargetsScreen.kt` for targets), Spin, Aim, Robot and Console tabs |
| `ui/components/` | The zones table, the targets table, the spin view and shared pieces |

Tests:

- `./gradlew testDebugUnitTest` runs the unit tests. They check the reply parser against the firmware's real output, the turret timing against the firmware's numbers, the demo robot and the reducer. The aim model is tested against a pretend robot whose balls fly differently from the starting guess: after six test balls it hits new targets within 5 cm. The view model is tested against the demo robot: programs go out one answered command at a time, and a test ball stops after one ball.
- `./gradlew recordRoborazziDebug` renders every screen to `app/screenshots` with Robolectric, without an emulator.
