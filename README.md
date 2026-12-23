<p align="center"><img src="docs/images/icon.svg" width="128" height="128" alt="Binnacle icon: a compass card with N and a red lubber line"></p>

> **Fork guillaume-rbe/binnacle** of [lotech/binnacle](https://github.com/lotech/binnacle): CarPlay connects by itself and keeps retrying, no phone notifications, plain CarPlay button, updates from this fork's releases. See [docs/MA-VOITURE.md](docs/MA-VOITURE.md).

<h1 align="center">Binnacle</h1>

<p align="center">A <strong>read-only</strong> replacement dash for the Carview / ZIQI "A007" 10.25" Tesla Model 3/Y Android cluster (also sold as Hansshow, Tesery, VJOYCAR and Satonic).</p>

## Le tableau de bord de ce fork (1.1.3)

Rendu par le vrai code de l'appli, avec des données inventées ; la carte CarPlay est un dessin.

| CarPlay derrière les panneaux | Au-dessus de la limite |
|---|---|
| ![CarPlay](docs/images/fork-1.1.0/1-carplay.png) | ![Limite](docs/images/fork-1.1.0/2-limite.png) |
| **Carte seule** | **Sans CarPlay** |
| ![Carte seule](docs/images/fork-1.1.0/3-carte-seule.png) | ![Sans CarPlay](docs/images/fork-1.1.0/4-sans-carplay.png) |
| **Garé, en charge** | **Musique, CarPlay masqué** |
| ![Garé](docs/images/fork-1.1.0/5-gare.png) | ![Musique](docs/images/fork-1.1.0/6-autoroute.png) |
| **Autopilot : tenir le volant** | **Marche arrière, radars** |
| ![Autopilot](docs/images/fork-1.1.0/10-autopilot.png) | ![Radars](docs/images/fork-1.1.0/11-radars.png) |
| **De jour, avec CarPlay** | **De jour, au-dessus de la limite** |
| ![Jour](docs/images/fork-1.1.0/7-jour-carplay.png) | ![Jour, sans CarPlay](docs/images/fork-1.1.0/9-jour-sans-carplay.png) |

Les widgets du panneau de droite, choisis tout seuls selon la situation (ou en glissant du doigt) :

![Widgets](docs/images/fork-1.1.0/12-widgets.png)

Détails et réglages : [docs/MA-VOITURE.md](docs/MA-VOITURE.md).

## Avant (Binnacle de lotech, 1.0)

![Binnacle in the light theme](docs/images/20261117-150754.png)
![Carplay](docs/images/20261117-150541.png)
![Dark mode](docs/images/20261117-152237.png)
*Parked, light and dark themes. The red "● REC" badge and eye show because the optional logger is installed and running.*

## Why "Binnacle"?
On a ship, the binnacle is the stand in front of the helm that holds the compass, lit so the helmsman can read it at a glance.

The shipped software promised over-the-air updates that never came and was always janky. I tried to patch it to little success so with the help of Claude, we completely replaced it instead, . Binnacle uses the same car data from the MCU/CANBUS, and still has wireless CarPlay and the forward camera.
During the work and thanks to other users, we have an idea of different units, all with the same hardware but different software versions. As such, not all functionality can be used, although anything the original dash app can do, Binnacle can too. If you do have a unit with root access, like mine, you can finally have a dash that you thought you had bought.


## Features
Items marked *(root)* need root once, from `su` or `adb root`; see [Root](#root).

- **Live car data, read only:** a speed dial with power and regen, gear, speed-limit sign, indicators and lights, tyre pressures (psi or bar), parking sensors, doors, boot and frunk, outside temperature, odometer.
- **Your car in 3D:** Model 3 or Model Y, left- or right-hand drive, in the original dash's colours (extra colours download from this repo via the dash). Open doors, boot and frunk show on the car. In Drive it sits on a moving road with headlight glow, and the lane turns blue on Autopilot. When CarPlay or the camera covers the centre, a glow on the left panel keeps Autopilot in view.
- **One speed on screen:** in Drive a large dial in the centre shows speed, power and regen, with the car under it; parked, or with CarPlay or the camera in the centre, a compact copy moves to the left panel.
- **Laid out for your side:** graphics match your side of the road, with touch targets closer to your free hand.
- **Real battery %:** with the car's own range where it sends one (otherwise an estimate).
- **Trip, car and charge widgets** (this fork, in place of the efficiency page): time, distance, average speed, battery used and the real range at the rate of the last 10 %; what is open and the tyres in Park; the % gained, pace and time to 80 % while charging. Worked out from the speed and the battery %, so they need no power reading.
- **GPS compass.**
- **Parking sensors you can read:** coloured arcs around the car, a STOP sign when you're close, and a sensor card that stays up while the camera is on.
- **Forward camera in the dash,** with a smooth picture.
- **Autopilot attention warning:** a red LED bar that pulses out from the centre, with a soft blue glow round the window.
- **Wireless CarPlay on your terms** *(root)*: starts when you tap CarPlay, shows in the centre; tap again to hide it (it keeps playing), hold for full screen. While CarPlay is in the centre, a media card shows what's playing. Auto-connect (Apps → Display → CarPlay auto-connect, on by default in this fork): half a second after the screen comes on, with no wait for the brake or the car's Bluetooth, and again within seconds until the iPhone connects or after it drops.
- **Light, dark or Auto theme:** Auto follows the car's screen brightness, so it goes dark at night.
- **Steering-wheel control.**
- **Media and phone control from the Tesla screen.** *(root)*
- **Rainbow road on Autopilot.** 'Nuf said.
- **Actual OTA Updates** once installed, updates are pulled directly from this repo.

## What it fixes compared with the stock dash
- **Model Y:** the stock dash only showed a Model 3.
- **Android Settings:** the stock dash hid the Settings app; Binnacle brings it back.
- **Battery %:** on some cars (mine included) the stock battery level is stuck at 77%, and the stock dash shows another field as "km" when it isn't range at all. Binnacle decodes the real % from that field, checked across a full 13% to 100% charge, and switches to the car's own battery level on cars where it works. On some of those cars that same field is the car's real range, and Binnacle shows it.
- **Camera:** the stock camera judders on the 56 Hz panel. Binnacle sets up the camera input itself, paces frames evenly and hides the start-up roll.
- **CarPlay that doesn't hijack your phone:** the stock setup grabbed the phone and the unit's Wi-Fi whenever it could. Binnacle only connects when asked (or when you turn on auto-connect).
- **Media and calls on the Tesla** *(root, manual)*: the stock setup showed only the Bluetooth device name, with no real media or call controls. Album art isn't possible on Android 10. You can now see track names, skip forward and back, and answer calls like a normal phone connection. This needs the Bluetooth overlay on the owner's unit, a manual change that also turns off dm-verity; setup doesn't make it and its source isn't published yet ([UNIT-CHANGES.md](docs/UNIT-CHANGES.md#calls-and-bluetooth-audio-through-carplay-owners-unit)).
- **No stray pop-ups:** no more full-screen picture every time a door or the boot opens. Binnacle shows the doors on its own car instead.
- **Warnings that clear on time:** the attention warning goes when the car clears it.
- **A theme that doesn't flip-flop:** Auto waits for the car's light level to settle before switching.
- **Keeps Bluetooth to the Tesla at full volume:** Detects when the dash background services try to mute the Bluetooth audio volume, stops it.

## Planned
- Use S3XY Commander for data alongside the built in CANBUS connection on the unit.
- Other Android apps in the centre of the screen, such as [Horizon Maps](https://github.com/benbishop028-arch/Horizon-Maps).
- A Tesla-style easter egg.
- Android Auto again (maybe).

## Install
**Will it work on my dash?** See [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md).

No computer needed.
1. Download `Binnacle.apk` and `BinnacleCarPlay.apk` from the latest [release](https://github.com/lotech/binnacle/releases/latest). CarPlay is optional and needs Android Bluetooth turned on once with root (see [Root](#root)); without it, the CarPlay button opens the stock ZLink.
2. Copy them to a USB stick, plug it into the unit, open each one in the unit's file manager and tap it. Android asks once to allow installs from the file manager.
3. Open **Binnacle**. Setup asks about your car, offers to make Binnacle the Home app, asks for location (compass) and the camera, and then sets up the unit: a one-time unlock typed into the unit's EngineerMode (setup gives you Copy buttons), then one tap. Any step can be skipped; **Apps → Advanced → Run setup** shows it again.

Setting up the unit hides the stock camera screen and pop-ups, turns on Android Bluetooth for wireless CarPlay and keeps CarPlay connecting after a restart. **End CarPlay** and **Bluetooth auto-connect** need it too. Most of this needs root (see [Root](#root)). Each change can be undone under **Apps → Unit**, and all of them are listed in [docs/UNIT-CHANGES.md](docs/UNIT-CHANGES.md).

**Update:** **Apps → Advanced → Updates → Check for updates** (0.8 and later), in Park, over Wi-Fi. It updates Binnacle and its CarPlay together, and keeps your settings. Android asks you to confirm, and the first time to allow Binnacle to install apps. If Play Protect warns, tap **Install anyway** or **Install without scanning**. Details: [docs/UPDATES.md](docs/UPDATES.md).

**Check a download:** both APKs are signed with the same key. `apksigner verify --print-certs Binnacle.apk` should show the SHA-256 certificate digest `14ee8d96b1c63874f0767871f5346178d52fd8497cb813ce7ff5f9c507d4fa84`. Android also refuses an update signed with any other key.

**Remove:** **Apps → Advanced → Remove Binnacle**. The stock dash was never removed and comes straight back.

## Screenshots
Turn on **Apps → Advanced → Screenshot on top left corner tap**, then tap the top-left corner of the screen to save what's on the dash, CarPlay and the camera included. Each one is a PNG named by date and time in `/sdcard/Binnacle/screenshots` on the dash. To copy them to a computer on the same Wi-Fi, turn on **Apps → Unit → Network ADB**, then run `adb connect <dash-ip>:5555` and `adb pull /sdcard/Binnacle/screenshots`.

## Root
Some dashes give root (`su`) and some don't ([COMPATIBILITY.md](docs/COMPATIBILITY.md)). Some without `su` still allow `adb root` from a computer, until the next restart. **Apps → Unit** marks what yours can't do as "Needs root". The dash, car data, the camera in the dash and updates work on all of them.

| | With `su` | `adb root` only | Neither |
|---|---|---|---|
| Binnacle's CarPlay (needs Android Bluetooth) | Setup turns it on | Turn it on by hand once ([steps](docs/COMPATIBILITY.md#wireless-carplay-on-a-dash-without-su)) | Use the stock ZLink |
| Calls, music and contacts over Android Bluetooth | Manual overlay | Manual overlay | Stock Bluetooth module |
| Unit kept unlocked after a restart | Setup | By hand once, but ADB is then open to the Wi-Fi | Unlock again after each restart |
| ADB off the Wi-Fi | Automatic | Not possible | Not possible |
| Stock full-screen camera off | Setup | By hand once | Can open over the dash in Drive |
| GPS crash dumps off, Bluetooth volume fix | Setup | By hand once | Skipped |
| CarPlay calls | Setup | Leave off on Dash 3 ([why](docs/COMPATIBILITY.md#known-problems-on-dash-3)) | Skipped |

Until the unit is unlocked again after a restart, End CarPlay, Bluetooth auto-connect, the Wi-Fi scan pause and screenshots don't work. The commands for doing things by hand are in [UNIT-CHANGES.md](docs/UNIT-CHANGES.md): run `adb root` first, then each command without `su 0`. On a dash without the Bluetooth overlay, if CarPlay calls are silent in the car, turn off the CarPlay app's **Settings → Audio → Tell the head unit about calls**.

## The hardware (what the listings don't tell you)
Sold as an "Android 12" 10.25" cluster for the Model 3 and Model Y under several brands. Inside, it's a ZIQI "A007" board.

### Stock, as shipped

![Stock: the Tesla CAN bus feeds the dash's two MCUs, which pass car data over serial to the stock car services and the stock dash; the camera opens in its own full-screen app; the Tesla pairs with the BT1036 module behind the MCU, which plays the dash's sound as music only; the phone pairs with the Goodocom Bluetooth module; ZLink runs wireless CarPlay over the Goodocom module, the single Wi-Fi radio and the MFi chip; Android's own Bluetooth is off](docs/images/how-it-connects-stock.svg)

### With Binnacle (the owner's unit)

Parts marked **ROOT** need root once (see [Root](#root)).

![With Binnacle: car data still only flows from the CAN bus through the MCUs and the stock car services to Binnacle, which reads it; the camera shows inside Binnacle; Android Bluetooth, turned on with root, carries music, calls, track names, controls and contacts to the Tesla through a manual root-only overlay, with the BT1036 and Goodocom modules standing by; Binnacle's CarPlay (built from xcertplay, needs root once) uses Android Bluetooth, the Wi-Fi radio and the MFi chip and shows CarPlay inside Binnacle; with root, ADB is kept off the Wi-Fi](docs/images/how-it-connects.svg)

| | |
|---|---|
| **Android** | **Android 10** (API 29). The About screen says 12, so apps that need Android 11 or 12 won't run. |
| **SoC** | Unisoc UMS512, not MediaTek. |
| **Firmware** | `A007-userdebug` build (Feb 2023), with a fingerprint borrowed from a Vastking tablet. A debug build: SELinux permissive, bootloader unlocked, `su` gives root. Other units' software can differ: one on July 2023 software has no `su` (see [COMPATIBILITY.md](docs/COMPATIBILITY.md)). ZIQI's update server has nothing for it, so the promised OTA updates don't exist. |
| **Storage** | 64 GB eMMC (about 55 GB for apps and data). |
| **Screen** | 1920 × 720 at 320 dpi. The panel runs at **56 Hz**, so 30 fps video judders unless it's paced (Binnacle paces the camera). |
| **Car data** | Two MCUs: one decodes the Tesla CAN bus and sends it over serial to the stock CAN app (`com.xbs.canapp`), which any app can subscribe to. Brake lights and steering angle aren't in that feed, and on some cars nor is the true range. |
| **Wi-Fi** | One radio. Wireless CarPlay turns it into a hotspot, so the unit drops off your home Wi-Fi while CarPlay is connected. |
| **Bluetooth** | Two stock modules: the phone pairs with a Goodocom module (hands-free and CarPlay set-up), and the Tesla pairs with a BT1036 module behind the MCU, which plays the dash's sound as music only. Android's own Bluetooth is off as shipped (no Bluetooth LE, so apps such as S3XY Commander can't connect); setting up the unit turns it on for wireless CarPlay (root). |
| **CarPlay** | Wireless only. ZLink comes preinstalled, and the unit rolls it back to that version at every restart. With `BinnacleCarPlay.apk` installed (built from [xcertplay](https://github.com/shilapi/xcertplay), see `carplay/`), Binnacle uses it instead, draws CarPlay in the dash and hides ZLink from its app list (ZLink stays installed). |
| **Camera** | A TP9950 decoder. Only the TVI 1080p 30 fps input gives a clean picture with the supplied camera. |
| **GPS** | Built in. Its daemon crashes often and, as shipped, writes a large crash dump each time (setting up the unit stops that, with root). |
| **USB-C** | Host only, so no ADB over USB. ADB works over Wi-Fi with no key ([docs/ADB-GUIDE.md](docs/ADB-GUIDE.md)); with root, Binnacle keeps it off the Wi-Fi unless you turn on **Apps → Unit → Network ADB**. |

No stock apps were removed. Changes to the unit outside Binnacle, each with its undo, are in [docs/UNIT-CHANGES.md](docs/UNIT-CHANGES.md).

> **ABSOLUTE RULE — NOTHING TO THE CAR.** Nothing in this project ever sends anything onto the car's CAN bus or otherwise affects the car. The dash *subscribes* to the stock CAN service and only *receives* data. A write to the dash's own MCU is a narrow, owner-approved exception, one pinned message at a time (see `CLAUDE.md`). This is enforced in code (one class, two allowed binder calls: subscribe/unsubscribe) and by build-time guards that refuse to build if any write path is referenced: `app/tools/check_readonly.sh` on the source and `app/tools/check_bytecode.sh` on the compiled classes and APK, with `app/tools/test_guards.sh` checking they still refuse known bypasses (the logger has its own pair in `capture/tools/`). The CarPlay app has its own guard, `carplay/guard/check_carplay.sh`, tested by `carplay/guard/test_carplay_guard.sh`: its only message towards the MCU is the approved call-state broadcast to the CAN app, the same one stock ZLink sends. Never weaken or bypass them.

## Status
In daily use on my 2023 Model 3 since 27 Oct 2026, as the unit's Home app (the stock launcher stays installed as the fallback).
- ✅ Reverse-engineered the stock CAN data and built a **field map** (`docs/FIELD_MAP.md`).
- ✅ The **dash** (`app/`, see `app/README.md`) and an optional read-only **logger** (`capture/`).
- ✅ Android Bluetooth on alongside the stock module, with echo cancellation for the poor microphone (root).
- ✅ Replaced ZLink with xcertplay for CarPlay, drawn in the dash (centre or full screen).
- ✅ Setup that sets up the unit too, with no computer.
- 🟡 Power and regen values broke with Tesla software 2026.38.6.1 (other tools such as S3XY Commander broke too).

## Layout
| Folder | What |
|---|---|
| `app/` | The dash (installs as `com.xbs.launcher`, so the stock door pop-up stays away; code in `app.binnacle`) |
| `carplay/` | Binnacle's CarPlay (`com.shilapi.xcertplay`), a fork of [xcertplay](https://github.com/shilapi/xcertplay) by shilapi with its full history; its own APK, Gradle build and guard. See `carplay/README.md` |
| `capture/` | Binnacle logger, an optional developer tool that records the car data feed (no location) |
| `mockups/` | HTML mockups of the dash layout, **own artwork only** |
| `docs/` | `COMPATIBILITY.md`, `FIELD_MAP.md` (decoded CAN fields), `ADB-GUIDE.md`, `UNIT-CHANGES.md`, `UPDATES.md` |
| `app/tests/` | Plain-Java tests (tyre pressure, battery decoding), run by every build |
| `buildSrc/`, `gradle/`, `*.gradle.kts` | The Gradle build (see Build) |
| `app/assets/cars/` | The dash's car renders, from a CC BY 4.0 model (see Credits) |

## Binnacle logger
The logger records everything the dash's MCU sends for the last 7 days; it's how the field map was worked out. It isn't installed by default and is only worth having if you want to help the project. It never records location, keeps its logs in its own private storage (uninstalling deletes them), and shows a red eye beside the Wi-Fi icon and a badge in the centre while it records. The dash only starts it if you turn on **Apps → Advanced → Drive Logger app autostart**. Details: `capture/README.md`.

Install `BinnacleLogger-<version>.apk` from the release by USB stick or `adb install -r`, or build it with `./gradlew :logger:assembleRelease` or `capture/build.sh`. Then open **Binnacle logger** on the unit and tap **Start recording**; **Export logs to Downloads** copies the logs out.
Undo: **Apps → Advanced → Remove drive logger**, or `adb uninstall app.binnacle.logger`.

## Build
Needs JDK 17 and the Android SDK (platform 37); Gradle downloads itself through the wrapper.
```
./gradlew assembleRelease   # dash and logger, signed with ~/.android/debug.keystore:
                            #   app/build/gradle/outputs/apk/release/app-release.apk
                            #   capture/build/gradle/outputs/apk/release/logger-release.apk
./release.sh                # dash, logger and CarPlay, signed with the release key
                            #   -> build/release/Binnacle-<version>.apk, BinnacleCarPlay-<version>.apk, ...
./deploy.sh                 # menu: status, pull, build, publish the GitHub release, car images
```
CarPlay (`carplay/`) is its own Gradle build (Kotlin, Compose and a small native I2C library; needs the NDK): `cd carplay && ./gradlew :mobile:assembleDebug` for a test build, `./gradlew :shared:testDebugUnitTest` for its tests. `release.sh` signs it with the dash's release key, which the dash needs to draw CarPlay through its signature-protected service.

Every build runs the read-only guards and tests (`buildSrc/src/main/java/app/binnacle/gradle/Guards.java`): the iCloud-copy check, `tools/check_readonly.sh` and `tests/run.sh` before compiling, then `tools/check_bytecode.sh` on the compiled classes and the packed APK, and it refuses any library in the APK. Any failure stops the build and leaves no APK. Only release APKs are built (a debug variant splits the dex, which the guard refuses; app bundles aren't checked). Shared settings such as the signing key are in `buildSrc/src/main/java/app/binnacle/gradle/BinnacleApp.java`. `-Pbinnacle.appId=app.binnacle` builds the dash under another package name (see `app/README.md`). `app/build.sh` and `capture/build.sh` still build the same APKs without Gradle.

## Safety & reversibility
- Binnacle installs as a normal app and is set as the default Home; the stock launcher stays installed as the fallback. Binnacle makes no system-partition changes (the Bluetooth overlay above is a separate, manual one). Remove it from **Apps → Advanced**, or pick the stock dash as the Home app in Android settings (Default apps), or with root: `adb shell su 0 cmd package set-home-activity com.xbs.launcher1/.MainActivity`.
- What it does on the unit itself is pinned by the guards: a fixed list of commands through the unit's own ADB (`LocalShell`: end CarPlay, Bluetooth auto-connect, Wi-Fi scans, screenshots, and the opt-in unit setup and ADB firewall, each with its undo), and the camera decoder's two input nodes in `/sys/ziqi/camera`. All are listed in [docs/UNIT-CHANGES.md](docs/UNIT-CHANGES.md).

## Credits
3D car model by Ameer Studio (https://sketchfab.com/uchiha.321abc), source: https://sketchfab.com/3d-models/tesla-2018-model-3-5ef9b845aaf44203b6d04e2c677e444f, CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/). Modified: recoloured, mirrored for RHD, posed, rendered.

Model Y renders (dark grey right-hand drive bundled, the rest downloaded from the release): based on "2021 Tesla Model Y" (https://sketchfab.com/3d-models/2021-tesla-model-y-59e2ead369984b1a85c800ff6cf6789d) by tonielpro520 (https://sketchfab.com/tonielpro520), CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/). Modified: recoloured, doors separated and hinged, mirrored for right-hand drive, posed, rendered.

CarPlay: built from [xcertplay](https://github.com/shilapi/xcertplay) by shilapi and its contributors (GPL-3.0), with fixes from open upstream pull requests by BBleae and code-new-bie; changes for this unit are listed in `carplay/README.md`.

The in-app credit is under **Apps → Advanced → About**.

## Security
Please report security problems privately, not in a public issue: see [SECURITY.md](SECURITY.md).

## Licence
Code: GNU General Public License version 3 (see `LICENSE`), for the dash, the logger and CarPlay alike. Releases up to and including 0.8 were MIT; from 0.9 the whole repository is GPL-3.0, to match xcertplay (© shilapi and contributors; upstream credits are kept in `carplay/README.md` and in each commit). Car renders in `app/assets/cars/` and the release packs: CC BY 4.0, from 3D models by Ameer Studio (Model 3) and tonielpro520 (Model Y), modified (see Credits). Not affiliated with Tesla, ZIQI or any head-unit vendor; "Tesla", "Model 3" and "Model Y" are used only to say which car this is for.
