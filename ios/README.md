# Pongbot iPhone app

The Android app, for iPhone. Put targets anywhere on the table, each with topspin, backspin or no spin, and the robot works out how to aim at them and learns from test balls. You can also run the simple left, center and right drills, set the spin, aim the robot and tune its settings. It has the same tabs, drills, aiming and demo robot as [Android app 2.8](../android/README.md), built from the same code.

An iPhone reaches the robot over Bluetooth Low Energy, so the robot needs a **JDY-33** Bluetooth module instead of the JDY-31 (see [The robot's Bluetooth module](#the-robots-bluetooth-module)).

| Targets | Marking a test ball | Zones | Connect |
|---|---|---|---|
| <img src="screenshots/targets.png" width="200"> | <img src="screenshots/targets-marking.png" width="200"> | <img src="screenshots/drill-running.png" width="200"> | <img src="screenshots/connect-sheet.png" width="200"> |

These are drawn on a computer at iPhone size (393 × 852 points). On the iPhone the text uses the iPhone's own font, as in these from the iOS Simulator, taken by every build:

| Starting | Demo robot connected | Connection sheet (the Simulator has no Bluetooth) |
|---|---|---|
| <img src="screenshots/simulator-start.png" width="200"> | <img src="screenshots/simulator-demo.png" width="200"> | <img src="screenshots/simulator-connect.png" width="200"> |

More are in [`screenshots`](screenshots).

## Install

You need an iPhone with iOS 15 or newer.

The app is built on GitHub's Mac runners and kept in this folder, unsigned: [`ipa/pongbot-2.8-unsigned.ipa`](ipa). An iPhone only runs apps signed for it, so install it with a sideloading tool that signs it with your Apple ID:

- **Sideloadly** (Windows or Mac): connect the iPhone by USB, drop the IPA on Sideloadly, enter your Apple ID and press Start.
- **AltStore** (Windows or Mac): install AltServer on the computer and AltStore on the iPhone, then in AltStore open My Apps, tap **+** and pick the IPA.

Then, on the iPhone:

1. Trust your Apple ID's developer profile: Settings > General > VPN & Device Management.
2. On iOS 16 and newer, turn on Developer Mode: Settings > Privacy & Security > Developer Mode. The iPhone restarts.

With a free Apple ID the signature lasts 7 days: refresh the app in AltStore or Sideloadly before then. Your drills, programs and test balls are kept on the phone and survive a refresh. With a paid developer account it lasts a year.

## The robot's Bluetooth module

The JDY-31 is a Bluetooth Classic module (serial port profile). iPhones don't let apps use Bluetooth Classic serial devices, so the iPhone app can't reach it.

The **JDY-33** is a dual-mode module: Bluetooth Classic like the JDY-31, and Bluetooth Low Energy as well.

- **Wiring:** it takes the JDY-31's place with the same four wires: VCC, GND, its TXD to the Nano's RX and its RXD to the Nano's TX.
- **Baud rate:** it talks at 9600 baud out of the box, like the JDY-31 and the firmware. The firmware doesn't change.
- **iPhone:** the app uses its BLE side, which usually shows up as **JDY-33-BLE**. There's nothing to pair in Settings.
- **Android:** the [Android app](../android/README.md) uses its Classic side, usually **JDY-33-SPP**, which you pair in Bluetooth settings like the JDY-31 (PIN 1234). The Android app doesn't change either.

One module serves both phones, one at a time: it takes a single connection. Disconnect one phone before connecting the other.

On BLE, the module is a serial port. Service `FFE0` and its characteristic `FFE1` carry the bytes:

- **From the robot:** `FFE1` notifies the app of what the Arduino prints.
- **To the robot:** the module passes on to the Arduino what the app writes to `FFE1`.

If a module puts its serial port under other UUIDs, the app falls back to the first characteristic that can notify and the first that can be written, in the same service.

## Connect to the robot

1. Switch the robot on.
2. Tap **Connect** at the top right. The first time, iOS asks whether Pongbot may use Bluetooth: allow it.
3. The sheet lists the Bluetooth devices nearby, with the robot's module highlighted. Tap it.

| Nearby devices | First time |
|---|---|
| <img src="screenshots/connect-sheet.png" width="200"> | <img src="screenshots/connect-permission.png" width="200"> |

The app remembers the robot. Next time it's at the top of the list, marked "The robot you used last", even before it's found again.

When it connects, the app asks the robot for a status report and shows its settings, its launcher wheels and whether it's feeding. The robot is not calibrated after power-on, so the app then asks you to [calibrate it at home](../android/README.md#calibrate-before-moving-the-robot).

If it doesn't connect:

- **Not found:** check that the robot is on and the phone close to it. Tap **Look again**: the app looks for 30 seconds at a time.
- **Bluetooth off for Pongbot:** if you said no to the Bluetooth question, the sheet has **Open Settings**. Turn Bluetooth on for Pongbot there and come back.
- **Bluetooth off:** turn it on in Control Center.
- **Taken:** if another phone is connected to the robot, disconnect it first.

No robot at hand? Tap **Try the demo robot** in the same sheet. It's a pretend robot that answers exactly like the firmware, with the same timing, so you can try everything.

## Using the app

Everything past connecting works as on Android:

- [calibrating at home](../android/README.md#calibrate-before-moving-the-robot)
- [targets and training balls](../android/README.md#targets)
- [zones](../android/README.md#zones)
- [the Spin, Aim, Robot and Console tabs](../android/README.md#spin)
- [things to know](../android/README.md#things-to-know)

The screen stays on while balls are flying.

## Building it

### On GitHub

The workflow [`.github/workflows/ios.yml`](../.github/workflows/ios.yml) builds the app on a GitHub Mac runner whenever a push changes this folder:

1. It runs the tests.
2. It builds the Kotlin code into a framework and the app with Xcode, without signing.
3. It builds the app for the iOS Simulator and starts it three ways: plain, with the demo robot connected and with the connection sheet open. If it quits, the build fails and no IPA is committed. Its screenshots are the `simulator-*.png` in `screenshots`.
4. It commits `ipa/pongbot-<version>-unsigned.ipa`, `ipa/BUILD.txt` and the screenshots to the same branch.

`BUILD.txt` records the version, the commit and the sources the IPA was built from. A push that changes only docs or screenshots doesn't start the workflow, and one that doesn't change the sources (after a merge, say) skips the build. To build again anyway, run the workflow by hand from the repository's Actions tab.

### On a Mac

You need Xcode 16, JDK 17 and [XcodeGen](https://github.com/yonaskolb/XcodeGen).

1. Run `brew install xcodegen`.
2. In `iosApp`, run `xcodegen` to generate `Pongbot.xcodeproj`.
3. Open the project and choose your team under Signing & Capabilities.
4. Run it on the iPhone. Xcode's build runs Gradle for the Kotlin framework.

### On any computer

The app's Kotlin code also compiles and runs its tests on Linux and Windows, without Xcode:

- `./gradlew :shared:jvmTest` runs the tests and draws every screen. With `-Pscreenshots` the screens are written to `screenshots`.
- `./gradlew :shared:compileKotlinIosArm64` checks that the iPhone code, Bluetooth included, compiles. It can't link the app without a Mac.

## Code

[Kotlin Multiplatform](https://kotlinlang.org/docs/multiplatform.html) with [Compose Multiplatform](https://www.jetbrains.com/compose-multiplatform/) (Material 3). The screens and the logic are the Android app's (`android/app/src/main/java`), copied here. They aren't shared with it: a change to one app has to be made in the other too.

| Folder or file | What it does |
|---|---|
| `shared/src/commonMain` | The Android app's code: `robot/` (protocol, geometry, demo robot), `model/` (aiming, flight model, presets), `ui/` (state, view model, screens) |
| `commonMain/.../robot/RobotLink.kt` | The connection, and the phone's Bluetooth as the app sees it |
| `commonMain/.../model/KeyValueStore.kt`, `Json.kt` | Storage, and the part of Android's `org.json` the presets use |
| `commonMain/.../util/` | Stand-ins for Android's `String.format`, `SystemClock` and `Math` and Java's caches |
| `shared/src/iosMain/.../ios/IosBluetooth.kt` | CoreBluetooth: finding the JDY-33, connecting, notifications in as lines, commands out in 20-byte writes at the module's serial pace |
| `shared/src/iosMain/.../ios/IosPlatform.kt` | User defaults, keeping the screen on, opening Settings |
| `shared/src/iosMain/.../MainViewController.kt` | The app's view controller, for Swift. The launch arguments `-demo` and `-connect` connect the demo robot or open the connection sheet, for the Simulator check |
| `shared/src/jvmTest` | The Android app's tests, tests of the stand-ins against Java, and the screenshots |
| `iosApp/iosApp` | The Swift app that shows the view controller, `Info.plist` and the icon |
| `iosApp/project.yml` | The Xcode project, for XcodeGen |
| `ipa` | The built app, committed by the workflow |

What changed from the Android code:

- Bluetooth Classic (paired devices, RFCOMM) became BLE: the connection sheet looks for devices nearby instead of listing paired ones.
- Android's `SharedPreferences` became `NSUserDefaults`, keeping the same keys and JSON.
- The view model takes the phone's Bluetooth, the storage and the clock from outside, so the tests use a memory store and a test clock instead of Robolectric.
