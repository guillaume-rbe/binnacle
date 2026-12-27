#!/bin/bash
# Plain-JVM unit checks for pure logic in the app (no device needed).
set -euo pipefail
cd "$(dirname "$0")/.."
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
JAR="$SDK/platforms/$(ls "$SDK/platforms" | sort -V | tail -1)/android.jar"
OUT=build/tests
# the class path separator: ";" for the Windows JDK (Git Bash), ":" elsewhere
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) CPS=";" ;; *) CPS=":" ;; esac
rm -rf "$OUT" && mkdir -p "$OUT"
javac -Xlint:-options -source 8 -target 8 -encoding UTF-8 -cp "$JAR" -d "$OUT" src/app/binnacle/CarState.java src/app/binnacle/BatteryDecoder.java src/app/binnacle/PowerDecoder.java src/app/binnacle/Updater.java src/app/binnacle/DriveWatch.java src/app/binnacle/StartupVolume.java src/app/binnacle/CanAppCheck.java src/app/binnacle/GpsMotion.java src/app/binnacle/Route.java src/app/binnacle/CarPlayStage.java src/app/binnacle/PhoneAlert.java src/app/binnacle/BannerFade.java src/app/binnacle/BrakeWake.java src/app/binnacle/CarElsewhere.java src/app/binnacle/MediaTap.java src/app/binnacle/SpeedGlow.java src/app/binnacle/StripLine.java src/app/binnacle/TripLog.java src/app/binnacle/ChargeLog.java src/app/binnacle/CardChoice.java src/app/binnacle/StripControls.java src/app/binnacle/Season.java tests/*.java
java -cp "$OUT$CPS$JAR" TyreScaleTest
java -cp "$OUT$CPS$JAR" app.binnacle.BatteryDecoderTest
java -cp "$OUT$CPS$JAR" app.binnacle.PowerDecoderTest
java -cp "$OUT$CPS$JAR" app.binnacle.UpdaterTest
java -cp "$OUT$CPS$JAR" app.binnacle.DriveWatchTest
java -cp "$OUT$CPS$JAR" app.binnacle.StartupVolumeTest
java -cp "$OUT$CPS$JAR" app.binnacle.CanAppCheckTest
java -cp "$OUT$CPS$JAR" app.binnacle.GpsMotionTest
java -cp "$OUT$CPS$JAR" app.binnacle.RouteTest
java -cp "$OUT$CPS$JAR" app.binnacle.CarPlayStageTest
java -cp "$OUT$CPS$JAR" app.binnacle.CarSpeedTest
java -cp "$OUT$CPS$JAR" app.binnacle.CarPlayAutoGateTest
java -cp "$OUT$CPS$JAR" app.binnacle.PhoneAlertTest
java -cp "$OUT$CPS$JAR" app.binnacle.BannerFadeTest
java -cp "$OUT$CPS$JAR" app.binnacle.CarElsewhereTest
java -cp "$OUT$CPS$JAR" app.binnacle.MediaTapTest
java -cp "$OUT$CPS$JAR" app.binnacle.SpeedGlowTest
java -cp "$OUT$CPS$JAR" app.binnacle.StripLineTest
java -cp "$OUT$CPS$JAR" app.binnacle.TripLogTest
java -cp "$OUT$CPS$JAR" app.binnacle.ChargeLogTest
java -cp "$OUT$CPS$JAR" app.binnacle.CardChoiceTest
java -cp "$OUT$CPS$JAR" app.binnacle.StripControlsTest
java -cp "$OUT$CPS$JAR" app.binnacle.SeasonTest
