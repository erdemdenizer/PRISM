#!/usr/bin/env bash
# Verifies a macOS application image of PRISM by what it really does (ADR-0020).
#
#   verify-image.sh <prism-...-macos-<arch>.zip> <results folder> [image-probe.jar] [window-id.swift]
#
# Every check is PASS, FAIL, INFO or NOT TESTED in results.tsv; a check that was not carried out is
# never counted as passed. Exit 0 only when nothing is FAIL or NOT TESTED; the verdict is in summary.txt.
#
# Run it as an ordinary user, logged in at the Mac's own desktop (the probe and the window start
# JavaFX, and a window needs a session). It starts and stops only processes of the image it unpacks.
# Logs, settings and journals go to a home folder of its own: the launchers are started with
# user.home redirected, which is where UserFolders takes the macOS folders from (ADR-0007).
set -u

abspath() { # macOS has no readlink -f before Ventura
    local target="$1"
    if [ -d "$target" ]; then (cd "$target" && pwd -P); else (cd "$(dirname "$target")" && printf '%s/%s\n' "$(pwd -P)" "$(basename "$target")"); fi
}

# Runs a command with a bound in seconds; kills it if it outlives the bound. Exit 124 means it did.
with_timeout() {
    local bound="$1"; shift
    "$@" & local child=$!
    local waited=0
    while kill -0 "$child" 2>/dev/null; do
        if [ "$waited" -ge "$bound" ]; then kill -TERM "$child" 2>/dev/null; sleep 2; kill -KILL "$child" 2>/dev/null; return 124; fi
        sleep 1; waited=$((waited + 1))
    done
    wait "$child"
}

archive="$(abspath "${1:?archive}")"
results="${2:?results folder}"
here="$(cd "$(dirname "$0")" && pwd -P)"
probe="${3:-$here/image-probe.jar}"
windowid="${4:-$here/window-id.swift}"
mkdir -p "$results"
results="$(abspath "$results")"
work="$results/work"
rm -rf "$work"
mkdir -p "$work"
tsv="$results/results.tsv"
printf 'scenario\tcheck\tresult\tdetail\n' > "$tsv"
scenario=setup

rep() { # check result detail
    printf '%s\t%s\t%s\t%s\n' "$scenario" "$1" "$2" "$(printf '%s' "${3:-}" | tr '\t\n' '  ')" >> "$tsv"
    echo "$2 $scenario/$1 ${3:-}"
}
check() { # check ok(true|false) detail
    if [ "$2" = true ]; then rep "$1" PASS "${3:-}"; else rep "$1" FAIL "${3:-}"; fi
}
is() { [ "$1" = "$2" ] && echo true || echo false; }
matches() { printf '%s' "$1" | grep -Eq -- "$2" && echo true || echo false; }

# Every process whose executable lies inside the given bundle.
image_processes() {
    local dir="$1"
    ps -axo pid=,comm= 2>/dev/null | awk -v d="$dir/" 'index($2, d) == 1 { print $1 }'
}
isolated() { # name: points the next start's home, and so its log, settings and journal, at a fresh place
    export PRISM_HOME="$work/$1/home"
    mkdir -p "$PRISM_HOME"
    export JAVA_TOOL_OPTIONS="-Duser.home=$PRISM_HOME"
}
log_of() { cat "$PRISM_HOME"/Library/Logs/PrismSystemResourceManager/*.log 2>/dev/null; }

# ----- The archive -----
scenario=archive
if [ -f "$archive.sha256" ]; then
    expected="$(cut -d' ' -f1 "$archive.sha256")"
    actual="$(shasum -a 256 "$archive" | cut -d' ' -f1)"
    check sha256 "$(is "$expected" "$actual")" "$actual"
else
    rep sha256 'NOT TESTED' "no $archive.sha256 beside the archive"
fi
# ditto restores the bundle's links and execute bits; it is also the one unarchiver that consumes
# AppleDouble entries instead of writing them out, so the checks that follow run on a clean bundle.
# The scenario below unpacks the same archive the way a person's double-click does.
/usr/bin/ditto -x -k "$archive" "$work"
bundle="$work/PRISM/PRISM.app"
check unpacked "$( [ -d "$bundle" ] && echo true || echo false)" "$bundle"
check readme-beside-the-app "$( [ -f "$work/PRISM/README.txt" ] && echo true || echo false)" 'README.txt'
for launcher in PRISM prism-demo; do
    check "launcher-$launcher-executable" \
        "$( [ -x "$bundle/Contents/MacOS/$launcher" ] && echo true || echo false)" "Contents/MacOS/$launcher"
done
# jpackage's default jlink options strip the native commands, so the runtime has no bin/java;
# what proves it is there is its release file and the JVM configuration beside the libraries.
check runtime-inside \
    "$( [ -f "$bundle/Contents/runtime/Contents/Home/release" ] \
        && [ -f "$bundle/Contents/runtime/Contents/Home/lib/jvm.cfg" ] && echo true || echo false)" \
    'Contents/runtime/Contents/Home: release and lib/jvm.cfg'
rep runtime INFO "$(grep -E '^(JAVA_VERSION|IMPLEMENTOR)=' "$bundle/Contents/runtime/Contents/Home/release" | tr '\n' ' ')"
plist="$bundle/Contents/Info.plist"
plist_value() { /usr/libexec/PlistBuddy -c "Print :$1" "$plist" 2>/dev/null; }
# Each key with the value it must have (ADR-0020). The product's version comes from the archive's
# name, so the bundle cannot simply agree with itself. The name is prism-... since 1.0.0's assets were
# renamed to match Windows and Linux; PRISM-..., as the 1.0.0 archive was built, is still read.
version="$(basename "$archive" | sed -E 's/^[Pp][Rr][Ii][Ss][Mm]-(.+)-macos-.+\.zip$/\1/')"
bundle_version="$(printf '%s' "$version" | sed -E 's/^0\./1./')"
check plist-CFBundleIdentifier "$(is "$(plist_value CFBundleIdentifier)" 'org.prism.srm')" \
    "$(plist_value CFBundleIdentifier): the team identifier, no personal name"
check plist-CFBundleName "$(is "$(plist_value CFBundleName)" 'PRISM')" "$(plist_value CFBundleName)"
check plist-CFBundleShortVersionString "$(is "$(plist_value CFBundleShortVersionString)" "$version")" \
    "$(plist_value CFBundleShortVersionString): the release the user reads, from $(basename "$archive")"
check plist-CFBundleVersion "$(is "$(plist_value CFBundleVersion)" "$bundle_version")" \
    "$(plist_value CFBundleVersion): the build version, never starting at zero"
check plist-LSMinimumSystemVersion "$(is "$(plist_value LSMinimumSystemVersion)" '11.0')" \
    "$(plist_value LSMinimumSystemVersion): what the binaries of this JDK declare (minos 11.0)"
check plist-NSHighResolutionCapable "$(is "$(plist_value NSHighResolutionCapable)" 'true')" \
    "$(plist_value NSHighResolutionCapable)"
check plist-no-microphone "$( plist_value NSMicrophoneUsageDescription > /dev/null 2>&1 && echo false || echo true)" \
    'PRISM carries no microphone purpose string'
# The icon the Dock and Finder show: the file the bundle names must be PRISM's own, byte for byte,
# not jpackage's default. Apple lets the key leave out the .icns extension.
icon_name="$(plist_value CFBundleIconFile)"
icon_path="$bundle/Contents/Resources/$icon_name"
case "$icon_name" in *.icns) ;; *) icon_path="$icon_path.icns" ;; esac
# The master: beside this script in target/package/verification, or in packaging/icons when run from the source tree.
icon_master="$here/prism.icns"
[ -f "$icon_master" ] || icon_master="$here/../icons/prism.icns"
if [ -n "$icon_name" ] && [ -f "$icon_path" ] && [ -f "$icon_master" ]; then
    check icon-is-prisms "$(is "$(shasum -a 256 "$icon_path" | cut -d' ' -f1)" "$(shasum -a 256 "$icon_master" | cut -d' ' -f1)")" \
        "CFBundleIconFile=$icon_name, compared with the master prism.icns"
else
    check icon-is-prisms false "CFBundleIconFile=${icon_name:-none}; the bundled file or the master prism.icns is missing"
fi

# ----- What a person's double-click really unpacks -----
# Finder's unarchiver does not understand AppleDouble "._name" entries: it writes them out as real
# files. Inside a signed bundle those are resources the seal does not know, so codesign fails and
# macOS refuses the application as damaged. ditto above hides that, because it is the one
# unarchiver that consumes them, so this scenario unpacks with unzip, which behaves as Finder does.
scenario=download
if command -v unzip > /dev/null 2>&1; then
    plain="$work/as-downloaded"
    mkdir -p "$plain"
    (cd "$plain" && unzip -q "$archive")
    plain_bundle="$plain/PRISM/PRISM.app"
    if [ -d "$plain_bundle" ]; then
        strays="$(find "$plain_bundle" -name '._*' | wc -l | tr -d ' ')"
        check no-appledouble-in-the-bundle "$(is "$strays" 0)" \
            "$strays AppleDouble file(s) written into the bundle by an unarchiver that is not ditto"
        codesign --verify --deep --strict "$plain_bundle" 2> "$results/codesign-as-downloaded.txt"
        check signature-survives-a-double-click "$(is "$?" 0)" \
            "$(head -2 "$results/codesign-as-downloaded.txt" | tr '\n' ' ')"
        beside="$(ls "$plain" | tr '\n' ' ')"
        check nothing-beside-the-folder "$(is "$beside" 'PRISM ')" \
            "what the person sees after unpacking: $beside"
    else
        check unpacked-as-downloaded false "no PRISM/PRISM.app after unzip"
    fi
    rm -rf "$plain"
else
    rep signature-survives-a-double-click 'NOT TESTED' 'unzip is not on this machine'
fi

# ----- The signature a user's Gatekeeper will see -----
scenario=signature
codesign_out="$(codesign -dv --verbose=4 "$bundle" 2>&1)"
rep codesign-detail INFO "$(printf '%s' "$codesign_out" | grep -E '^(Identifier|Signature|TeamIdentifier|Format|CDHash)' | tr '\n' ' ')"
codesign --verify --deep --strict "$bundle" 2>"$results/codesign-verify.txt"
check codesign-verify "$(is "$?" 0)" "$(head -2 "$results/codesign-verify.txt" | tr '\n' ' ')"
rep gatekeeper INFO "$(spctl -a -vv -t exec "$bundle" 2>&1 | tr '\n' ' ')"
rep quarantine INFO "$(xattr -p com.apple.quarantine "$bundle" 2>/dev/null || echo 'none on the built bundle; a downloaded archive gets one')"

# ----- What the runtime provides, and SAFE-2 as a result, with no button in between -----
scenario=probe
if [ ! -f "$probe" ]; then
    rep probe 'NOT TESTED' "no probe jar at $probe"
else
    # A test copy of the bundle with one more launcher; never delivered.
    copy="$work/probe-copy"
    /usr/bin/ditto "$bundle" "$copy"
    cp "$copy/Contents/MacOS/prism-demo" "$copy/Contents/MacOS/prism-probe"
    cp "$probe" "$copy/Contents/app/image-probe.jar"
    sed -e 's/^app\.mainclass=.*/app.mainclass=prism.srm.app.ImageProbe/' \
        -e 's|^\[JavaOptions\]|app.classpath=$APPDIR/image-probe.jar\n\n[JavaOptions]\njava-options=-Dstdout.encoding=UTF-8\njava-options=-Xmx64m|' \
        "$copy/Contents/app/prism-demo.cfg" > "$copy/Contents/app/prism-probe.cfg"
    isolated probe
    with_timeout 180 "$copy/Contents/MacOS/prism-probe" check > "$results/probe-stdout.txt" 2> "$results/probe-stderr.txt"
    exit_code=$?
    v() { grep -m1 "^$1=" "$results/probe-stdout.txt" | cut -d= -f2-; }
    check ended "$(is "$exit_code" 0)" "exit=$exit_code last line [$(tail -1 "$results/probe-stdout.txt")]"
    check localedata-module "$(is "$(v module.jdk.localedata)" true)" "$(v modules) modules"
    check turkish-number "$(is "$(v tr.number)" '1.234.567,5')" "$(v tr.number)"
    check turkish-percent "$(matches "$(v tr.percent)" '^%[[:space:]]?25$')" "$(v tr.percent)"
    check turkish-date "$(matches "$(v tr.date)" '^15 Ocak 2026')" "$(v tr.date)"
    check turkish-upper-i "$(is "$(v tr.upper-i)" 'İ')" "$(v tr.upper-i)"
    rep product-formatter INFO "$(v tr.product-bytes)"
    check javafx-toolkit "$(is "$(v javafx.toolkit)" true)" 'Platform.startup returned on the image runtime'
    check logback-service "$(matches "$(v logging.factory)" logback)" "$(v logging.factory)"
    check platform-lists-processes "$( [ "$(v listing.processes)" -gt 0 ] 2>/dev/null && echo true || echo false)" \
        "$(v listing.processes) processes through OSHI and JNA"
    check own-row-found "$(is "$(v listing.own-row)" true)" "pid $(v pid)"
    rep java INFO "$(v java.vendor) $(v java.version) locale=$(v default.locale) oom-signal=$(v oom.signal)"
    rep control-profile INFO "$(v control.profile)"
    # macOS gets no native limit (LIM-7); the signal is not validated (ADR-0015 §7). Both are honest here.
    check oom-signal-unvalidated "$(is "$(v oom.signal)" 'UNVALIDATED')" "$(v oom.signal)"
    for action in CHANGE_PRIORITY SUSPEND END_TASK FORCE_KILL; do
        answer="$(v "safe2.$action")"
        ok=false
        if ! printf '%s' "$answer" | grep -q '^SUCCESS' && printf '%s' "$answer" | grep -q 'own process' \
            && [ "$(v "safe2.$action.alive")" = true ]; then ok=true; fi
        check "safe2-$action-refused" "$ok" "[$answer] alive afterwards=$(v "safe2.$action.alive")"
    done
    answer="$(v safe2.MANAGE)"
    ok=false
    if ! printf '%s' "$answer" | grep -q '^SUCCESS' && printf '%s' "$answer" | grep -q 'own process'; then ok=true; fi
    check safe2-MANAGE-refused "$ok" "[$answer]"
    check runtime-stopped "$(is "$(v runtime.stopped)" true)" 'real runtime shut down in the probe'
fi

# ----- No JDK beside it, one process for one PRISM, a window, and a second launch refused -----
scenario=single-process
isolated single-process
started_at=$(date +%s)
env -u JAVA_HOME PATH=/usr/bin:/bin JAVA_TOOL_OPTIONS="-Duser.home=$PRISM_HOME" \
    "$bundle/Contents/MacOS/PRISM" > "$results/prism-stdout.txt" 2> "$results/prism-stderr.txt" &
pid=$!
for _ in $(seq 1 300); do
    log_of | grep -q 'Process monitoring started' && break
    kill -0 "$pid" 2>/dev/null || break
    sleep 0.2
done
rep start INFO "$(( $(date +%s) - started_at )) s to monitoring, started with JAVA_HOME unset and PATH=/usr/bin:/bin"
check started "$(log_of | grep -q 'PRISM started on Java' && echo true || echo false)" \
    "$(log_of | grep -m1 -o 'PRISM started on Java.*' | cut -c1-120)"
check no-jdk-needed "$(log_of | grep -q 'PRISM started on Java' && echo true || echo false)" \
    'the bundle ran with no JDK on PATH and no JAVA_HOME'
check monitoring "$(log_of | grep -q 'Process monitoring started' && echo true || echo false)" 'process monitoring started'
check detected-macos "$(log_of | grep -q 'Detected system: macOS' && echo true || echo false)" \
    "$(log_of | grep -m1 -o 'Detected system:.*' | cut -c1-100)"
exe="$(ps -o comm= -p "$pid" 2>/dev/null)"
check launcher-runs-the-jvm "$(is "$exe" "$bundle/Contents/MacOS/PRISM")" "pid $pid exe=$exe"
children="$(pgrep -P "$pid" | tr '\n' ' ')"
check no-child-process "$(is "$children" '')" "children: $children"
count="$(image_processes "$bundle" | wc -l | tr -d ' ')"
check one-prism-process "$(is "$count" 1)" "$count process(es) of the image"
# The log folder is the one ADR-0007 names, below the home the launcher was given.
check log-folder "$( [ -d "$PRISM_HOME/Library/Logs/PrismSystemResourceManager" ] && echo true || echo false)" \
    '<home>/Library/Logs/PrismSystemResourceManager'
check settings-folder \
    "$( [ -d "$PRISM_HOME/Library/Application Support/PrismSystemResourceManager" ] && echo true || echo false)" \
    '<home>/Library/Application Support/PrismSystemResourceManager'
# The window really is on the screen (LIFE-7's dialog is a window too, so the PID must be this one).
if [ -f "$windowid" ] && command -v swift > /dev/null 2>&1; then
    windows="$(swift "$windowid" "$pid" 2>/dev/null)"
    check window-on-screen "$( [ -n "$windows" ] && echo true || echo false)" "${windows:-no window of pid $pid}"
else
    rep window-on-screen 'NOT TESTED' 'no window-id.swift or no swift on this machine'
fi
# ADR-0013: a second launch refuses and exits without touching the running one.
second_out="$work/second-launch.txt"
env -u JAVA_HOME PATH=/usr/bin:/bin JAVA_TOOL_OPTIONS="-Duser.home=$PRISM_HOME" \
    "$bundle/Contents/MacOS/PRISM" > "$second_out" 2>&1 &
second=$!
for _ in $(seq 1 150); do
    log_of | grep -q 'PRISM does not start' && break
    kill -0 "$second" 2>/dev/null || break
    sleep 0.2
done
check second-launch-refused "$(log_of | grep -q 'PRISM does not start' && echo true || echo false)" \
    "$(log_of | grep -m1 -o 'PRISM does not start.*' | cut -c1-120)"
check first-still-running "$( kill -0 "$pid" 2>/dev/null && echo true || echo false)" "pid $pid"
kill -TERM "$second" 2>/dev/null
sleep 3
kill -KILL "$second" 2>/dev/null

# SIGTERM bypasses the controlled shutdown by design: the JVM's shutdown hook releases what the
# limiter and OOM Guard hold and nothing else (LIFE-5). It is checked as that, not as LIFE-1.
scenario=sigterm
kill -TERM "$pid"
ended=false
for _ in $(seq 1 100); do
    if ! kill -0 "$pid" 2>/dev/null; then ended=true; break; fi
    sleep 0.2
done
check ended-within-20s "$ended" "SIGTERM to $pid, the shutdown hook path (LIFE-5)"
left="$(image_processes "$bundle" | tr '\n' ' ')"
check nothing-left "$(is "$left" '')" "processes of the image afterwards: $left"
if [ "$ended" != true ]; then kill -KILL "$pid" 2>/dev/null; fi

# ----- The controlled shutdown (LIFE-1) runs when the window is closed -----
# Closing the window is a desktop action this script cannot take. It waits for it: a person closes
# the PRISM window (its red button or Cmd+Q). Not closed in time: NOT TESTED.
scenario=window-close
isolated window-close
"$bundle/Contents/MacOS/PRISM" > "$results/close-stdout.txt" 2> "$results/close-stderr.txt" &
pid=$!
for _ in $(seq 1 300); do
    log_of | grep -q 'Process monitoring started' && break
    kill -0 "$pid" 2>/dev/null || break
    sleep 0.2
done
echo ">>> Close the PRISM window now (its red button or Cmd+Q); waiting up to ${PRISM_VERIFY_CLOSE_WAIT:-180} s."
closed=false
for _ in $(seq 1 $(( ${PRISM_VERIFY_CLOSE_WAIT:-180} * 5 ))); do
    if ! kill -0 "$pid" 2>/dev/null; then closed=true; break; fi
    sleep 0.2
done
if [ "$closed" != true ]; then
    rep controlled 'NOT TESTED' 'the window was not closed in time'
    kill -TERM "$pid" 2>/dev/null
    sleep 5
    kill -KILL "$pid" 2>/dev/null
else
    wait "$pid"
    rep exit-code INFO "exit=$?"
    check controlled "$(log_of | grep -q 'Shutdown complete: monitoring and its executors are stopped.' && echo true || echo false)" \
        "$(log_of | grep -E 'Shutdown (started|complete)' | sed -E 's/^.* - //' | tr '\n' ' ')"
    left="$(image_processes "$bundle" | tr '\n' ' ')"
    check nothing-left "$(is "$left" '')" "processes of the image afterwards: $left"
fi

# ----- The demo launcher -----
scenario=demo
isolated demo
help="$(with_timeout 60 "$bundle/Contents/MacOS/prism-demo" --help 2>&1)"
demo_exit=$?
check help "$( [ "$demo_exit" = 0 ] && printf '%s' "$help" | grep -q -- '--cpu' && echo true || echo false)" \
    "exit=$demo_exit $(printf '%s' "$help" | grep -m1 -- '--cpu' | cut -c1-80)"
left="$(image_processes "$bundle" | tr '\n' ' ')"
check demo-left-nothing "$(is "$left" '')" "processes of the image afterwards: $left"

# ----- Verdict -----
scenario=verdict
fails=$(awk -F'\t' 'NR>1 && $3=="FAIL"' "$tsv" | wc -l | tr -d ' ')
untested=$(awk -F'\t' 'NR>1 && $3=="NOT TESTED"' "$tsv" | wc -l | tr -d ' ')
passes=$(awk -F'\t' 'NR>1 && $3=="PASS"' "$tsv" | wc -l | tr -d ' ')
{
    echo "image: $(basename "$archive")"
    echo "PASS $passes, FAIL $fails, NOT TESTED $untested"
    if [ "$fails" = 0 ] && [ "$untested" = 0 ]; then echo "verdict: ACCEPTED"; else echo "verdict: NOT ACCEPTED"; fi
} | tee "$results/summary.txt"
[ "$fails" = 0 ] && [ "$untested" = 0 ]
