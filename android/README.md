# Pongbot Android app

A remote control for pongbot over Bluetooth. Build ball programs on a picture of the table, set topspin or backspin, aim the robot and tune its settings. Every command the firmware understands is available, and the app follows what the robot reports back.

| Drill | Spin | Connect |
|---|---|---|
| <img src="app/screenshots/drill-running.png" width="260"> | <img src="app/screenshots/spin.png" width="260"> | <img src="app/screenshots/connect-sheet.png" width="260"> |

More screenshots are in [`app/screenshots`](app/screenshots).

## Install

You need a phone with Android 8.0 or newer.

- **From an APK:** copy `pongbot-1.0-debug.apk` to the phone and open it. Android asks you to allow installing apps from that source (your file manager or browser) the first time.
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

- **Where the balls go:** tap a zone on the table to add a ball there, or use − and + under it (0 to 9 per side). The round preview underneath shows the firing order.
- **Rhythm:** seconds per ball, from 0.4 to 6, with presets. The bar underneath shows how each ball's time splits between the turret turning and waiting. That's the same calculation the firmware does, and it warns you when you ask for more than the turret can do.
- **Spin:** pick a shot to set up when the drill starts. The app sets the wheels and height, then waits 1.5 s for the wheels to speed up before the first ball.
- **Drills:** built-in drills and your own. Tap to load one, tap **Save** to keep the current one, and long-press one of yours to delete it.
- **Start** sends the ball program, for example `p353-2`, and **Stop** sends `p0`. The program repeats until the turret runs out of balls.

While a drill runs, the zone being fired at glows, its balls tick off, and each ball flies across the table. The bar at the bottom shows the ball count, the side and the turret's stop time. Moving the rhythm slider changes the rate straight away without starting over. Changing the balls shows an **Apply** button, which restarts the drill with the new balls. If the turret runs out of balls, the app tells you.

### Spin

- **Spin view:** both wheels turn at their real speed and direction, and the ball shows its spin. Below it you get the spin (topspin, backspin or none) and the ball speed.
- **Launcher wheels:** the top wheel (`B`) and the bottom wheel (`b`), from −4095 to 4095. Left of the middle turns a wheel backwards, for stronger spin; that needs firmware 3.5.0 or newer. Use − and + for exact values in steps of 25. **Swap spin** swaps the two wheels, and **Stop wheels** turns both off.
- **Height:** the tilt (`t`), in steps from home. **Level** goes back to home.
- **Shots:** **Topspin** (`B750 b0 t500`) and **Backspin** (`B500 b600 t450`) are the tested settings. **No spin** runs both wheels at 600. Tap a shot to apply it, and tap **Save** to keep the current wheels and height as your own shot.

### Aim

- **Pan** (`p<steps>`) and **tilt** (`t<steps>`), in steps you choose (10 to 400), with the angle from home. **To home** goes back to home. Moving pan during a drill ends the drill.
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

- The firmware doesn't answer the tilt command, so the app counts tilt steps itself from home. The robot's status report and `h` set it right again.
- The screen stays on while balls are flying.
- Your drills and shots are kept on the phone.

## Code

Kotlin with Jetpack Compose (Material 3), in a single activity.

| File | What it does |
|---|---|
| `robot/Protocol.kt` | Builds the commands and turns the robot's replies, including the status report, into events |
| `robot/Geometry.kt` | The robot's mechanics and the turret timing (the same calculation as the firmware's `nominalBallMoveMs()`) |
| `robot/RobotLink.kt` | Bluetooth Classic serial (SPP) connection to the JDY-31 |
| `robot/DemoRobot.kt` | The demo robot |
| `model/Presets.kt` | Built-in drills and shots, spin calculation, saving presets |
| `ui/State.kt` | App state and `RobotReducer`, which applies each robot event |
| `ui/PongbotViewModel.kt` | Connection, sending commands in order, limiting how often slider changes are sent, presets |
| `ui/PongbotApp.kt` | App frame, tabs, connection sheet, out-of-balls dialog |
| `ui/screens/` | Drill, Spin, Aim, Robot and Console tabs |
| `ui/components/` | The table, the spin view and shared pieces |

Tests:

- `./gradlew testDebugUnitTest` runs the unit tests. They check the reply parser against the firmware's real output, the turret timing against the firmware's numbers, the demo robot and the reducer.
- `./gradlew recordRoborazziDebug` renders every screen to `app/screenshots` with Robolectric, without an emulator.
