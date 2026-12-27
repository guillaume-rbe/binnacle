<div align="center">
  <img src="https://raw.githubusercontent.com/shilapi/xcertplay/refs/heads/master/asset/xcertplay_small.png" width="180" height="180" alt="xcertplay icon" />
<h1><strong><font size="6">xcertplay</font></strong></h1>
  <a href="README.md">English</a> | <a href="README.zh-CN.md">中文</a>
  <p>An Android head-unit CarPlay receiver. It supports connecting to the MFi chip through a CH341 I2C bridge or directly through the board's I2C controller, and supports both wired and wireless CarPlay connections.</p>
</div>

> [!NOTE]
> **This is a fork of [shilapi/xcertplay](https://github.com/shilapi/xcertplay)**, maintained for
> aftermarket Tesla Model 3/Y cluster screens (Unisoc UMS512, Android 10 reporting itself as 12, MFi coprocessor on
> `/dev/i2c-1`) used with the [Binnacle](https://github.com/lotech/binnacle) dash app. All credit
> for xcertplay goes to its author and contributors; it stays under GPL-3.0. It lives in the
> Binnacle repository as `carplay/` (with its full history), is released with Binnacle as
> `BinnacleCarPlay.apk` and signed with the dash's key. It was upstream 1.4.2 plus the changes
> below; the old fork branch (lotech/xcertplay `binnacle`) is no longer updated.
>
> **Binnacle's CarPlay guard** (`guard/check_carplay.sh`, run before every build and on the
> signed release APK): nothing in this app may reach the car's CAN bus, and its only message to
> the head unit's CAN app is ZLink's call-state broadcast (`PHONE_CALL_ON` / `PHONE_CALL_OFF`,
> addressed to `com.xbs.canapp` only, from `HeadUnitCallState`). `guard/test_carplay_guard.sh`
> checks that it refuses known bypasses.
>
> **Taken from open upstream pull requests** (authors credited in the commits):
> - MFi I2C settle delay after register select (shilapi/xcertplay#53, by BBleae)
> - Keep concurrent audio streams of the same type apart (shilapi/xcertplay#44, by code-new-bie)
> - Retry the hotspot start while the radio is busy (shilapi/xcertplay#46, by code-new-bie)
>
> **Fork changes:**
> - Wi-Fi Direct group on the connected network's 5 GHz channel (not on radar/DFS channels), so a
>   single-radio chip doesn't hop channels (fixes audio/video stutter while on home Wi-Fi)
> - Remove a leftover Wi-Fi Direct group when start-up reports "busy" (no Wi-Fi off/on needed)
> - Asks for "Allow all the time" location on Android 10, so the Wi-Fi Direct group still starts
>   while CarPlay runs behind the dash, after restarts and updates too
> - Keep the CarPlay session, and its audio, when an unrelated AirPlay client (e.g. a media server
>   probing port 7000) disconnects
> - Steering-wheel keys sent to CarPlay as knob and media controls
> - Car-maker tile labelled "Batmobile" that returns to the head unit's home screen while CarPlay
>   keeps running
> - Settings → Audio → *Tell the head unit about calls* (on by default): off, the CAN app is never
>   told a call started (only the OFF that clears a stale call mode), for Tesla A007 dashes whose
>   call mode mutes the car for the whole call (some dashes without the Bluetooth overlay)
> - Tells the head unit's CAN app about CarPlay phone calls (the broadcast the stock ZLink app
>   sends, addressed to the CAN app only), so the car shows a phone call without the stock car
>   service locking other apps; sends "call off" on start in case a previous run quit mid-call,
>   and otherwise only after a "call on" it actually sent (a call routed to the car over this
>   unit's Bluetooth never tells the CAN app either way)
> - Call microphone for a dash-mounted mic: road-rumble high-pass, automatic gain, and a
>   half-duplex echo suppressor driven by what is actually being played (applied after the gain
>   stages so they can't lift the echo); its levels go to the session log. Its strength (Off /
>   Light / Normal) and far-end threshold are in Settings → Audio → Microphone (issue #175)
> - Calls to the car's own hands-free: when the car is connected to the head unit's Android
>   Bluetooth as a hands-free device, CarPlay call audio goes to the car over Bluetooth (car mic
>   and echo cancelling; the dash-mic clean-up is skipped). With the "CarPlay" calling account
>   enabled, calls are also mirrored into Android Telecom, so the car shows the caller and its
>   answer, hang-up and keypad buttons reach the iPhone as CarPlay telephony keys. A call is
>   mirrored only if a car is connected as hands-free when it starts. Some head units' Telecom
>   turns the screen off 5 s after a call goes active from dialling, ringing or held (Unisoc
>   `InCallScreenOffControllerEx`), but not from answered or pulling. So calls answered on the car
>   never go through dialling; dialled calls go dialling -> pulling -> active (the car's hands-free
>   sees pulling as dialling); a call answered on the iPhone is answered in Telecom too
>   (`acceptRingingCall`, with ANSWER_PHONE_CALLS), so it goes ringing -> answered -> active. For
>   what is left (a call taken off hold, a waiting call answered on the iPhone, no permission)
>   `CallScreenWake` turns the screen straight back on
> - Siri's voice goes to the car too: while the car plays the head unit's music over Bluetooth,
>   Siri and other non-call microphone streams keep Android's normal audio mode (communication
>   mode would move the voice to the head unit's own speaker)
> - Restores the music volume on the Bluetooth link to the car to full when it starts at zero (the
>   stock CAN app zeroes it when the car sleeps and only restores the built-in speaker on wake; the
>   car sets the loudness, so full keeps the head unit level with the car's other sources)
> - The video decoder keeps running on a hidden surface while another app is in front, so
>   CarPlay's picture is there straight away on return (during a call the phone never sent the
>   fresh frame a restarted decoder needs, leaving the screen blank)
> - Opt-in diagnostic recording of the first minute of call mic audio (with "Audio diagnostic
>   capture", last 3 calls kept)
> - Session log keeps the previous five runs (xcertplay.1.log to .5.log), so an app restart
>   doesn't erase the drive before it
> - No "not responding" kill when Android starts the media service for a media key while CarPlay
>   isn't running (e.g. the car's Bluetooth sending play/pause as it wakes)
> - Wireless bring-up waits up to 15 s for Android Bluetooth to come back on after the car's sleep,
>   and calls an iPhone that didn't answer a second time, with the hotspot still up, instead of
>   tearing the hotspot down and starting over (`WirelessBringUp`, guillaume-rbe)
> - Now playing covers go to the dash square and at up to 448 px (256 before); one that isn't square
>   (a video thumbnail) is cropped to its middle instead of squashed (`CoverPlan`, guillaume-rbe)
> - One-finger edge swipe opens settings by default (a three-finger swipe is hard behind a
>   steering wheel)
> - Native I2C library built with CMake, so the project builds from a path with spaces
> - The CarPlay session runs on its own, apart from the CarPlay screen (`CarPlaySession`), and an
>   app signed with the same key can show CarPlay in a view of its own through a bound service
>   (`CarPlayEmbedService`, AIDL `ICarPlayEmbed`): it hands over a surface and its size, and
>   forwards touch and wheel keys; state comes back as Messages, and the sizes it switches between are
>   declared to the phone as view areas (no reconnect on a switch; declaring new ones
>   reconnects a running session once, straight away). Meant for a head-unit launcher
>   that shows CarPlay in part of its screen. xcertplay's own screen works as before
> - Malformed control messages can't crash the app: the binary-plist reader refuses cycles, deep
>   nesting, exponential expansion and sizes past the end of the data, the control channel caps
>   header and body sizes, and a failing request costs one error reply instead of the process
> - Network hardening: wireless CarPlay takes connections (control and each stream) and timing
>   packets only from devices on its own hotspot, judged by the device's own address; it checks
>   and routes a request by the same path, and reads at most a short, time-limited reply when
>   probing a discovered service
> - When this end drops a session (a screen stream or the iAP tunnel ended), the saved session log
>   says why, and the control connection's closing line names that cause instead of "Socket closed"
> - A session whose iPhone has gone quiet for 20 s (its Wi-Fi off, out of range) is closed and
>   reconnects, instead of staying "connected" with nothing coming in
> - Music that starts before the car's Bluetooth audio has connected is held for as long as the
>   dash stays paired with a car (it used to play on the dash's own speaker after 20 s, which can't
>   be heard in the car), and released the moment the car link is back. Meanwhile it asks the
>   dash's Bluetooth to connect phone audio and music to the paired car every 10 s, up to 12 times
>   (`CarBluetoothRetry`: after a sleep Android tries the car only once)
> - A session started before CarPlay has a screen (the dash's auto-connect) keeps reading the
>   iPhone's video, decoding it offscreen until a screen is attached, instead of holding the first
>   picture and stalling the stream, which the iPhone gave up on: the session reset the moment
>   CarPlay was first shown
> - The saved session log says why the event connection closed (the iPhone closed it, or a read
>   failed), and marks a jump of the dash's clock, so a clock change can't fake or hide a gap
> - With Debug logs off, the saved session log keeps no personal data: iAP2 messages keep only
>   their header line (no callers, contacts, now playing, Bluetooth devices or location) and
>   hardware addresses keep only their last byte
> - Smaller hardening: no Android backups of the app (its keys and pairings stay on the unit), call
>   keypad digits are no longer written to the session log, a Remote MFI token is only sent over
>   https (or to a server on the unit itself), and the car-app service only binds known car hosts
> - The CarPlay Wi-Fi Direct passphrase is random (20 characters, made once per install and kept in
>   the app's private storage) instead of 8 hex digits derived from the MFi certificate; the iPhone
>   gets it over iAP2 each session as before, and the network name is unchanged
> - New installs name the CarPlay Wi-Fi Direct network `DIRECT-Binnacle-xxxx` (the same 4 hex
>   digits from the MFi certificate) instead of `DIRECT-xcertplayxxxx`, and the car shows as
>   "Batmobile" instead of "xcertplay" in the iPhone's CarPlay settings (iAP2 and AirPlay names; the
>   wired-only pairing label stays xcertplay); an install set up by an
>   earlier build (a saved passphrase, or updated in place) keeps the old names, so its iPhone still
>   knows the network. The choice is saved once; to undo, revert this change and clear the CarPlay
>   app's data (the iPhone then just joins the name it is told next session)
> - An earlier install moves to the Binnacle names when the dash's Android Bluetooth is named
>   "Batmobile" (Binnacle's Unit setup: *Name the dash Batmobile*), and back to the old names when it
>   is "A007" again; read at each session start, once the Binnacle dash has linked up with it. The
>   iPhone then needs to forget the car and reconnect
> - At most 8 saved AirPlay pairings (oldest dropped), since pair-setup uses a fixed PIN
> - Calls mirrored to the car fall back to the plain Bluetooth link when Telecom refuses them or
>   the car ends a call the phone kept, and a car-dialled call hung up before the iPhone reported
>   it is ended on the phone
> - Embedding: when the head unit's window comes back (e.g. from another app) and no picture arrives
>   within 2 s, the view area switches away and back so the phone redraws; a static CarPlay screen
>   otherwise stayed black, since the phone ignores keyframe requests. If there is still no picture
>   8 s later, the phone has stopped drawing for that session and it is rebuilt
> - Embedding: `start()` called before any surface (the head unit's auto-connect in the background)
>   starts the session at the first size the client declared, instead of waiting for a window
> - Embedding: a finger is lifted on the phone when the head unit lets go of the surface or a gesture
>   ends after it, and attaching a surface no longer makes the head unit wait for xcertplay's main thread
> - Embedding: `openSettings()` (the head unit's three-finger swipe) opens the settings menu, not
>   just the full-screen view
> - Call clean-ups: an answer or hang-up from the car is held back when the key (which has no call
>   ID) would hit the other call instead, calls the phone has ended are cleared from the car if
>   their end update never came, the audio mode never sticks in ringtone mode, and the echo
>   reference uses the monotonic clock
> - Wireless CarPlay's port 7000 only answers on the CarPlay hotspot: a connection from any other
>   network (home Wi-Fi, a media server probing the port) is closed at once, and nothing but
>   pairing and `/info` is served until the phone has completed pair-verify
> - Wireless CarPlay doesn't start when the hotspot's interface can't be found (it would otherwise
>   answer on every network), the hotspot passphrase is never written to the logs, and the
>   decrypted control-traffic trace goes to the session log only with "Debug logs" on
> - Wireless CarPlay doesn't announce its `_airplay._tcp` service up front: Android's NSD can't
>   keep it to the hotspot, so it also reached a home Wi-Fi the unit stayed on, with a new
>   deviceid (the Wi-Fi Direct BSSID) every session, and AirPlay clients there (Music Assistant)
>   kept adding a new speaker. The iPhone gets the address and port over iAP2; the service is
>   published only if the iPhone hasn't connected 10 s after it first gets the Wi-Fi details, and
>   withdrawn as soon as it opens a connection. The fallback is skipped unless the hotspot is the
>   only network the unit is on: on a dash also on home Wi-Fi, fallbacks in failed bring-ups still
>   added a new speaker each time (Dec 2026). The session log says which happened, how long the
>   iPhone took, and why a fallback was held back. While published, the networks are checked every
>   second and the service is withdrawn for good if the unit joins another one
> - Video colours converted in the app's own shader (GL_EXT_YUV_target) using the range and
>   matrix the phone's stream declares, for GPUs that treat every decoded picture as BT.601 TV
>   range (light-mode whites and pastels clipped); falls back to direct rendering without the
>   extension, or with the `video_colour_conversion` preference set to false
> - Labelled "CarPlay" (was "xcertplay"), so Android's update screen and the app list name it
>   the way the dash does
> - Route guidance (Settings → Vehicle → Navigation, on by default since car tests on 27-30 Nov 2026):
>   declares an iAP2 RouteGuidanceDisplayComponent on the Wi-Fi tunnel's (or a wired link's)
>   identification and starts route guidance with its ID. The session log gets a short
>   `route state=` line per state change; the full decode of each RouteGuidanceUpdate (0x5201) and
>   ManeuverUpdate (0x5202), which names the destination and roads, only with "Debug logs" on.
>   If the iPhone rejects the component, the identification is offered again without it
> - Route to the dash (embedding API 3): with route guidance on, the route's distance left (and
>   time left, ETA and destination when the iPhone sends them) goes to the embedding app as
>   message 5 whenever it changes, and "none" when the route or the session ends. A route that
>   stops for any reason but arrival stays for 3 s first, so a reroute (Apple Maps sends "no route"
>   for about half a second) doesn't blink. Apple Maps sends route guidance; Waze sent none in a
>   car test (27 Nov 2026)
> - Which look (dark or light) CarPlay is asked for at each connection goes to the session log
> - Embedding API 4: `setDarkMode(dark)` lets the embedding app set CarPlay's look; it then wins
>   over Android's night mode (locked on, on the Tesla A007 dash) until the app restarts
> - Embedding API 5: the route message also carries the next turn (the distance to it as the
>   iPhone shows it, its maneuver type, description and the road after it), read from the
>   route guidance maneuver updates, for the embedding app's next-turn card
> - Embedding API 6: message 6 tells the embedding app that CarPlay's picture is drawn on the
>   surface it attached last (once per attach), so it can keep a cover over a newly shown view
>   until then instead of showing the empty surface as black (car, 9 Dec: half a second of black
>   when CarPlay was shown after a hidden auto-connect)
> - The route message's "no route" carries `arrived` when Apple Maps ended the route at its
>   destination (route state 2; it is sent at once, without the 3 s reroute hold), so the
>   embedding app can say "Arrived" for a moment instead of the card just going (1.4.29)
> - Dropping a closed controller sets a new connection stage first, as every other teardown does,
>   so an embedding app never sees the old "active" stage after the session has gone
> - A play key sent through the iAP2 media remote (Android's media session, e.g. the car's
>   Bluetooth play) reaches the iPhone only while CarPlay is up and the screen is on (pause, next
>   and previous as before): on 11 Dec 2026 a play key sent over the Bluetooth-only
>   link, after CarPlay had ended and as the car went to sleep, started music on the iPhone's
>   own speaker in the owner's pocket

## Features

- CarPlay host applications for Android and Android Automotive OS.
- Support for MFI chips connected through a CH341 bridge or native
  `/dev/i2c-N` devices, local certificate/private-key files, and Remote MFI
  authentication (see the API below).
- Wired and wireless CarPlay connections.
- CarPlay Ultra triggering (the protocol stack is untested/incomplete, but it
  can trigger the CarPlay Ultra prompt on an iPhone).
- Voice, navigation, and music multi-channel audio output mapped to the
  corresponding Android channels.
- Dynamic Activity resizing with automatic re-handshaking to the new
  resolution.
- Separate web pages for the main and instrument displays (the browser decodes
  H.264/H.265 directly; the main display supports touch and audio).
- Vehicle head-unit location reporting.
- Android 9 (API 28) support.

## Usage

1. Pair your iPhone with the head unit via Bluetooth.
2. Before a CarPlay video stream starts, tap the Settings button in the lower-right corner. You can also swipe down with three fingers to open Settings.
3. Make sure all the settings are configured as desired.
   To enable another entry gesture, turn on `More gestures to Settings page`. Start with one finger in the upper quarter of the left eighth of the screen, slide down along that strip, and lift in the lower quarter.
4. Scroll to the bottom and select `Save & Reconnect`.
5. Connect your MFi chip using the method you selected.
6. Wait for the connection to complete, then enjoy.

## Web displays

1. In Settings, under `Web displays`, enable `Main display` and/or
   `Instrument display`, set the resolution, then tap `Save & Reconnect`.
2. Put the browser device on the same LAN as the Android device and open the
   address shown in Settings (`https://<IP>:8080/main` or `/cluster`; it can be
   copied). An open page stays connected while CarPlay reconnects and resumes
   by itself.
3. The certificate is self-signed: each browser warns once, choose to continue.
4. Main display page: touch with up to two fingers; while it is open the
   phone's audio plays in the page. Tap the screen once to turn on sound
   (a browser requirement). The microphone stays on Android.
5. The instrument display page is view-only and needs the iPhone to provide the
   second display stream.

Use a recent Chrome, Edge, or Safari. If the browser cannot play H.265, turn
off `HEVC (H.265)` in Settings.

## Calls through the car's own Bluetooth (fork)

With this, the head unit acts as the car's phone: CarPlay music and calls go to the car over
the head unit's Android Bluetooth, and calls use the car's microphone, call screen, keypad and
hang-up button. Tested on a Tesla Model 3 with an Android 10 head unit.

1. **The head unit's Android Bluetooth must offer the phone-side roles** (A2DP source and the
   hands-free audio gateway). Head-unit ROMs often switch these off. On the tested unit they were
   switched on with a runtime resource overlay for `com.android.bluetooth` that sets
   `profile_supported_a2dp` and `profile_supported_hs_hfp` (on that unit, the
   `system_profile_supported_*` versions) to `true`, installed in `/product/overlay`.
2. **Pair the car with the head unit** as you would a phone. Some cars only connect one Bluetooth
   device at a time, so the head unit then carries both music and calls.
3. **Turn on the "CarPlay" calling account** (Settings > Calls > Calling accounts, or
   `adb shell telecom set-phone-account-enabled com.shilapi.xcertplay/com.shilapi.xcertplay.telecom.CarPlayConnectionService carplay 0`),
   and allow the phone-call permission when asked. Without the account, call audio still goes to
   the car, but with no caller details and the car's buttons do nothing. Without the permission,
   only incoming calls get them.
4. If the stock dialer's in-call screen pops up over CarPlay during calls, disable its in-call
   service, e.g. `adb shell pm disable com.android.dialer/com.android.incallui.InCallServiceImpl`.

During CarPlay the iPhone ignores iAP2 call control (EndCall, SendDTMF), so the car's buttons are
sent as CarPlay telephony keys. On a single-chip head unit, Bluetooth music can make the Wi-Fi
Direct link stall while the unit is also on home Wi-Fi; away from home it was stable.

## Current progress

It works 👍. It has been tested on car head units and phones. If you encounter
an incompatible car head unit, please open an issue and attach your log from
`/sdcard/Android/data/com.shilapi.xcertplay/files/logs/xcertplay.log`. Leave Debug logs off
when recording a log to share: with it on, the log also holds calls, contacts and device details.

Adapter board: [CH341-to-MFI](https://github.com/shilapi/ch341-to-mfi-chip)

## Local MFI files

Choose `Local files` under `MFI certificate & signing target`, then use the two
`Choose` buttons to select the certificate and private key with Android's system
document picker. The supported formats are a DER PKCS#7 certificate (`.p7b`)
and its matching, unencrypted DER PKCS#8 private key (`.pk8`). The app validates
that the files match before starting the phone connection and reloads them on
MFI reconnect.

Store the private key in a protected location. Neither file is copied into app
preferences; only Android's persistent read permission and document URI are
saved.

## Project structure

| Path | Purpose |
| --- | --- |
| `common/` | Shared CarPlay host activity, settings UI, persistence, and app resources used by both targets. |
| `mobile/` | Standard Android target using the shared CarPlay host UI. |
| `automotive/` | Android Automotive OS target with the shared host UI and advanced audio channel mapping. |
| `shared/` | Car App Library code plus the CH341, I2C, MFi, iPhone, iAP2, NCM, VPN, AirPlay, and media implementations. |

## Remote MFI

The Remote MFi client treats a remote service as an MFi chip for remote calls,
or uses BAA authentication. Remote authentication avoids the process of
connecting to a local MFi chip for authentication.

### Endpoints

| Method | Path | Purpose | Request body | Success response | Failure response |
| --- | --- | --- | --- | --- | --- |
| `GET` | `/mfi/certificate` | Get the MFi chip version, certificate type, and certificate contents; cached by the client after the first call | None | Certificate JSON | `{"detail":"..."}` |
| `POST` | `/mfi/sign` | Sign the challenge | `{"challenge":"...","requestId":"..."}` | `{"signature":"..."}` | `{"detail":"..."}` |
| `POST` | `/mfi/reset` | Request a reset of the remote MFi chip | `{}` | `{"detail":""}` | `{"detail":"..."}` |

(Optional) Standard Bearer Authentication can be used for verification.

**Currently, only BAA Authentication has been tested.**

## Requirements

- JDK 17 or newer to launch Gradle. The daemon resolves Java 25 through the
  Gradle toolchain.
- Android SDK Platform 37.
- Android 9 (API 28) or newer.
  On Android 9, Wi-Fi P2P 5 GHz mode is unavailable and LocalOnlyHotspot is used instead.
- Android NDK `28.2.13676358`.
- A physical USB Host/OTG Android device and MFi hardware are required for
  hardware validation.

## Build

Fork: there is no CI on this fork, so run `./gradlew :mobile:assembleDebug` on a pull request
before merging it (each module is compiled on its own there, which a single combined compile
check misses, such as an `internal` member used from another module).

On Windows PowerShell:

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat :shared:testDebugUnitTest :common:lintDebug :mobile:lintDebug :automotive:lintDebug :mobile:assembleDebug :automotive:assembleDebug
```

On macOS or Linux:

```bash
./gradlew :shared:testDebugUnitTest :common:lintDebug :mobile:lintDebug :automotive:lintDebug :mobile:assembleDebug :automotive:assembleDebug
```

Unsigned release APKs:

```powershell
.\gradlew.bat :mobile:assembleRelease :automotive:assembleRelease
```

## Acknowledgements

Thanks to [LIVI](https://github.com/f-io/LIVI) for providing important
reference for this project.
Thanks to the [showcase](https://github.com/amineross/showcase) project for
providing important reference for the BAA authentication in this project.

## License

Licensed under the [GNU General Public License v3.0](LICENSE).
