# Pongbot Android app

A remote control for pongbot over Bluetooth. Put targets anywhere on the table, each with topspin, backspin or no spin, and the robot works out how to aim at them and learns from test balls. You can also run the simple left, center and right drills, set the spin, aim the robot and tune its settings. Every command the firmware understands is available, and the app follows what the robot reports back.

| Targets | Marking a test ball | Zones | Spin |
|---|---|---|---|
| <img src="app/screenshots/targets.png" width="200"> | <img src="app/screenshots/targets-marking.png" width="200"> | <img src="app/screenshots/drill-running.png" width="200"> | <img src="app/screenshots/spin.png" width="200"> |

More screenshots are in [`app/screenshots`](app/screenshots).

## Install

You need a phone with Android 8.0 or newer.

- **From an APK:** download [`apk/pongbot-2.8-debug.apk`](apk/pongbot-2.8-debug.apk) ([direct link](https://github.com/gabrielggg/pongbot/raw/claude/switchfix-17966783499200/android/apk/pongbot-2.8-debug.apk)) on the phone and open it. Android asks you to allow installing apps from that source (your browser or file manager) the first time. It's a debug build: if Android won't install it over an older copy built on another computer, uninstall the old one first.
- **From the source:** run `./gradlew assembleDebug` in this folder. The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. You need JDK 17 or newer and the Android SDK; opening this folder in Android Studio sets both up.

## Connect to the robot

1. Switch the robot on.
2. In Android's Bluetooth settings, pair **JDY-31**. Its PIN is usually 1234 or 0000. If the robot has the dual-mode JDY-33 that the [iPhone app](../ios/README.md) needs, pair **JDY-33-SPP**, its Bluetooth Classic side (PIN 1234).
3. In the app, tap **Connect** at the top right and pick it. The first time, the app asks for permission to use Bluetooth.

The app finds the robot among your paired devices and highlights it. When it connects, it asks the robot for a status report and shows its settings, its launcher wheels and whether it's feeding.

No robot at hand? Tap **Try the demo robot** in the same sheet. It's a pretend robot that answers exactly like the firmware, with the same timing, so you can try everything.

## Calibrate before moving the robot

| Not calibrated yet |
|---|
| <img src="app/screenshots/calibrate.png" width="200"> |

Nothing moves until the robot is calibrated at home:

1. Put the robot at home by hand: the gun resting on its stop, 30° below level (tilt's home, `t0`), and pointing straight down the table's center line (pan's home, `p0`). After power-on its motors are off, so pan and tilt turn freely.
2. Press **Calibrate** (`h`) in the banner at the top. It shows on every tab until you do, and the Drill tab's Start bar has the button too.

Pan and tilt then count from there, the motors come on and hold the robot, and everything works. Until then the app's controls that move the robot are greyed out or say "Calibrate first". That covers pan, tilt, the wheels, feeding, programs and test balls. Stopping always works, and so do the settings.

- Firmware 3.7.0 enforces it too: until `h` it refuses anything that moves the robot, whatever sends it, the Console included. With older firmware only the app holds back.
- Turning the motors off (Robot tab) stops feeding and the wheels and forgets home, since the robot can then be turned by hand. Calibrate again once it's back at home: Calibrate turns the motors back on itself.
- To calibrate again later, for example if the robot was knocked, use **Calibrate again** in the Aim tab. It asks first, and stops anything that's running.

## The tabs

Each control sends one of the firmware's serial commands, shown here in brackets. See the main [README](../README.md#serial-commands) for the commands themselves.

### Drill

At the top, pick **Targets** (any spot, any spin) or **Zones** (left, center and right). Targets need firmware 3.6.0 or newer.

#### Targets

A program of up to 16 targets anywhere on the player's half, except the 30 cm past the net. Each target has its own ball and number of balls. The robot fires them in order, round after round, until you press Stop.

- **Where the balls go:** tap the table to add a target, tap a target to pick it, and drag it to move it. With **Grid** on, targets snap to nine spots: short, mid and long, by left, center and right. Turn it off to put a target anywhere. The color is the spin: orange topspin, blue backspin, grey none.
- **No targets by the net:** the first 30 cm past the net is shaded, with a red line at its edge. No target goes there: a tap in it adds nothing, a target dragged into it stops at the line, and a program saved with a target there brings it back on the line. The robot's slowest ball can't come down that short anyway (22 to 26 cm past the net at the very shortest), and it wouldn't be a realistic ball.
- **The picked target:** its ball, **Topspin**, **Backspin** or **No spin**, at a level (**Beginner**, **Intermediate**, **Advanced**; see [Training balls](#training-balls)); the balls in a row (1 to 9); and its place in the order. It shows the wheels, pan and tilt the robot will use for that spot, and warns about spots it can't reach. New targets take the picked target's ball, or the last one chosen; the first is intermediate topspin.
- **Order:** the targets in firing order. Each change of spin between two targets costs about a second while the wheels speed up.
- **Rhythm:** seconds per ball, as for zones.
- **Aim:** what the app has learned from test balls (see below).
- **Programs:** built-in programs (Long corners, Short then long, Falkenberg, Mixed spin, Beginner rally, Advanced pressure), all made of training balls, and your own. Tap to load, **Save** to keep the current one, long-press one of yours to delete it.
- **Start** sends the program one command at a time and waits for each answer: `n`, then `a<pan>,<tilt>,<top>,<bottom>,<balls>` for each target, then `g<seconds>`. **Stop** sends `g0`. While it runs, the target being fired at glows. Moving the rhythm slider sends a new `g` without starting over. Changing the targets shows **Apply**, which sends the program again.

#### Training balls

Training sessions are built from training balls, not wheel settings. For each target pick **Topspin**, **Backspin** or **No spin**, and a level. The app works out everything else for the target's spot: the top wheel, the bottom wheel, the tilt and the pan. There is no fixed short or long setting: every length gets its own wheels, so a ball a little shorter or longer than another is a little slower or faster. Move the target and the wheels follow.

- **One wheel for spin, both for no spin.** About 500 is the least that starts a wheel turning by itself, so a training ball never asks a wheel for less: each wheel is off or at 500 or more. With both wheels at 500 a ball already flies at about 6.3 m/s with no spin, so a slow ball can't mix them: a topspin ball turns the top wheel only, and a backspin ball the bottom wheel only. A **no-spin** ball turns both at the same speed, so it's never slower than that 6.3 m/s.
- **The level** sets the arc. Lower arcs need faster balls, so at any length advanced balls are the fastest and beginner balls the slowest and highest. Spin comes from that one wheel, so the slower it turns, the less the ball spins: mid-table, a beginner topspin's wheel turns about a quarter slower than an advanced one's, and a beginner backspin's about 15 % slower.

  | Ball | Wheel | Launched |
  |---|---|---|
  | Beginner topspin | top wheel only | 14° up |
  | Intermediate topspin | top wheel only | 8° up |
  | Advanced topspin | top wheel only | 4° up |
  | Beginner backspin | bottom wheel only | 14° up |
  | Intermediate backspin | bottom wheel only | 9° up |
  | Advanced backspin | bottom wheel only | 6° up |
  | Beginner no spin | both wheels alike | 14° up |
  | Intermediate no spin | both wheels alike | 8° up |
  | Advanced no spin | both wheels alike | 5° up |

- **The wheels for a length** come from the ball speed the spot needs at that arc (the flight model), turned into wheel speeds with what the tested shots taught about wheels and speed. Some examples on the center line, before any test balls:

  | Ball | 1.75 m (38 cm past the net) | 2.2 m (mid-table) | 2.6 m (the far end) |
  |---|---|---|---|
  | Beginner topspin | `B525 b0 t596` | `B660 b0 t597` | `B785 b0 t595` |
  | Intermediate topspin | `B600 b0 t512` | `B775 b0 t515` | `B945 b0 t515` |
  | Advanced topspin | `B675 b0 t460` | `B910 b0 t460` | `B1150 b0 t461` |
  | Beginner backspin | `B0 b500 t555` | `B0 b575 t599` | `B0 b660 t592` |
  | Intermediate backspin | `B0 b520 t525` | `B0 b630 t529` | `B0 b720 t530` |
  | Advanced backspin | `B0 b550 t488` | `B0 b675 t488` | `B0 b775 t488` |
  | Beginner no spin | `B500 b500 t405` | `B500 b500 t504` | `B500 b500 t592` |
  | Intermediate no spin | `B500 b500 t405` | `B500 b500 t504` | `B575 b575 t514` |
  | Advanced no spin | `B500 b500 t405` | `B535 b535 t474` | `B635 b635 t474` |

  Intermediate backspin 1.96 m out comes to `B0 b570`, launched 9° up. The tested short backspin that bounced there, `B0 b600 t500`, flew a little flatter, 6.9° up.

  A no-spin ball can't fly slower than both wheels at 500. So short of about 2.07 m out for advanced balls, 2.26 m for intermediate and 2.63 m for beginner ones, every level is that same slowest ball, launched lower to come down on the spot. Further out each level keeps its arc.

- **Close to the net** a ball can only go so slow: its wheel at 500, about 4.4 m/s. A spot too short for the arc gets that slowest ball, launched just high enough to come down there (higher than their arc for intermediate and advanced balls, which would hit the net). Topspin reaches down to about 1.61 m from the robot's end line, 24 cm past the net, and backspin to about 1.65 m, 28 cm past it, so every topspin and backspin ball reaches the edge of the band by the net, 1.67 m out, where targets stop. No spin, never slower than 6.3 m/s, reaches down to about 1.77 m, 40 cm past the net: for a no-spin target the table shades the 10 cm in between amber, and a target there gets a warning saying how far out its ball can come down. If test balls show the wheels are weaker than thought, the slowest ball stays at 4 m/s, with its wheel above 500.
- **The fastest** training ball is 11 m/s (about 1250 on one wheel, or 875 on both for no spin), well under the 2048 limit. Every one stays below `t700`, the highest tilt: the highest any of them needs is about `t600`, for beginner balls and for the slowest balls just past the band by the net.
- **Starting the wheels:** from standstill the robot starts a wheel asked for 650 or less at 800 for 0.2 s, then drops it to its speed (firmware 3.6.4). That fits in the second it already waits for the wheels before a shot's first ball, so a ball at 500 doesn't wait any longer.
- **Test balls with any wheels teach all of them.** Each marked test ball tells the app how fast its wheels really sent the ball, and the wheel speeds are fitted to all of them together with the three tested shots. So one test ball changes the wheels of every training ball, at every length.
- **Every target is a training ball.** There's no manual shot for a target any more. Targets saved by an older version with a shot picked by hand come back as intermediate training balls with the same spin. To try wheel values of your own, use the Spin tab; your saved shots also set the wheels for a Zones drill.

#### How the robot aims at a target

Pan turns the robot towards the spot. Tilt sets how far the ball flies, and that depends on the spin:

- The starting point is your tested shots, measured frame by frame from your videos, in metres from the robot's end line:
  - Topspin (`B750 b0 t500 p400`, the gun about 7° up and 10.6° right) bounced 2.03 m out, 66 cm past the net, 33 cm right of center. It took about 10 frames (a third of a second) from the gun to the bounce, which is what the flight model gives at `t500`; level, it would have taken about a tenth of a second less.
  - Backspin (`B500 b600 t450 p400`), the long ball, bounced 2.2 m out (seven balls, 2.0 to 2.3 m), 83 cm past the net and 54 cm before the far end, 37 cm right of center.
  - Short backspin (`B0 b600 t500 p400`) bounced 1.96 m out (three balls, 1.93 to 1.97 m), 59 cm past the net, 32 cm right of center.
  - All three were fired at `p400`, so they sit on the line 10.6° right of the center line from the gun, and aiming at them gives back `p400` and their own tilt. The videos measured how far out they bounced; sideways, they saw the player's half too edge-on to tell, so the app takes each bounce on that line.
  - The backspin videos were filmed from low behind the robot, which sees the player's half almost edge-on, so those two spots are good to about 10 to 15 cm. The player's half of your table also looks about 1.5° higher than the robot's half (its far end about 4 cm up), and the measurement allows for that. A few test balls take care of the rest.
- The rest comes from a flight model of a table tennis ball with gravity, air drag and spin, launched from the gun where it really is: 34 cm above the table, 25 cm over it from the end line, on the center line, level at `t406` (30° up from its rest, with the tilt's 64/21 gears). From each tested shot the app works out the ball speed (about 6.5 m/s for the topspin, 7.2 for the backspin, 5.3 for the short backspin) and how far it flies at every other tilt. The flight times this gives match the videos: about a third of a second for the topspin and the backspin, 0.37 s for the short backspin. Any other wheel setting gets its ball speed from the wheel speeds: fitted to the three tested shots, the faster wheel gives about 0.0088 m/s per unit and the slower one about 0.0038, and a wheel turning backwards takes speed away. So `B1000 b0` comes out at about 8.8 m/s, `B600 b600` at about 7.5 and `B750 b-300` at about 5.4. With that speed and the spin from the wheels' difference, the flight model works out the bounce at every tilt, for any wheel setting. It's an estimate until test balls with those wheels correct it, and the picked target says so.
- Before any test balls, topspin goes mid-table at about `t532` and to the far end at about `t624`; backspin mid-table at about `t444` and to the far end at about `t509`; short backspin half a metre past the net (1.9 m) at about `t476`. A degree of tilt is 13.5 steps. `B750 b0` is a slow ball: for long topspin, faster wheels beat tilting this far up, so there is a **Long topspin** shot, `B1000 b0 t480`. It's not tested: from its wheels the app expects about 8.8 m/s, reaching the far end at about `t495` and mid-table at about `t436`. Fire a few test balls with it at a long target and mark them: it gets its own flight.
- A ball can only come down so steeply. Tilted lower, it hits the net: the tested topspin reaches down to about 1.74 m from the robot's end line (37 cm past the net), the backspin to about 1.83 m and the short backspin to about 1.73 m. When you pick a target, the table shades what its spin can't reach, and a target in that band gets a warning. For short balls use **Short backspin**, or save a slower shot of your own in the Spin tab (lower wheel speeds): it gets its own flight from the same model, and its own test balls.
- Pan turns from home, `p0`, which points exactly down the table's center line: the gun sits on the center line, aligned with it. `p400` is +10.6° (to the player's right) and `p-400` is −10.6° (to the left): the pan gears are 144:17 (the motor's gear counted at 17 teeth), and balls fired at `p400` and `p-400` came down about 11° either side of the center line. Before any test balls, pan aims along the straight line from the gun to the spot, so a target on the center line gets `p0`. The first videos showed the `p400` balls 13 to 15° to the right, but they saw the player's half almost edge-on, which put those bounces about 10 cm too far sideways; the tested shots are now taken on the 10.6° line. Test balls correct pan further: how far it turns as well as where it starts.
- These are estimates until you fire **test balls**. Pick a target, tap **Fire a test ball here**, and when the ball is out, tap where it landed (or **In the net** or **Went long**). The robot fires exactly one ball and stops.
- Each mark corrects the flight model for that pair of wheel speeds, and left and right for all of them. The nearer a test ball landed to a target, the more it counts there, so test the long and the short end of each spin you use. A few balls per spin are usually enough. The picked target shows its test balls as small rings.
- **Aim** shows how many test balls the app has learned from and the left/right correction. **Undo last** removes a mark you got wrong, and **Start over** forgets them all.
- **The robot**, in the same card, describes the gun. Angles count from straight down (0°) to level (90°):
  - **Gun level at:** the tilt that makes the gun level, `t406` on pongbot. − and + move it by whole tens and stop at `t406` on the way past, so you can always set it back.
  - **Gun at rest:** the gun's angle at power-on, which is home: 60° on pongbot, 30° below level (measured). It comes from the tilt gear ratio in the app and firmware: 64/21 gears, so 400 steps turn the gun 29.5°. Set it here if you measure something else.
  - **Gun height:** above the table, 34 cm.
  - **Gun across the table:** from the center line as the player sees it: 0 on pongbot, whose gun sits on the center line. The gun isn't centered on the robot's body, so the body sits a little to one side. If you move the robot, set where the gun is: pan aims from there. Saves from before 1.5 that still have the old default, 38 cm right, move to the center line.
  - **Pan's home points at:** the middle of the far end (pongbot's `p0`), or straight ahead. With the gun on the center line both are the same.
  - **Gun behind the end line:** where the ball leaves the gun: −25 cm on pongbot, meaning 25 cm over the table.
  - **Use pongbot's values:** if any of these differ from pongbot's, the card lists them under the settings, each with pongbot's value, and this button puts them all back in one tap. An early version of the app started the gun at 10 cm behind the end line and couldn't go below 0, so a phone that kept that setting shows it here.
  - Test balls are kept in steps, so changing these keeps them. Only the flight model's starting guess changes.

#### Zones

- **Where the balls go:** tap a zone on the table to add a ball there, or use − and + under it (0 to 9 per side). The round preview underneath shows the firing order.
- **Rhythm:** seconds per ball, from 0.4 to 6, with presets. The bar underneath shows how each ball's time splits between the turret turning and waiting. That's the same calculation the firmware does, and it warns you when you ask for more than the turret can do.
- **Spin:** pick a shot to set up when the drill starts. The app sets the wheels and height, then waits 1.5 s for the wheels to speed up before the first ball.
- **Drills:** built-in drills and your own. Tap to load one, tap **Save** to keep the current one, and long-press one of yours to delete it.
- **Start** sends the ball program, for example `p353-2`, and **Stop** sends `p0`. The program repeats until you press Stop.

While a drill runs, the zone being fired at glows, its balls tick off, and each ball flies across the table. The bar at the bottom shows the ball count, the side and the turret's stop time. Moving the rhythm slider changes the rate straight away without starting over. Changing the balls shows an **Apply** button, which restarts the drill with the new balls.

### Spin

- **Spin view:** both wheels turn at their real speed and direction, and the ball shows its spin. Below it you get the spin (topspin, backspin or none) and the ball speed.
- **Launcher wheels:** the top wheel (`B`) and the bottom wheel (`b`), from −2048 to 2048: at most half power, as stronger makes the robot vibrate too much (firmware 3.6.4 clamps there too). The percentage is of full power, so 2048 shows as 50 %. Left of the middle turns a wheel backwards, for stronger spin; that needs firmware 3.5.0 or newer. Use − and + for exact values in steps of 25. About 500 is the least that starts a wheel by itself, so from standstill the firmware starts a wheel asked for 650 or less at 800 for 0.2 s first, as the note under the wheel says. **Swap spin** swaps the two wheels, and **Stop wheels** turns both off.
- **Height:** the tilt (`t`), in steps from home, and the gun's angle against level. **Level** makes the gun level (`t406`). Tilt stays between home and `t700` (22° above level), as the firmware does from 3.6.3. The manual Short backspin aimed at the far end would need about `t715`, so it gets an out-of-reach warning there.
- **Shots:** **Topspin** (`B750 b0 t500`, a mid-table ball), **Backspin** (`B500 b600 t450`, a long ball) and **Short backspin** (`B0 b600 t500`) are the tested settings. **Long topspin** (`B1000 b0 t480`) is worked out from them and not tested yet. **No spin** runs both wheels at 600. Tap a shot to apply it, and tap **Save** to keep the current wheels and height as your own shot.

### Aim

- **Pan** (`p<steps>`) and **tilt** (`t<steps>`), in steps you choose (10 to 400). Pan shows its angle from home, the center line: `p400` is +10.6° and `p-400` −10.6°, the drill's sides. Tilt shows the gun's angle against level: `t406` is level, 30° up from its rest. **To home** goes back to home. Moving pan during a drill ends the drill.
- **Calibrate** (`h`): the robot is at home, the gun resting on its stop (`t0`, 30° below level) and pointing straight down the table's center line (`p0`) (see [Calibrate before moving the robot](#calibrate-before-moving-the-robot)). Once calibrated it's **Calibrate again**, which asks first.
- **Feed here** (`x<ms>`, `x0`): balls at the current position with a fixed pause after each one.

### Robot

- **Status** (`R`): firmware version, ball switch, feeding, wheels. With firmware 3.9.0 or newer it also shows the ball switch's presses since power-on. The robot's motors pause for about a second while it answers.
- **Stepper motors** on or off (`e`). Off forgets home: calibrate again before moving the robot.
- **Turret speed** (`X`), with the turning time per ball and the fastest rate it allows.
- **Pan and tilt speed** (`s`, `S`), **step mode** (`m`) and **directions** (`i`, `I`, `j`).
- **Save on the robot** (`U`) keeps the settings after the robot is switched off.

### Console

Everything the app sends and the robot answers. Quick buttons send common commands, and you can type any command.

## Things to know

- The app reads the robot's own steps per degree from its status report, so its positions stay right even if the firmware is built with another gear ratio.
- The firmware doesn't answer the tilt command, so the app counts tilt steps itself from home. The robot's status report and `h` set it right again. After a target program ends, the app asks for a status report, because the robot may already have turned to the next target.
- Targets are aimed from home. Tilt's home is the gun resting on its stop, where it is when you switch the robot on; tilt never goes below it. Pan's home points exactly down the table's center line. Test balls learned with one home are wrong for another.
- If left and right look swapped after a few test balls, the app says so. Turn on **Reverse pan** in the Robot tab and undo those test balls.
- The turret turns until a ball presses the switch, however far that is (firmware 3.8.0). With the turret empty it keeps turning until you press Stop. Older firmware stopped by itself after about a fifth of a turn without a ball, and the app showed **Out of balls**.
- The balls sit in a row in the turret: the ball in position keeps the ball switch pressed while the turret is stopped, and between two balls the switch is released only for a moment. Firmware 3.9.2 and newer catch that moment, even a fraction of a millisecond, and stop the turret at the next ball; from 3.9.4 it goes on one more step (2.9 mm) so the ball isn't left at the switch's edge. Wire the switch's C to GND and NO to D2. To check it, press it a few times while the robot isn't feeding and tap **Refresh** in the Robot tab: the presses go up by one each, and the Console shows `Ball switch pressed.` for each one.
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
| `model/AimModel.kt` | Pan and tilt for any spot: the tested shots, the flight model and what test balls taught it |
| `model/Flight.kt` | The flight model: gravity, drag and spin, a ball's speed from a tested shot, and how far it flies at each tilt |
| `ui/State.kt` | App state and `RobotReducer`, which applies each robot event |
| `ui/PongbotViewModel.kt` | Connection, sending commands in order, sending programs one answered command at a time, test balls, presets |
| `ui/PongbotApp.kt` | App frame, tabs, connection sheet, out-of-balls dialog |
| `ui/screens/` | Drill (with `TargetsScreen.kt` for targets), Spin, Aim, Robot and Console tabs |
| `ui/components/` | The zones table, the targets table, the spin view and shared pieces |

Tests:

- `./gradlew testDebugUnitTest` runs the unit tests. They check the reply parser against the firmware's real output, the turret timing against the firmware's numbers, the demo robot and the reducer. The aim model is tested against a pretend robot whose balls fly differently from the starting guess: after six test balls it hits new targets within 5 cm. The view model is tested against the demo robot: programs go out one answered command at a time, and a test ball stops after one ball.
- `./gradlew recordRoborazziDebug` renders every screen to `app/screenshots` with Robolectric, without an emulator.
