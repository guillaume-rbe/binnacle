#!/bin/bash
# ABSOLUTE RULE, second line of defence: check_readonly.sh reads the source text; this reads what
# javac actually produced, so whitespace, comments, unicode escapes, symlinks or string tricks in
# the source can't hide a write path. build.sh runs it on build/classes after javac and on the
# packed APK before signing, and the build fails if anything here fails.
#   usage: tools/check_bytecode.sh <classes dir>      the compiled classes
#          tools/check_bytecode.sh --apk <apk>        the packed APK (one dex, nothing else executable)
set -uo pipefail
# One byte order for every sort and match, so the pinned listings hash the same on macOS and Linux
# (a locale sort put LocalShell.class before LocalShell$1.class on the Mac and changed the hash).
export LC_ALL=C
cd "$(dirname "$0")/.."
fail=0
bad() { echo "check_bytecode: $*" >&2; fail=1; }

# The APK: exactly one dex (built from the classes checked below), no native libraries, and no
# code hidden in any other entry (assets, res/raw, ...).
if [ "${1:-}" = --apk ]; then
    APK="${2:?usage: check_bytecode.sh --apk <apk>}"
    entries=$(unzip -Z1 "$APK") || { bad "can't list $APK"; exit 1; }
    [ "$(printf '%s\n' "$entries" | grep -cE '\.dex$')" = 1 ] && printf '%s\n' "$entries" | grep -qx 'classes.dex' || bad "APK must hold classes.dex and no other dex"
    printf '%s\n' "$entries" | grep -E '^lib/|\.(so|jar|apk|odex|vdex|oat)$' && bad "native libraries or nested code in the APK (above)"
    while IFS= read -r e; do
        case "$e" in classes.dex|AndroidManifest.xml|resources.arsc|*/) continue;; esac
        magic=$(unzip -p "$APK" "$e" | head -c 4 | od -An -tx1 | tr -d ' \n')
        case "$magic" in 6465780a|7f454c46|504b0304|cafebabe) bad "executable or archive in the APK: $e";; esac
    done <<< "$entries"
    [ $fail -eq 0 ] && echo "check_bytecode: OK (APK holds only the checked code)"
    exit $fail
fi

CLASSES="${1:?usage: check_bytecode.sh <classes dir> | --apk <apk>}"

files=$(find "$CLASSES" -name '*.class' | sort)
[ -n "$files" ] || { bad "no classes in $CLASSES"; exit 1; }
[ -z "$(find "$CLASSES" -type l)" ] || bad "symlinks in $CLASSES"

# One line per instruction: class <TAB> method <TAB> opcode <TAB> reference (Class.member, class
# name or String constant; empty if none). Members of the class itself get its name prefixed.
# javap with a JVM tuned for short runs (serial GC, quick JIT): the same output for about half the
# CPU, which counts in test_guards.sh's ~80 runs of this script.
jp() { javap -J-XX:+UseSerialGC -J-XX:TieredStopAtLevel=1 "$@"; }
# The javap run must succeed: a class it can't read must not pass unchecked.
dump=$(jp -c -p $files 2>/dev/null) || { bad "javap failed"; exit 1; }
TABLE=$(printf '%s\n' "$dump" | awk '
    /^[a-z ]*(class|interface|enum) [^ ]+/ {
        for (i = 1; i <= NF; i++) if ($i == "class" || $i == "interface" || $i == "enum") { cls = $(i+1); break }
        sub(/<.*/, "", cls); gsub(/\./, "/", cls); next
    }
    /^  [^ ]/ {
        m = $0; if (m ~ /static \{\};/) { method = "<clinit>"; next }
        sub(/\(.*/, "", m); n = split(m, w, " "); method = w[n]; sub(/.*\./, "", method); next
    }
    /^ +[0-9]+: [a-z]/ {
        op = $2; ref = ""
        k = index($0, "// ")
        if (k > 0) {
            ref = substr($0, k + 3)
            if (ref ~ /^String /) ref = "String:" substr(ref, 8)
            else {
                sub(/^(Method|InterfaceMethod|Field|class|InvokeDynamic) /, "", ref)
                sub(/:.*/, "", ref)
                gsub(/"/, "", ref)
                if ($0 ~ /\/\/ (Method|InterfaceMethod|Field) / && ref !~ /\//) ref = cls "." ref
            }
        }
        printf "%s\t%s\t%s\t%s\n", cls, method, op, ref
    }')
[ -n "$TABLE" ] || { bad "no instructions found"; exit 1; }
# invokedynamic (lambdas, method references) names its target only in the bootstrap table, which
# the checks below don't read. The app has none (javac can't build them against android.jar).
printf '%s\n' "$TABLE" | awk -F'\t' '$3 == "invokedynamic"' | grep . >&2 && bad "invokedynamic is not allowed (above)"

# refs <regex>: every instruction whose reference matches (extended regex on the reference)
# (patterns go through the environment: awk -v would eat their backslashes)
# (it reads REFS, the instructions that have a reference: about a third of the table, and refs runs
# ~180 times, most of this script's time)
REFS=$(printf '%s\n' "$TABLE" | awk -F'\t' '$4 != ""')
refs() { printf '%s\n' "$REFS" | RE="$1" awk -F'\t' '$4 ~ ENVIRON["RE"]'; }
# only <regex> <class regex>: the reference may appear only in classes matching the second regex
only() {
    local hits; hits=$(refs "$1" | OK="^($2)([$].*)?$" awk -F'\t' '$1 !~ ENVIRON["OK"]')
    [ -z "$hits" ] || { printf '%s\n' "$hits" >&2; bad "$1 used outside $2 (above)"; }
}
# only_method <regex> <class> <method>: the reference may appear only in that one method of that class
only_method() {
    local hits; hits=$(refs "$1" | C="$2" M="$3" awk -F'\t' '$1 != ENVIRON["C"] || $2 != ENVIRON["M"]')
    [ -z "$hits" ] || { printf '%s\n' "$hits" >&2; bad "$1 used outside $2.$3 (above)"; }
}
# never <regex>: the reference must not appear at all
never() {
    local hits; hits=$(refs "$1")
    [ -z "$hits" ] || { printf '%s\n' "$hits" >&2; bad "forbidden: $1 (above)"; }
}

# 1. Binder: only CanFeed.call (the CAN feed) and CarPlayLink.binderCall (xcertplay's CarPlay
#    service, see 2b) may transact; no raw service lookup, binder stubs or native code.
only '\.transact$' 'app/binnacle/(CanFeed|CarPlayLink)'
[ "$(refs '\.transact$' | awk -F'\t' '$1 == "app/binnacle/CanFeed" && $2 == "call"' | wc -l | tr -d ' ')" = 1 ] || bad "CanFeed.call must hold CanFeed's one and only transact"
[ "$(refs '\.transact$' | awk -F'\t' '$1 == "app/binnacle/CarPlayLink" && $2 == "binderCall"' | wc -l | tr -d ' ')" = 1 ] || bad "CarPlayLink.binderCall must hold CarPlayLink's one and only transact"
[ "$(refs '\.transact$' | wc -l | tr -d ' ')" = 2 ] || bad "exactly two transacts allowed (CanFeed.call, CarPlayLink.binderCall)"
never '^android/os/(ServiceManager|HwBinder|HwParcel|SystemProperties)'
never '^android/os/Messenger\.send$'               # we only ever receive on our Messenger
never '\.(queryLocalInterface|linkToDeath)$'
jp -p $files 2>/dev/null | grep -nE ' native |extends android\.os\.Binder|implements .*android\.os\.IInterface' \
    && bad "native methods or binder stubs (above)"

# 2. CanFeed.call: refuses anything but transaction 1 and 2 before it touches the binder, passes
#    its own txn argument straight to transact, and is only ever called with 1 or 2.
call=$(printf '%s\n' "$TABLE" | awk -F'\t' '$1 == "app/binnacle/CanFeed" && $2 == "call" { print $3 }')
[ "$(printf '%s\n' "$call" | head -6 | tr '\n' ' ')" = "iload_1 iconst_1 if_icmpeq iload_1 iconst_2 if_icmpeq " ] \
    || bad "CanFeed.call must start by allowing only txn 1 and 2"
printf '%s\n' "$call" | grep -qxE 'istore_1|iinc|i(add|sub|mul|div|rem|or|and|xor|shl|shr|ushr)' \
    && bad "CanFeed.call must not change or compute the txn"
[ "$(printf '%s\n' "$call" | grep -cE '^(if|tableswitch|lookupswitch)')" = 3 ] \
    || bad "CanFeed.call must make exactly its two txn checks and one null check"
printf '%s\n' "$TABLE" | awk -F'\t' '$1 == "app/binnacle/CanFeed" && $2 == "call"' \
    | awk -F'\t' '{ op[NR] = $3; r[NR] = $4 } END { for (i = 1; i <= NR; i++) if (r[i] ~ /\.transact$/) { print op[i-4]; exit } }' \
    | grep -qx 'iload_1' || bad "CanFeed.call must pass its txn argument unchanged to transact"
sites=$(printf '%s\n' "$TABLE" | awk -F'\t' '
    { op[NR] = $3; r[NR] = $4 }
    END { for (i = 1; i <= NR; i++) if (r[i] == "app/binnacle/CanFeed.call") print op[i-2] }')
[ "$(printf '%s\n' "$sites" | sort | tr '\n' ' ')" = "iconst_1 iconst_2 " ] || bad "CanFeed.call may only be called with 1 and 2 (got: $sites)"

# 2b. CarPlayLink.binderCall: exactly the pinned code. It refuses any code outside 1..13 (the
#     ICarPlayEmbed calls; 11 = setDarkMode, owner OK 30 Nov; 12 = setSafeArea and 13 = attachMap,
#     CarPlay behind the panels and the map-only screen, fork owner OK 23 Dec) before it touches the binder and
#     passes its txn argument unchanged.
#     Any edit to the method changes this list and fails the build until it is reviewed here.
LINK_CLASS=$(printf '%s\n' "$files" | grep '/app/binnacle/CarPlayLink\.class$')
if [ -n "$LINK_CLASS" ]; then
    link_dump=$(jp -c -p "$LINK_CLASS" 2>/dev/null) || bad "javap failed on CarPlayLink"
    bc=$(printf '%s\n' "$link_dump" | awk '/ binderCall\(int, android.os.Parcel, android.os.Parcel, boolean\);/{on=1;next} on && /^  [a-z]/{exit} on')
    # ldc_w is ldc with a wider constant index (the class's constant pool passed 255 entries);
    # the constants themselves are pinned by the string list below
    ops=$(printf '%s\n' "$bc" | grep -E '^ +[0-9]+:' | awk '{print $2}' | sed 's/^ldc_w$/ldc/' | tr '\n' ' ')
    [ "$ops" = "iload_1 iconst_1 if_icmplt iload_1 bipush if_icmple new dup ldc invokespecial athrow aload_0 getfield astore aload ifnonnull iconst_0 ireturn aload iload_1 aload_2 aload_3 iload ifeq iconst_1 goto iconst_0 invokeinterface ifne iconst_0 ireturn aload_3 ifnull aload_3 invokevirtual iconst_1 ireturn astore ldc new dup invokespecial ldc invokevirtual iload_1 invokevirtual ldc invokevirtual aload invokevirtual invokevirtual invokestatic pop iconst_0 ireturn " ] \
        || bad "CarPlayLink.binderCall changed: review it, then update this guard (got: $ops)"
    printf '%s\n' "$bc" | grep -qE '^ +6: bipush +13$' || bad "CarPlayLink.binderCall must refuse codes above 13"
    # its strings: the one service it binds, the interface token, log text and the keys of the
    # state / layout / now-playing / route messages it receives (the route's time left, arrival time,
    # destination and next turn too, and whether it ended at its destination, owner 12 Dec), nothing else
    got=$(refs '^String:' | awk -F'\t' '$1 ~ /^app\/binnacle\/CarPlayLink(\$|$)/ { print $4 }' | sort -u)
    expected=$(sort -u <<'EOF'
String: failed:
String:, need
String:CarPlay link call
String:CarPlay link not allowed:
String:CarPlay link: xcertplay API
String:CarPlay link: bad message
String: or later
String::
String:binnacle
String:com.shilapi.xcertplay
String:com.shilapi.xcertplay.CarPlayEmbedService
String:com.shilapi.xcertplay.embed.ICarPlayEmbed
String:not an ICarPlayEmbed call
String:album
String:app
String:art
String:artId
String:artist
String:arrived
String:controls
String:destination
String:distance
String:duration
String:eta
String:playing
String:position
String:remaining
String:stage
String:title
String:turnDistance
String:turnRoad
String:turnText
String:turnType
String:turnUnits
String:video
EOF
)
    [ "$got" = "$expected" ] || { diff <(printf '%s\n' "$expected") <(printf '%s\n' "$got") >&2; bad "CarPlayLink strings changed: review, then update this guard"; }
fi
# 3. No reflection, dynamic code or native libraries (each could reach any API by name).
never '^java/lang/reflect/'
never '^java/lang/invoke/(MethodHandles?|VarHandle)'
never '^java/lang/Class\.(forName|getMethods?|getDeclaredMethods?|getFields?|getDeclaredFields?|getConstructors?|getDeclaredConstructors?|newInstance)$'
never '^java/lang/ClassLoader\.(loadClass|defineClass)'
never '^dalvik/system/'
never '^java/lang/(System|Runtime)\.(load|loadLibrary)$'

# 4. No processes; sockets only in LocalShell (loopback ADB), HTTP only in CarPacks and Updater.
never '^java/lang/(Runtime\.exec|ProcessBuilder|Process)'
never '^java/net/(ServerSocket|DatagramSocket|MulticastSocket)|^java/nio/channels/|^android/net/Local(Server)?Socket'
only '^java/net/(Socket|InetSocketAddress|InetAddress)(\.|$)' 'app/binnacle/LocalShell'
only '^java/net/(URL|URLConnection|HttpURLConnection)|^javax/net/' 'app/binnacle/(CarPacks|Updater)'
never '^java/net/(HttpURLConnection|URLConnection)\.(setRequestMethod|setDoOutput|getOutputStream)$'

# 4b. Installing apps: only Updater, one session, locked by target() to this app's own package or
#     the CarPlay app's fixed one (Android then needs the installed copy's signing key and the
#     user's tap). Its only web addresses are the latest release's three fixed files (javac folds
#     RELEASE_BASE + name into one constant).
only '^android/content/pm/PackageInstaller' 'app/binnacle/Updater'
only '^android/content/pm/PackageManager\.(getPackageInstaller|canRequestPackageInstalls)$' 'app/binnacle/Updater'
never '^android/content/pm/PackageInstaller\.(uninstall|setPermissionsResult)$|^android/content/pm/PackageInstaller\$SessionParams\.(setInstallerPackageName|setGrantedRuntimePermissions|setWhitelistedRestrictedPermissions|setInstallReason)$'
[ "$(refs '^android/content/pm/PackageInstaller\$SessionParams\.setAppPackageName$' | wc -l | tr -d ' ')" = 1 ] || bad "Updater must lock its install session to one package, once"
[ "$(refs '^android/content/pm/PackageInstaller\.createSession$' | wc -l | tr -d ' ')" = 1 ] || bad "exactly one install session allowed (Updater)"
printf '%s\n' "$TABLE" | awk -F'\t' '$1 == "app/binnacle/Updater" && $2 == "install"' \
    | awk -F'\t' '{ op[NR] = $3; r[NR] = $4 } END { for (i = 1; i <= NR; i++) if (r[i] ~ /SessionParams\.setAppPackageName$/) { print r[i-1]; exit } }' \
    | grep -qx 'app/binnacle/Updater.target' || bad "Updater must lock its install session to target()"
# target(): getPackageName() or the CarPlay app's name, nothing else (no other call, field or text)
t=$(printf '%s\n' "$TABLE" | awk -F'\t' '$1 == "app/binnacle/Updater" && $2 == "target" && $4 != "" { print $4 }' | sort -u | tr '\n' ' ')
[ "$t" = "String:com.shilapi.xcertplay android/content/Context.getPackageName " ] || bad "Updater's target() changed: $t"
got=$(refs '^String:.*(://|\.apk|\.txt)' | awk -F'\t' '$1 ~ /^app\/binnacle\/Updater(\$|$)/ { print $4 }' | sort -u)
expected=$(sort -u <<'EOF'
String:Binnacle.apk
String:BinnacleCarPlay.apk
String:base.apk
String:binnacle-update.txt
String:https://github.com/guillaume-rbe/binnacle/releases/latest/download/
EOF
)
[ "$got" = "$expected" ] || { diff <(printf '%s\n' "$expected") <(printf '%s\n' "$got") >&2; bad "Updater addresses changed: review, then update this guard"; }
refs '^String:.*://' | awk -F'\t' '$1 !~ /^app\/binnacle\/(CarPacks|Updater)(\$|$)/' | grep -E 'String:https?://' >&2 && bad "web addresses outside CarPacks/Updater (above)"

# 5. Files: FileOutputStream only in CarPacks (its own files dir), FileWriter only in CameraPane
#    (the camera decoder's sysfs nodes); nothing else may open a file for writing.
only '^java/io/FileOutputStream' 'app/binnacle/CarPacks'
only_method '^java/io/FileWriter' 'app/binnacle/CameraPane' 'writeDecoder'
never '^java/io/(RandomAccessFile|PrintStream\.<init>|PrintWriter\.<init>)$|^java/io/RandomAccessFile|^java/nio/file/|^android/os/ParcelFileDescriptor|^android/system/Os'
# other ways to open a file for writing: AtomicFile (a FileOutputStream on any path), the app's
# private files through Context, java.util.logging's file handler
never '^android/util/AtomicFile|\.openFileOutput$|^java/util/logging/FileHandler'
# CameraPane: writeDecoder only ever gets the decoder folder and its two nodes. It is called exactly
# twice, from setUpDecoder, with the fixed node name and value as constants; its File is built on
# the fixed folder (so no other path, and no "../", can reach the FileWriter).
only_method '^app/binnacle/CameraPane\.writeDecoder$' 'app/binnacle/CameraPane' 'setUpDecoder'
got=$(printf '%s\n' "$TABLE" | awk -F'\t' '$1 == "app/binnacle/CameraPane" && $2 == "setUpDecoder" { print $3 " " $4 }')
[ "$got" = "$(printf '%s\n' 'ldc String:channel' 'ldc String:2' 'invokestatic app/binnacle/CameraPane.writeDecoder' \
    'ldc String:N_P_pre_format' 'ldc String:AHD_1080P_30' 'invokestatic app/binnacle/CameraPane.writeDecoder' 'return ')" ] \
    || bad "CameraPane.setUpDecoder may only write channel=2 and N_P_pre_format=AHD_1080P_30 (got: $got)"
got=$(printf '%s\n' "$TABLE" | awk -F'\t' '$1 == "app/binnacle/CameraPane" && $2 == "writeDecoder" { print $3 " " $4 }' | head -5)
[ "$got" = "$(printf '%s\n' 'new java/io/File' 'dup ' 'ldc String:/sys/ziqi/camera' 'aload_0 ' 'invokespecial java/io/File.<init>')" ] \
    || bad "CameraPane.writeDecoder must open DECODER_DIR/<node> (got: $got)"
[ "$(refs '^java/io/File\.' | awk -F'\t' '$1 == "app/binnacle/CameraPane" && $2 == "writeDecoder" && $4 ~ /<init>/' | wc -l | tr -d ' ')" = 1 ] \
    || bad "CameraPane.writeDecoder may build exactly one File"

# 6. Content providers and settings: one Settings.System read in StockScreens, nothing else.
only '^android/content/ContentResolver|\.getContentResolver$|^android/provider/Settings\$' 'app/binnacle/StockScreens'
[ "$(refs '^android/provider/Settings\$' | awk -F'\t' '{ print $4 }' | sort -u)" = 'android/provider/Settings$System.getInt' ] \
    || bad "StockScreens may only call Settings.System.getInt"
never '^android/content/(ContentProviderClient|ContentValues)|^android/provider/Settings\$[A-Za-z]+\.put'

# 7. Talking to other apps: fixed places only (CAN bind in CanFeed; camera close broadcast in Launch;
#    logger query and LED strip order in DashApp; logger start in DashActivity). No ordered or sticky broadcasts.
only '\.bindService$' 'app/binnacle/(CanFeed|CarPlayLink)'
only '\.sendBroadcast$' 'app/binnacle/(Launch|DashApp)'
only '\.(startService|startForegroundService)$' 'app/binnacle/DashActivity'
never '\.(sendOrderedBroadcast|sendStickyBroadcast|sendBroadcastAsUser|startInstrumentation)$'
# 7b. Each send is pinned to its method and its strings (audit #8a): a broadcast or service start
#     added to Launch, DashApp or DashActivity with another target (ZLink's call-state message is
#     forwarded to the MCU) fails here even though the class is allowed above.
[ "$(refs '\.sendBroadcast$' | awk -F'\t' '($1 == "app/binnacle/Launch" && $2 == "closeCamera") || ($1 == "app/binnacle/DashApp" && ($2 == "checkLogger" || $2 == "sendStrip"))' | cut -f1,2 | sort -u | wc -l | tr -d ' ')" = 3 ] \
    && [ "$(refs '\.sendBroadcast$' | wc -l | tr -d ' ')" = 3 ] || bad "sendBroadcast only once each in Launch.closeCamera, DashApp.checkLogger and DashApp.sendStrip"
[ "$(refs '\.(startService|startForegroundService)$' | awk -F'\t' '$1 != "app/binnacle/DashActivity" || $2 != "startLogger"')" = "" ] \
    || bad "services may only be started in DashActivity.startLogger"
strings_of() { refs '^String:' | C="$1" M="$2" awk -F'\t' '$1 == ENVIRON["C"] && $2 == ENVIRON["M"] { print $4 }' | sort -u | tr '\n' '|'; }
[ "$(strings_of app/binnacle/Launch closeCamera)" = 'String:com.xbs.action.reqcam|String:com.xbs.frontcam|String:reqVal|' ] \
    || bad "Launch.closeCamera's strings changed: $(strings_of app/binnacle/Launch closeCamera)"
[ "$(strings_of app/binnacle/DashApp checkLogger)" = 'String:app.binnacle.logger|String:app.binnacle.logger.QUERY|String:app.binnacle.permission.CONTROL_LOGGER|String:com.lotech.tesladash|' ] \
    || bad "DashApp.checkLogger's strings changed: $(strings_of app/binnacle/DashApp checkLogger)"
# the LED strip's order goes to the owner's Ruban LED app only, to a holder of that app's own permission (owner OK 23 Dec)
[ "$(strings_of app/binnacle/DashApp sendStrip)" = 'String:app.binnacle.STRIP_ORDER|String:app.rubanled|String:app.rubanled.permission.SHARE_STRIP|String:order|' ] \
    || bad "DashApp.sendStrip's strings changed: $(strings_of app/binnacle/DashApp sendStrip)"
[ "$(strings_of app/binnacle/DashActivity startLogger)" = 'String:app.binnacle.logger|String:app.binnacle.logger.CaptureService|String:binnacle|String:drive logger not started:|String:logger_autostart|' ] \
    || bad "DashActivity.startLogger's strings changed: $(strings_of app/binnacle/DashActivity startLogger)"
# (the permission name android.permission.ANSWER_PHONE_CALLS, CarPlay calls' pinned grant, is no such name: allowed in LocalShell only)
hits=$(refs '^String:.*(PHONE_CALL|phoneMode|carplay_wireless)' \
    | awk -F'\t' '{ s = $4; if ($1 == "app/binnacle/LocalShell" || $1 == "app/binnacle/LocalShell$Command") gsub(/android[.]permission[.]ANSWER_PHONE_CALLS/, "", s) } s ~ /PHONE_CALL|phoneMode|carplay_wireless/')
[ -z "$hits" ] || { printf '%s\n' "$hits" >&2; bad "forbidden: call-state message names (above)"; }
only '^String:.*zjinnova' 'app/binnacle/(Launch|HubActivity)'
# binder calls that run code in another process without transact (audit #8c)
never '^android/os/(IBinder|Binder)\.(dump|dumpAsync|shellCommand)$'
# PendingIntents and IntentSenders deliver an intent later, or as another app: only Updater's one
# broadcast back to its own Status receiver (the install result). No alarms, no isolated services.
never '^android/app/PendingIntent\.(getService|getForegroundService|getActivity|getActivities|send)$|^android/content/IntentSender\.sendIntent$|\.bindIsolatedService$|^android/app/AlarmManager(\.|$)'
only_method '^android/app/PendingIntent\.getBroadcast$|^android/app/PendingIntent\.getIntentSender$' 'app/binnacle/Updater' 'commit'
[ "$(refs '^android/app/PendingIntent\.getBroadcast$' | wc -l | tr -d ' ')" = 1 ] || bad "exactly one PendingIntent allowed (Updater's install result)"
refs '^class app/binnacle/Updater\$Status$|^app/binnacle/Updater\$Status$' | awk -F'\t' '$1 == "app/binnacle/Updater" && $2 == "commit"' | grep -q . \
    || bad "Updater's PendingIntent must target its own Status receiver"
# Activities: only the places that open screens (Launch for other apps, the hub and setup for their
# own and Android's settings screens, Updater's install confirm screen).
only '\.startActivit(y|ies|yForResult|yIfNeeded|yFromChild|yFromFragment)$' 'app/binnacle/(Launch|HubActivity|SetupActivity|Updater[$]Status)'
never '\.startActivities$|\.startIntentSender[A-Za-z]*$'
# Audio: only StartupVolume, and only the music level and its mute (owner OK 4 Nov). Nothing that
# changes the audio mode or passes parameters to the audio HAL (this ROM's HAL may talk to the MCU).
only '^android/media/AudioManager\.' 'app/binnacle/StartupVolume'
never '^android/media/AudioManager\.(setParameters|setMode|setRingerMode|setMicrophoneMute|setSpeakerphoneOn|setBluetoothScoOn|startBluetoothSco|setStreamMute|setStreamSolo|setWiredHeadsetOn|adjustVolume|adjustSuggestedStreamVolume|setAllowedCapturePolicy)$|^android/media/AudioSystem'
[ "$(refs '^android/media/AudioManager\.(setStreamVolume|adjustStreamVolume)$' | wc -l | tr -d ' ')" = 2 ] || bad "StartupVolume may set the music level and unmute it, once each"

# Bluetooth: only BluetoothName (owner OK 2 Dec), PhoneAlerts (below) and BluetoothKeepOn (owner OK 9 Dec, below). BluetoothName: only the adapter's name and on/off state:
# read them, and one setName between the two fixed names (its strings pinned below).
only '^android/bluetooth/' 'app/binnacle/(BluetoothName|PhoneAlerts|BluetoothKeepOn)'
# BluetoothKeepOn (owner OK 9 Dec): reads the adapter's state and turns it back on, once, in turnOn.
refs '^android/bluetooth/' | awk -F'\t' '$1 ~ /^app\/binnacle\/BluetoothKeepOn([$].*)?$/ && $4 !~ /^android\/bluetooth\/BluetoothAdapter(\.(getDefaultAdapter|isEnabled|getState|enable|ACTION_STATE_CHANGED|EXTRA_STATE|STATE_OFF|STATE_ON))?$/' | grep . >&2 \
    && bad "BluetoothKeepOn may only read the adapter's state and turn it on (above)"
[ "$(refs '^android/bluetooth/BluetoothAdapter\.enable$' | wc -l | tr -d ' ')" = 1 ] || bad "exactly one Bluetooth enable allowed (BluetoothKeepOn.turnOn)"
only_method '^android/bluetooth/BluetoothAdapter\.enable$' 'app/binnacle/BluetoothKeepOn' 'turnOn'
refs '^android/bluetooth/' | awk -F'\t' '$1 ~ /^app\/binnacle\/BluetoothName([$].*)?$/ && $4 !~ /^android\/bluetooth\/BluetoothAdapter(\.(getDefaultAdapter|isEnabled|getName|setName))?$/' | grep . >&2 \
    && bad "BluetoothName may only read the adapter's name and state and rename it (above)"
[ "$(refs '^android/bluetooth/BluetoothAdapter\.setName$' | wc -l | tr -d ' ')" = 1 ] || bad "exactly one Bluetooth rename allowed (BluetoothName.set)"
only_method '^android/bluetooth/BluetoothAdapter\.setName$' 'app/binnacle/BluetoothName' 'set'
got=$(refs '^String:' | awk -F'\t' '$1 == "app/binnacle/BluetoothName" { print $4 }' | sort -u | tr '\n' '|')
[ "$got" = "String:A007|String:Android Bluetooth is off|String:Android kept the old name|String:Android refused the name|String:Batmobile|String:Bluetooth has another name|String:CarPlay|String:android.bluetooth.adapter.action.REQUEST_DISCOVERABLE|String:android.bluetooth.adapter.extra.DISCOVERABLE_DURATION|" ] \
    || bad "BluetoothName's strings changed: $got"
# PhoneAlerts (owner OK 3 Dec): the iPhone's notification feed over Bluetooth LE. Only these calls:
# advertise, link, read the notification service, subscribe, and the one ANCS request.
BT_OK='^android/bluetooth/(BluetoothAdapter(\.(getDefaultAdapter|isEnabled|getBluetoothLeAdvertiser))?|BluetoothManager(\.openGattServer)?|BluetoothGattServer(\.close)?|BluetoothGattServerCallback(\.<init>)?|BluetoothGattCallback(\.<init>)?|BluetoothDevice(\.connectGatt)?|BluetoothGatt(\.(disconnect|close|discoverServices|getService|setCharacteristicNotification|writeDescriptor|writeCharacteristic))?|BluetoothGattService(\.getCharacteristic)?|BluetoothGattCharacteristic(\.(getUuid|getValue|getDescriptor|setValue|setWriteType))?|BluetoothGattDescriptor(\.(setValue|ENABLE_NOTIFICATION_VALUE))?|le/AdvertiseCallback(\.<init>)?|le/AdvertiseData([$]Builder(\.(<init>|addServiceUuid|build))?)?|le/AdvertiseSettings([$]Builder(\.(<init>|setAdvertiseMode|setTxPowerLevel|setConnectable|setTimeout|build))?)?|le/BluetoothLeAdvertiser(\.(startAdvertising|stopAdvertising))?)$'
refs '^android/bluetooth/' | OK="$BT_OK" awk -F'\t' '$1 ~ /^app\/binnacle\/PhoneAlerts([$].*)?$/ && $4 !~ ENVIRON["OK"]' | grep . >&2 \
    && bad "PhoneAlerts may only advertise, link, subscribe and ask for a notification (above)"
[ "$(refs '^android/bluetooth/BluetoothGatt\.writeCharacteristic$' | wc -l | tr -d ' ')" = 1 ] || bad "exactly one Control Point write allowed (PhoneAlerts.fetchNext)"
only_method '^android/bluetooth/BluetoothGatt\.writeCharacteristic$' 'app/binnacle/PhoneAlerts' 'fetchNext'
[ "$(refs '^android/bluetooth/BluetoothGattCharacteristic\.setValue$' | wc -l | tr -d ' ')" = 1 ] || bad "exactly one characteristic value set (PhoneAlerts.fetchNext)"
only_method '^android/bluetooth/BluetoothGattCharacteristic\.setValue$' 'app/binnacle/PhoneAlerts' 'fetchNext'
[ "$(refs '^android/bluetooth/BluetoothGatt\.writeDescriptor$' | wc -l | tr -d ' ')" = 1 ] || bad "exactly one descriptor write allowed (PhoneAlerts.subscribeNext)"
only_method '^android/bluetooth/BluetoothGatt\.writeDescriptor$' 'app/binnacle/PhoneAlerts' 'subscribeNext'
[ "$(refs '^app/binnacle/PhoneAlert\.request$' | wc -l | tr -d ' ')" = 1 ] || bad "PhoneAlert.request must be called exactly once (PhoneAlerts.fetchNext)"
only_method '^app/binnacle/PhoneAlert\.request$' 'app/binnacle/PhoneAlerts' 'fetchNext'
# the request's first byte is ANCS command 0 (GetNotificationAttributes); never 2 (act on it)
req=$(printf '%s\n' "$TABLE" | awk -F'\t' '$1 == "app/binnacle/PhoneAlert" && $2 == "request" { print $3 }' | head -6 | tr '\n' ' ')
[ "$req" = "bipush newarray dup iconst_0 iconst_0 bastore " ] || bad "PhoneAlert.request must start with command 0 (got: $req)"


# 8. No string anywhere that names a car-write path, even if nothing calls it yet.
never '^String:.*(com\.xbs\.carsetup|com\.xbs\.can\.provider|/dev/tty|ttyHS|McuSerial|McuManager|com\.mct\.serial|txMessengerPack|txGeneralProtocol|txPerformUartPack|txUpdateProtocol|setUartNormalTransmitEnable|writeData)'

# 9. LocalShell: its string constants are exactly these. A new command, a different ADB service
#    (exec:, root:, reboot:, ...) or a concatenated one would add a string here.
got=$(refs '^String:' | awk -F'\t' '$1 ~ /^app\/binnacle\/LocalShell(\$|$)/ { print $4 }' | sort -u)
expected=$(sort -u <<'EOF'
String:android.permission.ANSWER_PHONE_CALLS
String:127.0.0.1
String:ADB on the unit asks for a key
String:the shell took too long
String:too much output from the shell
String:ADB_KEEP_OFF
String:ADB_KEEP_ON
String:ADB_LOCAL_ONLY
String:ADB_NETWORK
String:ANDROID_BT_OFF
String:STOCK_BT_OFF
String:RESTART
String:command -v svc >/dev/null && (nohup sh -c \'sleep 2; svc power reboot\' </dev/null >/dev/null 2>&1 &) && echo BINNACLE_OK
String:STOCK_BT_ON
String:su 0 setprop persist.car.use_system_bt 1 && echo BINNACLE_OK
String:ANDROID_BT_ON
String:BINNACLE_OK
String:BT_AUTOCONNECT_GET
String:BT_AUTOCONNECT_OFF
String:BT_AUTOCONNECT_ON
String:BT_VOLUME_FIX_OFF
String:BT_VOLUME_FIX_ON
String:CARPLAY_CALLS_OFF
String:CARPLAY_CALLS_ON
String:END_CARPLAY
String:GPS_DUMPS_OFF
String:GPS_DUMPS_ON
String:SCREENSHOT
String:STOCK_CAMERA_OFF
String:STOCK_CAMERA_ON
String:STOCK_TOASTS_OFF
String:STOCK_TOASTS_ON
String:UNIT_STATUS
String:UTF-8
String:WIFI_REJOIN
String:WIFI_SCANS_OFF
String:WIFI_SCANS_ON
String:XCERTPLAY_LOCATION
String:CARPLAY_ANSWER
String:pm grant com.shilapi.xcertplay android.permission.ANSWER_PHONE_CALLS && echo BINNACLE_OK
String:POWER_STATUS
String:LOGGER_BACKGROUND_ON
String:LOGGER_BACKGROUND_OFF
String:CARPLAY_BACKGROUND_ON
String:CARPLAY_BACKGROUND_OFF
String:su 0 grep -o -e name=.app.binnacle.logger. -e name=.com.shilapi.xcertplay. /data/system/appPowerSaveConfig.xml; echo BINNACLE_OK
String:su 0 sh -c \'F=/data/system/appPowerSaveConfig.xml; T=$F.binnacle; grep -q name=.app.binnacle.logger. $F && exit 0; tail -n 1 $F | grep -qx \"</app_powersave_config>\" || exit 1; [ -f $F.binnacle-bak ] || cp -p $F $F.binnacle-bak || exit 1; grep -vx \"</app_powersave_config>\" $F > $T && echo \"<package name=\\\"app.binnacle.logger\\\" optimize=\\\"1\\\" alarm=\\\"0\\\" wakelock=\\\"0\\\" network=\\\"0\\\" autolaunch=\\\"2\\\" secondarylaunch=\\\"2\\\" lockscreencleanup=\\\"2\\\" consumertype=\\\"4\\\" exemptsource=\\\"0\\\" />\" >> $T && echo \"</app_powersave_config>\" >> $T && [ $(grep -c ^ $T) = $(( $(grep -c ^ $F) + 1 )) ] && cat $T > $F; R=$?; rm -f $T; exit $R\' && echo BINNACLE_OK
String:su 0 sh -c \'F=/data/system/appPowerSaveConfig.xml; T=$F.binnacle; grep -q name=.app.binnacle.logger. $F || exit 0; grep -v name=.app.binnacle.logger. $F > $T && [ $(grep -c ^ $T) = $(( $(grep -c ^ $F) - 1 )) ] && cat $T > $F; R=$?; rm -f $T; exit $R\' && echo BINNACLE_OK
String:su 0 sh -c \'F=/data/system/appPowerSaveConfig.xml; T=$F.binnacle; grep -q name=.com.shilapi.xcertplay. $F && exit 0; tail -n 1 $F | grep -qx \"</app_powersave_config>\" || exit 1; [ -f $F.binnacle-bak ] || cp -p $F $F.binnacle-bak || exit 1; grep -vx \"</app_powersave_config>\" $F > $T && echo \"<package name=\\\"com.shilapi.xcertplay\\\" optimize=\\\"1\\\" alarm=\\\"0\\\" wakelock=\\\"0\\\" network=\\\"0\\\" autolaunch=\\\"2\\\" secondarylaunch=\\\"2\\\" lockscreencleanup=\\\"2\\\" consumertype=\\\"4\\\" exemptsource=\\\"0\\\" />\" >> $T && echo \"</app_powersave_config>\" >> $T && [ $(grep -c ^ $T) = $(( $(grep -c ^ $F) + 1 )) ] && cat $T > $F; R=$?; rm -f $T; exit $R\' && echo BINNACLE_OK
String:su 0 sh -c \'F=/data/system/appPowerSaveConfig.xml; T=$F.binnacle; grep -q name=.com.shilapi.xcertplay. $F || exit 0; grep -v name=.com.shilapi.xcertplay. $F > $T && [ $(grep -c ^ $T) = $(( $(grep -c ^ $F) - 1 )) ] && cat $T > $F; R=$?; rm -f $T; exit $R\' && echo BINNACLE_OK
String:\u0000
String:appops set --uid com.shilapi.xcertplay COARSE_LOCATION allow && echo BINNACLE_OK
String:appops set com.xbs.launcher1 TOAST_WINDOW allow && echo BINNACLE_OK
String:appops set com.xbs.launcher1 TOAST_WINDOW ignore && echo BINNACLE_OK
String:bad ADB message
String:echo adb=$(getprop persist.adb.tcp.port) dumps=$(getprop persist.vendor.sys.core.enabled) bt=$(getprop persist.car.use_system_bt) absvol=$(getprop persist.bluetooth.disableabsvol) su=$(command -v su) && appops get com.xbs.launcher1 TOAST_WINDOW; echo BINNACLE_OK
String:host::\u0000
String:mkdir -p /sdcard/Binnacle/screenshots && screencap -p /sdcard/Binnacle/screenshots/$(date +%Y%m%d-%H%M%S).png && echo BINNACLE_OK
String:no reply from the shell
String:pm grant com.shilapi.xcertplay android.permission.CALL_PHONE && (pm grant com.shilapi.xcertplay android.permission.ANSWER_PHONE_CALLS || true) && telecom set-phone-account-enabled com.shilapi.xcertplay/com.shilapi.xcertplay.telecom.CarPlayConnectionService carplay 0 && telecom set-user-selected-outgoing-phone-account com.shilapi.xcertplay/com.shilapi.xcertplay.telecom.CarPlayConnectionService carplay 0 && su 0 pm disable com.android.dialer/com.android.incallui.InCallServiceImpl && echo BINNACLE_OK
String:service call wifi 58 i32 0 && echo BINNACLE_OK
String:service call wifi 58 i32 1 && echo BINNACLE_OK
String:service call wifi 58 i32 1 && svc wifi enable && service call wifi 20 s16 com.android.shell && echo BINNACLE_OK
String:settings get system xbs_isautoconnect && echo BINNACLE_OK
String:settings put system xbs_isautoconnect false && echo BINNACLE_OK
String:settings put system xbs_isautoconnect true && echo BINNACLE_OK
String:shell:
String:su 0 pm disable com.xbs.frontcam/com.xbs.frontcam.CameraActivity && echo BINNACLE_OK
String:su 0 pm enable com.android.dialer/com.android.incallui.InCallServiceImpl && telecom set-phone-account-disabled com.shilapi.xcertplay/com.shilapi.xcertplay.telecom.CarPlayConnectionService carplay 0 && pm revoke com.shilapi.xcertplay android.permission.CALL_PHONE && (pm revoke com.shilapi.xcertplay android.permission.ANSWER_PHONE_CALLS || true) && echo BINNACLE_OK
String:su 0 pm enable com.xbs.frontcam/com.xbs.frontcam.CameraActivity && echo BINNACLE_OK
String:su 0 setprop persist.adb.tcp.port \'\' && echo BINNACLE_OK
String:su 0 setprop persist.adb.tcp.port 5555 && echo BINNACLE_OK
String:su 0 setprop persist.bluetooth.disableabsvol \'\' && echo BINNACLE_OK
String:su 0 setprop persist.bluetooth.disableabsvol true && echo BINNACLE_OK
String:su 0 setprop persist.car.use_system_bt \'\' && echo BINNACLE_OK
String:su 0 setprop persist.car.use_system_bt 2 && echo BINNACLE_OK
String:su 0 setprop persist.vendor.sys.core.enabled 0 && su 0 sh -c \'rm -rf /data/corefile/*\' && echo BINNACLE_OK
String:su 0 setprop persist.vendor.sys.core.enabled 1 && echo BINNACLE_OK
String:svc wifi disable && sleep 2 && svc wifi enable && echo BINNACLE_OK
String:unexpected ADB reply
String:su 0 sh -c \'for T in iptables ip6tables; do while $T -w -D INPUT -p tcp --dport 5555 ! -i lo -j DROP 2>/dev/null; do :; done; while $T -w -D OUTPUT -o lo -p tcp --dport 5555 -j binnacle_adb 2>/dev/null; do :; done; $T -w -F binnacle_adb 2>/dev/null; $T -w -X binnacle_adb 2>/dev/null; done; true\' && echo BINNACLE_OK
String:su 0 sh -c \'U=$(stat -c %u /data/data/com.xbs.launcher) && [ $U -ge 10000 ] && for T in iptables ip6tables; do $T -w -C INPUT -p tcp --dport 5555 ! -i lo -j DROP 2>/dev/null || $T -w -I INPUT -p tcp --dport 5555 ! -i lo -j DROP || exit 1; if $T -w -N binnacle_adb 2>/dev/null; then $T -w -A binnacle_adb -m owner --uid-owner 0 -j RETURN && $T -w -A binnacle_adb -m owner --uid-owner 2000 -j RETURN && $T -w -A binnacle_adb -m owner --uid-owner $U -j RETURN && $T -w -A binnacle_adb -p tcp -j REJECT --reject-with tcp-reset || { $T -w -F binnacle_adb; $T -w -X binnacle_adb; exit 1; }; fi; $T -w -C binnacle_adb -m owner --uid-owner $U -j RETURN && $T -w -C binnacle_adb -p tcp -j REJECT --reject-with tcp-reset || exit 1; $T -w -C OUTPUT -o lo -p tcp --dport 5555 -j binnacle_adb 2>/dev/null || $T -w -I OUTPUT -o lo -p tcp --dport 5555 -j binnacle_adb || exit 1; done\' && echo BINNACLE_OK
EOF
)
[ "$got" = "$expected" ] || { diff <(printf '%s\n' "$expected") <(printf '%s\n' "$got") >&2; bad "LocalShell strings changed: review, then update this guard"; }

# 9b. LocalShell: its whole compiled code is pinned, not just its strings. The ADB message codes
#     are int constants, so a second stream (an OPEN of "exec:su 0 ..." spelled as bytes) would add
#     no string at all; it changes this listing instead. The listing leaves out the constant-pool
#     numbers and offsets, so only a real change to the code fails it. After a reviewed change to
#     LocalShell: run this script, check the listing it prints, then put its new hash here.
SHELL_CLASSES=$(printf '%s\n' "$files" | grep -E '/app/binnacle/LocalShell(\$[^/]*)?\.class$')
if [ -n "$SHELL_CLASSES" ]; then
    shell_code=$(jp -c -p $SHELL_CLASSES 2>/dev/null | grep -v '^Compiled from' \
        | sed -E 's/^ +[0-9]+: /  /; s/#[0-9]+(, *[0-9]+)?/#/; s/^( +)ldc(_w|2_w)? /\1ldc /; s/^( +(if[a-z_]*|goto(_w)?|jsr(_w)?)) +[0-9]+$/\1/; s/^ +[0-9-]+: [0-9]+$/  case/; s/ +$//; s/  +/ /g')
    # sha256sum (Linux, GNU coreutils) or shasum (macOS); no tool means no hash, which fails below.
    if command -v sha256sum >/dev/null 2>&1; then hash_cmd='sha256sum'
    elif command -v shasum >/dev/null 2>&1; then hash_cmd='shasum -a 256'
    else bad "no sha256sum or shasum found: cannot check LocalShell's code"; hash_cmd='false'; fi
    sum=$(printf '%s\n' "$shell_code" | $hash_cmd | cut -c1-64)
    [ "$sum" = '8ec4a56b0f8b27d1897455a9330835e81ce8cea8c189437c5aae48d4a2e574c0' ] || { printf '%s\n' "$shell_code" >&2; bad "LocalShell's code changed (hash $sum): review the listing above, then update this guard"; }
    # and, readably: send() only from run(), four times (connect, open the one shell stream, ack, close)
    [ "$(refs '^app/binnacle/LocalShell\.send$' | awk -F'\t' '$1 == "app/binnacle/LocalShell" && $2 == "run"' | wc -l | tr -d ' ')" = 4 ] \
        && [ "$(refs '^app/binnacle/LocalShell\.send$' | wc -l | tr -d ' ')" = 4 ] || bad "LocalShell.run must send exactly its four ADB messages"
fi

# 10. Nested classes are what they say they are: a class whose name holds a '$' is let through the
#     per-class rules above as part of its outer class, so it must come from that class's own source
#     file. A top-level class named "LocalShell$X" written in Evil.java is refused.
#     (check_readonly.sh also refuses a '$' in any class name written in the source.)
nested=$(printf '%s\n' "$files" | grep '\$')
if [ -n "$nested" ]; then
    fake=$(jp $nested 2>/dev/null | awk '
        /^Compiled from / { src = $3; gsub(/"/, "", src); next }
        /(class|interface|enum) / {
            for (i = 1; i <= NF; i++) if ($i == "class" || $i == "interface" || $i == "enum") { n = $(i+1); break }
            sub(/<.*/, "", n); outer = n; sub(/\$.*/, "", outer); sub(/.*\./, "", outer)
            # AGP writes the R classes straight to R.jar, with no source file: those are checked below
            if (src == "" && n ~ /^app\.binnacle\.R\$[a-z_]+$/) { src = ""; next }
            if (src != outer ".java") print n " (from " src ")"; src = ""
        }')
    [ -z "$fake" ] || { printf '%s\n' "$fake" >&2; bad "classes named like nested ones that are not nested (above)"; }
fi
# 10b. The R classes (app/binnacle/R and R$<type>) hold resource ids and nothing else: only static
#      int / int[] fields and a constructor, and no code beyond setting those fields. Checked for
#      every R class, from build.sh's javac or AGP's R.jar alike.
R_CLASSES=$(printf '%s\n' "$files" | grep -E '/app/binnacle/R(\$[^/]*)?\.class$')
if [ -n "$R_CLASSES" ]; then
    r_members=$(jp -p $R_CLASSES 2>/dev/null | grep -vE '^(Compiled from |\}$)' \
        | grep -vE '^public (final )?class app\.binnacle\.R(\$[a-z_]+)? \{$' \
        | grep -vE '^  public static (final )?int(\[\])? [A-Za-z_][A-Za-z0-9_]*;$' \
        | grep -vE '^  (public |private )?app\.binnacle\.R(\$[a-z_]+)?\(\);$' \
        | grep -vE '^  static \{\};$')
    [ -z "$r_members" ] || { printf '%s\n' "$r_members" >&2; bad "R classes may hold only resource ids (above)"; }
    r_calls=$(printf '%s\n' "$TABLE" | awk -F'\t' '$1 ~ /^app\/binnacle\/R(\$|$)/ && $4 != "" && $4 != "java/lang/Object.<init>" && $4 !~ /^app\/binnacle\/R(\$[a-z_]+)?\.[A-Za-z_][A-Za-z0-9_]*$/')
    [ -z "$r_calls" ] || { printf '%s\n' "$r_calls" >&2; bad "R classes may only set their own ids (above)"; }
fi

[ $fail -eq 0 ] && echo "check_bytecode: OK (compiled code is receive-only)"
exit $fail
