#!/usr/bin/env bash
# Emulator smoke test: install the base APK and check it starts alone, add the modules, launch, draw two strokes and check that ink appears, then open
# the text (with the CAS), maths, plot and pages tools, with a screenshot after each; nothing may crash.
# Ink written over a plot must show (plots lie under the ink).
# Last, the stylus and finger defaults: a stylus stroke draws, a finger dragged over it erases it,
# and a finger tap selects a stroke; tapping a colour then recolours it. On a tablet size: the page panel, the area eraser, dragging a page,
# and focus mode. The customize-toolbar dialog opens from More.
# The home screen (library) at phone and tablet sizes: its header fits (title shown, New notebook not
# cut off), the menu is a drawer on a phone and a sidebar on a tablet, Settings opens from it.
# Last, writing on an imported PDF survives a restart and the PDF export keeps the PDF page under the writing.
# Run from the repository root with an emulator attached (CI: android.yml, job "smoke").
set -Eeuo pipefail
APK=${APK:-app/android/app/build/outputs/apk/debug/app-debug.apk}
# Optional modules (docs/adr/0008-optional-modules.md): a directory of <name>.module split APKs.
MODULES=${MODULES:-}
OUT=smoke-out
mkdir -p "$OUT"
adb install -r "$APK"
# The base APK alone must start: modules are optional.
adb shell am start -W -n app.kahie/.MainActivity --ez noHome true
sleep 5
if ! adb shell pidof app.kahie >/dev/null; then
  echo "the base APK alone does not start"
  adb logcat -d -b crash > "$OUT/crash.txt" || true
  adb logcat -d | grep -E -A25 "FATAL EXCEPTION|E AndroidRuntime" | head -80 || true
  tail -60 "$OUT/crash.txt" || true
  exit 1
fi
echo "base alone: running" | tee "$OUT/modules.txt"
if [[ -n $MODULES ]]; then
  # Add the modules to the installed app as Kahie does (adb takes only .apk names).
  splits=$(mktemp -d); mods=()
  compgen -G "$MODULES/*.module" >/dev/null || { echo "no modules (*.module) in $MODULES"; exit 1; }
  for m in "$MODULES"/*.module; do
    n=$(basename "$m" .module); mods+=("$n"); cp "$m" "$splits/split_$n.apk"
  done
  adb shell am force-stop app.kahie
  adb install-multiple -r -p app.kahie "$splits"/*.apk
  paths=$(adb shell pm path app.kahie); echo "$paths" | tee -a "$OUT/modules.txt"
  for n in "${mods[@]}"; do
    grep -q "split_$n.apk" <<< "$paths" || { echo "module $n is not installed"; exit 1; }
  done
  rm -rf "$splits"
fi
adb shell am force-stop app.kahie
adb logcat -c
adb shell am start -W -n app.kahie/.MainActivity --ez noHome true
sleep 6
# Step trail, printed again at the end of a failure.
step() { echo "step: $*" | tee -a "$OUT/steps.txt"; }
# Crash evidence (Java and native), printed last because the job-log API keeps only the end.
crashlog() {
  adb logcat -d -b all > "$OUT/logcat.txt" || true
  grep -nE "FATAL EXCEPTION|E AndroidRuntime|Fatal signal|Abort message|DEBUG +: +#[0-9]+ pc|backtrace:|has died|am_crash|am_kill|ANR in|lowmemory|lmkd|Killing|kahie" "$OUT/logcat.txt" | grep -vE "ActivityTaskManager: (START|Displayed)|AccessibilityNodeInfoDumper|AppsFilter|AccessibilityNodeInfo" | tail -30 || true
  # Why the process ended, as Android recorded it (reason, status, description).
  adb shell dumpsys activity exit-info app.kahie 2>/dev/null | grep -E "reason=|status=|description=|importance=|pss=|rss=" | head -12 || true
}
adb shell pidof app.kahie >/dev/null || { echo "app is not running right after launch"; crashlog; exit 1; }
adb exec-out screencap -p > "$OUT/before.png"
read -r W H < <(adb shell wm size | sed -E 's/.*: ([0-9]+)x([0-9]+).*/\1 \2/')
x0=$((W / 4)); x1=$((W * 3 / 4)); y0=$((H / 2)); y1=$((H / 2 + H / 10))
adb shell input swipe "$x0" "$y0" "$x1" "$y1" 700
adb shell input swipe "$x0" "$y1" "$x1" "$y0" 700
sleep 2
adb exec-out screencap -p > "$OUT/after.png"
adb logcat -d > "$OUT/logcat.txt"
if grep -E "FATAL EXCEPTION|AndroidRuntime: .*Exception" "$OUT/logcat.txt"; then
  echo "app crashed"; crashlog; exit 1
fi
adb shell pidof app.kahie >/dev/null || { echo "app is not running after drawing two strokes"; crashlog; exit 1; }
python3 app/android/ci/ink_check.py "$OUT/before.png" "$OUT/after.png" "$x0" "$y0" "$x1" "$y1"

# ---- tools ----
# On any failure, print what is needed to diagnose it, last (the job-log API returns only the end).
diag() {
  crashlog
  echo "--- steps so far:"; cat "$OUT/steps.txt" 2>/dev/null || true
  adb shell pidof app.kahie >/dev/null && echo "app is running" || echo "app is NOT running"
  if adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb pull /sdcard/ui.xml "$OUT/ui.xml" >/dev/null 2>&1; then
    echo "visible: $(python3 app/android/ci/ui.py "$OUT/ui.xml" --labels || true)"
  fi
}
trap 'rc=$?; trap - ERR; echo "smoke.sh: command failed at line $LINENO (exit $rc)"; diag; echo "smoke.sh: failed at line $LINENO"' ERR
# uiautomator can fail while the screen is still changing: retry.
dump() {
  local i
  for i in 1 2 3 4; do
    if adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb pull /sdcard/ui.xml "$OUT/ui.xml" >/dev/null 2>&1; then
      return 0
    fi
    sleep 2
  done
  echo "uiautomator dump failed"; return 1
}
# Tap the node labelled $1; the toolbar scrolls, so swipe it both ways until the label shows.
tap() {
  local xy
  for swipe in none left left left left right right right right right; do
    case $swipe in
      left) adb shell input swipe $((W * 4 / 5)) "$BAR_Y" $((W / 5)) "$BAR_Y" 300 ;;
      right) adb shell input swipe $((W / 5)) "$BAR_Y" $((W * 4 / 5)) "$BAR_Y" 300 ;;
    esac
    sleep 1; dump
    if xy=$(python3 app/android/ci/ui.py "$OUT/ui.xml" "$1"); then
      # shellcheck disable=SC2086
      adb shell input tap $xy; return 0
    fi
  done
  cp "$OUT/ui.xml" "$OUT/missing-${1//\//_}.xml"
  echo "UI element not found: $1"
  return 1
}
# Tap a button in the open dialog (no toolbar swipes: touching outside would dismiss the dialog).
press() {
  local xy; dump
  if xy=$(python3 app/android/ci/ui.py "$OUT/ui.xml" "$1"); then
    # shellcheck disable=SC2086
    adb shell input tap $xy
  else
    cp "$OUT/ui.xml" "$OUT/missing-${1//\//_}.xml"
    echo "dialog button not found: $1"; return 1
  fi
}
shot() { sleep "${2:-2}"; adb exec-out screencap -p > "$OUT/$1.png"; }
has() { python3 app/android/ci/ui.py "$OUT/ui.xml" "$1" >/dev/null; }
# The node labelled $1 lies wholly inside a $2 x $3 screen and is at least $4 px wide.
inside() {
  local b; b=$(python3 app/android/ci/ui.py "$OUT/ui.xml" --bounds "$1") || { echo "not shown: $1"; return 1; }
  read -r bx0 by0 bx1 by1 <<< "$b"
  (( bx0 >= 0 && by0 >= 0 && bx1 <= $2 && by1 <= $3 && bx1 - bx0 >= ${4:-1} )) || { echo "$1 is cut off or squeezed: $b on $2x$3"; return 1; }
}
# Simple mode shows Text, Maths and Plot on the tool row (under More too when the row scrolls) and Pages under More;
# Advanced mode has them on the bar. Use the bar when the label is there, else More.
tool() {
  dump
  if python3 app/android/ci/ui.py "$OUT/ui.xml" "$1" >/dev/null; then tap "$1"; else tap "More"; sleep 1; press "$1"; fi
  # Let the More menu (or the tool's hint) close: a tap sent while it closes is swallowed.
  sleep 2
}
dump
BAR_Y=$(python3 app/android/ci/ui.py "$OUT/ui.xml" "Pen" | cut -d' ' -f2) || { echo "toolbar (Pen) not found"; false; }

# Text, and the CAS on its last line (the Compute button exists only in builds with the CAS).
step text; tool "Text"; adb shell input tap $((W / 2)) $((H / 4)); sleep 2
# No brackets: adb's text input reorders them on some images.
adb shell "input text '2^100'"
step "typed 2^100"
if press "Compute"; then
  step "compute pressed"
  # The first computation also starts the maths engine: wait up to 30 s for "= …" to appear.
  for _ in 1 2 3 4 5 6; do
    sleep 5; dump
    cas=$(python3 app/android/ci/ui.py "$OUT/ui.xml" --edit | tr '\n' ' ') || { echo "no text field after Compute (dialog gone: crash?)"; false; }
    [[ $cas == *=* ]] && break
  done
  [[ $cas == *=* ]] || { echo "no result after 30 s"; adb logcat -d | grep -iE "kahie|giac|AndroidRuntime" | tail -40; }
  echo "CAS: $cas" | tee "$OUT/cas.txt"; step "cas read: $cas"
  [[ $cas == *1267650600228229401496703205376* ]] || { echo "CAS gave a wrong answer"; exit 1; }
elif [[ -f $MODULES/cas.module ]]; then
  echo "the Maths tools module is installed but there is no Compute button"; crashlog; exit 1
else
  echo "CAS: not in this build" | tee "$OUT/cas.txt"; step "compute button not found"
fi
shot text-dialog 0; step "text dialog OK"; press "OK"; shot text

# Text with maths: every CAS operation on a polynomial, then keep it and edit it again. Each
# press must leave the app running (a crash with maths in a text box was reported on 2026-12-16).
alive() { adb shell pidof app.kahie >/dev/null || { echo "app died: $1"; crashlog; exit 1; }; }
if [[ $(cat "$OUT/cas.txt") != *"not in this build"* ]]; then
  step "text with maths"; adb shell input tap $((W / 2)) $((H * 3 / 8)); sleep 2
  adb shell "input text 'x^2-5x+6'"; sleep 1
  for op in Solve Factor Expand Simplify "d/dx" "∫ dx" "≈"; do
    if press "$op"; then
      sleep 4; alive "after $op"; dump; step "op $op: $(python3 app/android/ci/ui.py "$OUT/ui.xml" --edit | tr '\n' ' ')"
    else
      step "op $op not visible"
    fi
  done
  press "Compute"; sleep 4; alive "after Compute"
  shot text-maths-dialog 0; press "OK"; sleep 3; alive "after OK on text with maths"
  # Edit it again (the Text tool is still on) and keep it.
  adb shell input tap $((W / 2)) $((H * 3 / 8 + 10)); sleep 3; alive "reopening text with maths"
  dump; step "reopened: $(python3 app/android/ci/ui.py "$OUT/ui.xml" --labels | cut -c1-200)"
  press "OK" || adb shell input keyevent 4
  sleep 3; alive "after keeping text with maths"; shot text-maths
fi

step maths; tool "Maths"; mx=$((W / 2)); my=$((H * 7 / 10)); adb shell input tap "$mx" "$my"; sleep 2
adb shell "input text 'x^2+1'"
# Maths mode's keys: a fraction lands at the cursor with boxes to fill, Next box moves on, a
# Greek letter, a bigger size; the editor must keep its field and keys on screen throughout.
step "maths keys"; adb shell "input text '+'"; press "a/b"; adb shell "input text '1'"; press "Next box"; adb shell "input text 'n'"
press "Greek"
# On a phone π sits below the first rows of keys: scroll the keys up once and look again.
if ! press "π"; then
  if xy=$(python3 app/android/ci/ui.py "$OUT/ui.xml" "α"); then
    read -r ax ay <<< "$xy"; adb shell input swipe "$ax" "$ay" "$ax" $((ay - H / 8)) 400; sleep 1
  fi
  press "π"
fi
press "Bigger"; sleep 1; dump
step "maths source: $(python3 app/android/ci/ui.py "$OUT/ui.xml" --edit | tr '\n' ' ')"
python3 app/android/ci/ui.py "$OUT/ui.xml" "Next box" >/dev/null || { echo "the maths keys went off screen"; false; }
shot maths-editor 0; press "OK"; shot maths 5; alive "after OK on maths"
# The new formula is selected: drag it by its middle, then tap it to edit it again.
step "maths move"; adb shell input swipe $((mx + 20)) $((my + 15)) $((mx + 20 - W / 8)) $((my + 15)) 600; sleep 2; alive "after moving maths"
shot maths-moved 1
adb shell input tap $((mx + 20 - W / 8)) $((my + 15)); sleep 2; dump
if python3 app/android/ci/ui.py "$OUT/ui.xml" "Edit maths (empty to delete)" >/dev/null; then
  step "maths editor reopened: $(python3 app/android/ci/ui.py "$OUT/ui.xml" --edit | tr '\n' ' ')"; press "Cancel"
else
  step "maths editor did not reopen on the moved formula: $(python3 app/android/ci/ui.py "$OUT/ui.xml" --labels | cut -c1-200)"
  adb shell input keyevent 4
fi
sleep 2; alive "after editing maths"

# Plot: the box's top-left is where the tool taps. Then a finger stroke (fingers still draw: no
# stylus yet) over the plot must show: plots are drawn under the ink, so writing on them works.
step plot; tool "Plot"; px0=$((W / 4)); py0=$((H * 4 / 5))
# Let the tool's hint toast (at the bottom, over the box) fade before the first screenshot.
sleep 3; adb exec-out screencap -p > "$OUT/plot-before.png"
adb shell input tap "$px0" "$py0"; sleep 2
adb shell "input text 'x'"; sleep 1
# The dialog resizes above the keyboard, so OK is tappable; log whether the keyboard is up.
adb shell dumpsys input_method | grep -Eo "mInputShown=[a-z]+" | head -1 || true
press "OK"; shot plot 3
# The plot is there if tapping inside its box (Plot tool still on) opens its editor.
adb shell input tap $((px0 + W / 10)) $((py0 + W / 12)); sleep 2; dump
python3 app/android/ci/ui.py "$OUT/ui.xml" "Edit plot" >/dev/null || { echo "the plot did not appear"; false; }
step "plot editor opened"; press "Cancel"; sleep 2
python3 app/android/ci/ink_check.py "$OUT/plot-before.png" "$OUT/plot.png" "$px0" "$py0" $((px0 + W / 3)) $((py0 + W / 4)) || true
step "write on the plot"; tool "Pen"
qx0=$((px0 + W / 20)); qx1=$((px0 + W / 4)); qy0=$((py0 + W / 20)); qy1=$((py0 + W / 5))
adb shell input swipe "$qx0" "$qy0" "$qx1" "$qy1" 700
adb shell input swipe "$qx0" "$qy1" "$qx1" "$qy0" 700
shot plot-ink 2
python3 app/android/ci/ink_check.py "$OUT/plot.png" "$OUT/plot-ink.png" "$qx0" "$qy0" "$qx1" "$qy1" \
  || { echo "ink written over the plot does not show"; false; }

step pages; tool "Pages"; shot pages; adb shell input keyevent 4; sleep 1

# The More sheet (icons, groups) and the paper picker (pattern thumbnails); then a new pattern.
step "more menu"; tap "More"; shot more-menu 2
step "paper picker"; press "Paper"; shot paper-picker 2
press "Seyès (French school)"; sleep 1; shot paper-seyes 2

# Quick colours and the colour picker: pick the pen, tap a quick colour, open the wheel, close it.
step "colour picker"; tap "Pen"; sleep 1; tap "Blue"; sleep 1; tap "Colour picker"; sleep 2; dump
python3 app/android/ci/ui.py "$OUT/ui.xml" "Colour wheel" >/dev/null || { echo "colour picker did not open (Colour wheel)"; false; }
shot colour-picker 0; adb shell input keyevent 4; sleep 2

adb logcat -d > "$OUT/logcat.txt"
if grep -E "FATAL EXCEPTION|AndroidRuntime: .*Exception" "$OUT/logcat.txt"; then
  echo "app crashed while using the tools"; exit 1
fi
adb shell pidof app.kahie >/dev/null || { echo "app is not running"; exit 1; }
echo "smoke: tools OK"

# ---- tile cache (P0-05) ----
# Relaunch with the ink tile cache forced on (it normally starts at 250 strokes), draw, and check
# that ink still shows and nothing crashes. Debug builds only read the extra.
step "tile cache"
adb shell am force-stop app.kahie
adb logcat -c
adb shell am start -W -n app.kahie/.MainActivity --ez noHome true --ei tileCacheMin 0
sleep 6
adb shell pidof app.kahie >/dev/null || { echo "app is not running after relaunch with tiles"; crashlog; exit 1; }
ty0=$((H * 36 / 100)); ty1=$((H * 46 / 100))
adb exec-out screencap -p > "$OUT/tiles-before.png"
adb shell input swipe "$x0" "$ty0" "$x1" "$ty1" 700
adb shell input swipe "$x0" "$ty1" "$x1" "$ty0" 700
sleep 2
adb exec-out screencap -p > "$OUT/tiles-after.png"
python3 app/android/ci/ink_check.py "$OUT/tiles-before.png" "$OUT/tiles-after.png" "$x0" "$ty0" "$x1" "$ty1"
# One more long stroke across the page (a finger draws; two-finger pan and zoom cannot be sent with adb input).
adb shell input swipe "$((W / 2))" "$((H * 3 / 4))" "$((W / 2))" "$((H / 4))" 400
sleep 1
adb logcat -d > "$OUT/logcat.txt"
if grep -E "FATAL EXCEPTION|AndroidRuntime: .*Exception" "$OUT/logcat.txt"; then
  echo "app crashed with the tile cache"; crashlog; exit 1
fi
adb shell pidof app.kahie >/dev/null || { echo "app is not running with the tile cache"; crashlog; exit 1; }
echo "smoke: tile cache OK"

# ---- stylus draws, finger erases (default once a stylus is used) ----
# Until now no stylus has touched this emulator, so fingers drew. A stylus stroke turns the default
# on (and is stored); a finger swiped over that stroke must then erase it.
step "stylus and finger"
sx0=$((W * 6 / 10)); sx1=$((W * 9 / 10)); sy0=$((H * 62 / 100)); sy1=$((H * 67 / 100))
adb exec-out screencap -p > "$OUT/stylus-before.png"
adb shell input stylus swipe "$sx0" "$sy0" "$sx1" "$sy1" 700
adb shell input stylus swipe "$sx0" "$sy1" "$sx1" "$sy0" 700
sleep 2
adb exec-out screencap -p > "$OUT/stylus-after.png"
python3 app/android/ci/ink_check.py "$OUT/stylus-before.png" "$OUT/stylus-after.png" "$sx0" "$sy0" "$sx1" "$sy1"
# Wait past palm rejection's time windows (a finger within 0.5 s of the stylus, or near the writing
# hand within 1 s, is taken for a palm), then erase with a finger.
sleep 2
adb shell input swipe "$sx0" "$(((sy0 + sy1) / 2))" "$sx1" "$(((sy0 + sy1) / 2))" 700
sleep 2
adb exec-out screencap -p > "$OUT/finger-erased.png"
python3 app/android/ci/ink_check.py "$OUT/stylus-after.png" "$OUT/finger-erased.png" "$sx0" "$sy0" "$sx1" "$sy1" --gone
# Touching the page again (a stylus dot and a finger tap away from it) must not bring the erased
# ink back.
adb shell input stylus tap "$((W * 2 / 10))" "$((H * 80 / 100))"
sleep 2
adb shell input tap "$((W * 3 / 10))" "$((H * 84 / 100))"
sleep 2
adb exec-out screencap -p > "$OUT/finger-erased-touched.png"
python3 app/android/ci/ink_check.py "$OUT/stylus-after.png" "$OUT/finger-erased-touched.png" "$sx0" "$sy0" "$sx1" "$sy1" --gone \
  || { echo "erased ink came back after touching the page"; false; }
adb logcat -d > "$OUT/logcat.txt"
if grep -E "FATAL EXCEPTION|AndroidRuntime: .*Exception" "$OUT/logcat.txt"; then
  echo "app crashed with stylus and finger input"; crashlog; exit 1
fi
echo "smoke: stylus draws, finger erases OK"

# ---- a finger tap selects (default once a stylus is used) ----
# A tap (no drag) must not erase: it selects the stroke under the finger and the selection bar
# shows; a tap on an empty part of the page clears the selection again.
step "finger tap selects"
adb shell input stylus swipe "$sx0" "$sy0" "$sx1" "$sy0" 700
sleep 2
adb shell input tap "$(((sx0 + sx1) / 2))" "$sy0"
sleep 2
dump
python3 app/android/ci/ui.py "$OUT/ui.xml" "Selection actions" >/dev/null || { echo "a finger tap on a stroke did not select it"; false; }
adb exec-out screencap -p > "$OUT/finger-selected.png"
echo "smoke: finger tap selects OK"

# ---- a colour tapped while something is selected recolours it ----
# With the stroke still selected, tap the quick colour Red: the stroke turns red and stays selected.
step "recolour selection"
# On a phone the tool row is wider than the screen and scrolls: bring its colours into view by
# swiping the row (not the page) from right to left.
dump
if ! python3 app/android/ci/ui.py "$OUT/ui.xml" "Red" >/dev/null; then
  read -r _ ty < <(python3 app/android/ci/ui.py "$OUT/ui.xml" "Pen")
  adb shell input swipe "$((W * 9 / 10))" "$ty" "$((W / 10))" "$ty" 400
  sleep 1
fi
press "Red"
sleep 2
dump
python3 app/android/ci/ui.py "$OUT/ui.xml" "Selection actions" >/dev/null || { echo "the selection was lost when a colour was tapped"; false; }
adb exec-out screencap -p > "$OUT/recoloured.png"
python3 app/android/ci/color_check.py "$OUT/finger-selected.png" "$OUT/recoloured.png" "$sx0" "$((sy0 - 12))" "$sx1" "$((sy0 + 12))"
echo "smoke: recolour selection OK"
adb shell input tap "$((W * 3 / 4))" "$((H * 72 / 100))"
sleep 2
dump
if python3 app/android/ci/ui.py "$OUT/ui.xml" "Selection actions" >/dev/null; then echo "a finger tap on an empty spot did not clear the selection"; false; fi
echo "smoke: tap on empty spot clears the selection OK"

# ---- home screen, phone size ----
step "home (phone)"
press "Back to notebooks"; sleep 3; dump
has "Open the menu" || { echo "no menu button on the home screen (phone)"; false; }
inside "Home" "$W" "$H" $((W / 3)) || { echo "home title missing or squeezed"; false; }
inside "New notebook" "$W" "$H" || { echo "New notebook button cut off (phone)"; false; }
inside "Library options" "$W" "$H"; inside "Search" "$W" "$H"
if has "Settings"; then echo "the menu shows as a sidebar on a phone"; false; fi
shot home-phone 0
press "Library options"; sleep 2; dump
has "Order of notebooks" || { echo "library options menu did not open"; false; }
shot home-options 0
adb shell input keyevent KEYCODE_BACK; sleep 2
press "Open the menu"; sleep 2; dump
for l in "Back to your notebook" "Trash" "Settings" "Help and feedback"; do has "$l" || { echo "drawer has no $l"; false; }; done
shot home-drawer 0
press "Settings"; sleep 2; dump
has "Pen and touch" || { echo "Settings did not open from the home menu"; false; }
# Settings is a list of sections; a section opens, and Cancel comes back to the list.
press "Toolbar and colours"; sleep 2; dump
has "Left-handed (tools on the right)" || { echo "the Toolbar and colours section did not open"; false; }
press "Cancel"; sleep 2; dump
has "Pen and touch" || { echo "Cancel did not come back to the settings list"; false; }
press "Close"; sleep 2
adb shell input keyevent KEYCODE_BACK; sleep 2; dump
has "Back to notebooks" || { echo "Back did not close the home screen"; false; }
echo "smoke: home (phone) OK"

# ---- page panel (wide screens) ----
# Pretend to be a tablet (800 dp wide) so the page panel docks at the left; hide it with its ‹
# button, check that the edge tab brings it back, and that the choice survives a restart.
step "page panel"
adb shell wm size 1600x2560
adb shell wm density 320
adb shell am force-stop app.kahie
adb shell am start -W -n app.kahie/.MainActivity --ez noHome true
sleep 6
dump
has "Hide pages" || { echo "no page panel (Hide pages) on a wide screen"; false; }
shot panel-shown 0
press "Hide pages"; sleep 2; dump
has "Show pages" || { echo "edge tab (Show pages) missing after hiding the panel"; false; }
if has "Hide pages"; then echo "page panel still shown after Hide pages"; false; fi
shot panel-hidden 0
adb shell am force-stop app.kahie
adb shell am start -W -n app.kahie/.MainActivity --ez noHome true
sleep 6
dump
has "Show pages" || { echo "page panel came back after a restart (choice not remembered)"; false; }
press "Show pages"; sleep 2; dump
has "Hide pages" || { echo "page panel did not come back from the edge tab"; false; }
if has "Show pages"; then echo "edge tab still shown with the panel open"; false; fi

# A blank page (added from the panel) for the eraser and page-order checks. W and H still hold the
# phone size, so these use the tablet's own.
TW=1600; TH=2560
header() { dump; python3 app/android/ci/ui.py "$OUT/ui.xml" --labels | grep -oE "Page [0-9]+ of [0-9]+" | head -1; }
press "Add a page"; sleep 3
hd=$(header) || { echo "no page header in the panel"; false; }
step "added a page: $hd"

# Area eraser: a finger dragged along the right half of a stylus stroke erases only that half;
# the left half stays (the stroke mode would remove the whole stroke).
step "area eraser"
press "Eraser"; sleep 1
press "Stroke" || { echo "eraser mode chips (Stroke) missing"; false; }
press "Area"; sleep 1; press "Pen"; sleep 1
ex0=$((TW * 30 / 100)); exm=$((TW * 60 / 100)); ex1=$((TW * 90 / 100)); ey=$((TH * 45 / 100))
adb exec-out screencap -p > "$OUT/area-before.png"
adb shell input stylus swipe "$ex0" "$ey" "$ex1" "$ey" 900
sleep 3
adb exec-out screencap -p > "$OUT/area-ink.png"
python3 app/android/ci/ink_check.py "$OUT/area-before.png" "$OUT/area-ink.png" "$ex0" $((ey - 20)) "$ex1" $((ey + 20))
adb shell input swipe $((exm - TW / 40)) "$ey" $((ex1 + TW / 40)) "$ey" 900
sleep 2
adb exec-out screencap -p > "$OUT/area-erased.png"
python3 app/android/ci/ink_check.py "$OUT/area-ink.png" "$OUT/area-erased.png" $((exm + TW / 20)) $((ey - 20)) "$ex1" $((ey + 20)) --gone \
  || { echo "the area eraser did not erase under the finger"; false; }
python3 app/android/ci/ink_check.py "$OUT/area-before.png" "$OUT/area-erased.png" "$ex0" $((ey - 20)) $((exm - TW / 10)) $((ey + 20)) \
  || { echo "the area eraser removed the whole stroke"; false; }
# Back to whole strokes, which the focus-mode check below expects.
press "Eraser"; sleep 1; press "Stroke"; sleep 1; press "Pen"; sleep 1
echo "smoke: area eraser OK"

# Drag the first page's thumbnail below the last one: the page shown keeps its place in the
# header ("Page k of n" moves down by one, or to the end when it was the first).
step "drag a page"
read -r k n < <(echo "$hd" | sed -E 's/Page ([0-9]+) of ([0-9]+)/\1 \2/')
dump
read -r fx fy < <(python3 app/android/ci/ui.py "$OUT/ui.xml" "Page 1") || { echo "no thumbnail for page 1"; false; }
read -r lx ly < <(python3 app/android/ci/ui.py "$OUT/ui.xml" "Page $n") || { echo "no thumbnail for page $n"; false; }
adb shell input draganddrop "$fx" "$fy" "$lx" $((ly + 80)) 1500
sleep 3
if [[ $k == 1 ]]; then want=$n; else want=$((k - 1)); fi
got=$(header) || true
step "after drag: $got (want Page $want of $n)"
[[ $got == "Page $want of $n" ]] || { shot page-drag 0; echo "dragging a page did not move it ($got, want Page $want of $n)"; false; }
shot page-drag 0
echo "smoke: page drag OK"

# The customize-toolbar dialog opens from More (its last groups fit on a tall screen) and closes.
step "customize toolbar"; press "More"; sleep 2; press "Customize toolbar"; sleep 2; dump
has "Hide Pen from the bar" || { echo "customize toolbar dialog did not open"; false; }
shot customize 0; press "Cancel"; sleep 2
# The quick toolbox repeats the bar's tools, so it is off by default; its customize dialog opens from More and closes.
step "quick toolbox"; dump
has "Quick toolbox: drag to move, tap to fold" && { echo "quick toolbox is on the page by default"; false; }
# It is set up from Customize toolbar, so all of the toolbar's customizing is in one place.
press "More"; sleep 2; press "Customize toolbar"; sleep 2; press "Customize quick toolbox"; sleep 2; dump
has "Suggest the tools I use most" || { echo "customize quick toolbox dialog did not open"; false; }
press "Cancel"; sleep 2
echo "smoke: quick toolbox OK"

# Home screen on the tablet: the menu is a sidebar, a folder made there shows in it and opens.
step "home (tablet)"
dump
if has "Back to notebooks"; then press "Back to notebooks"; else press "Notebooks"; fi
sleep 3; dump
has "Settings" || { echo "no sidebar (Settings) on the tablet home screen"; false; }
if has "Open the menu"; then echo "tablet home screen shows the phone menu button"; false; fi
inside "New notebook" "$TW" "$TH" || { echo "New notebook button cut off (tablet)"; false; }
inside "Home" "$TW" "$TH" 150
shot home-tablet 0
press "New folder"; sleep 2
adb shell input text "Maths"; sleep 1; press "OK"; sleep 2; dump
read -r mx my < <(python3 app/android/ci/ui.py "$OUT/ui.xml" --prefix "Maths,") || { echo "new folder not in the sidebar"; false; }
adb shell input tap "$mx" "$my"; sleep 2; dump
has "Nothing here yet. Create a notebook or a folder." || { echo "the folder did not open from the sidebar"; false; }
shot home-tablet-folder 0
# Turned to landscape with the screen open: still a sidebar, still nothing cut off.
adb shell wm size 2560x1600; sleep 4; dump
has "Settings" || { echo "sidebar gone after turning the tablet"; false; }
inside "New notebook" 2560 1600 || { echo "New notebook button cut off (tablet landscape)"; false; }
shot home-tablet-landscape 0
adb shell wm size 1600x2560; sleep 3
adb shell input keyevent KEYCODE_BACK; sleep 2
adb shell input keyevent KEYCODE_BACK; sleep 3; dump
has "More" && has "Back to notebooks" || { echo "Back did not return to the notebook (tablet)"; false; }
echo "smoke: home (tablet) OK"
adb logcat -d > "$OUT/logcat.txt"
if grep -E "FATAL EXCEPTION|AndroidRuntime: .*Exception" "$OUT/logcat.txt"; then
  echo "app crashed with the page panel"; crashlog; exit 1
fi
adb shell wm size reset
adb shell wm density reset
echo "smoke: page panel OK"

# ---- focus mode ----
# One button hides the bars and leaves a small pill of tools; its last button brings them back.
step "focus mode"
sleep 4; dump
press "Focus mode"; sleep 2; dump
has "Show toolbar" || { echo "no focus pill (Show toolbar) after Focus mode"; false; }
if has "More"; then echo "toolbar still shown in focus mode"; false; fi
shot focus 0
# In focus mode the pen and finger settings still hold: a stylus stroke draws, a finger over it erases.
fx0=$((W * 4 / 10)); fx1=$((W * 8 / 10)); fy0=$((H * 50 / 100)); fy1=$((H * 55 / 100))
adb exec-out screencap -p > "$OUT/focus-before.png"
adb shell input stylus swipe "$fx0" "$fy0" "$fx1" "$fy1" 700
adb shell input stylus swipe "$fx0" "$fy1" "$fx1" "$fy0" 700
sleep 2
adb exec-out screencap -p > "$OUT/focus-ink.png"
python3 app/android/ci/ink_check.py "$OUT/focus-before.png" "$OUT/focus-ink.png" "$fx0" "$fy0" "$fx1" "$fy1"
sleep 2
adb shell input swipe "$fx0" "$(((fy0 + fy1) / 2))" "$fx1" "$(((fy0 + fy1) / 2))" 700
sleep 2
adb exec-out screencap -p > "$OUT/focus-erased.png"
python3 app/android/ci/ink_check.py "$OUT/focus-ink.png" "$OUT/focus-erased.png" "$fx0" "$fy0" "$fx1" "$fy1" --gone
press "Show toolbar"; sleep 2; dump
has "More" || { echo "toolbar did not come back from focus mode"; false; }
adb logcat -d > "$OUT/logcat.txt"
if grep -E "FATAL EXCEPTION|AndroidRuntime: .*Exception" "$OUT/logcat.txt"; then
  echo "app crashed in focus mode"; crashlog; exit 1
fi
echo "smoke: focus mode OK"

# ---- write on an imported PDF ----
# The PDF tutorial's sample worksheet is imported after the page shown (the system file picker of
# Import a PDF cannot be driven reliably with adb). A stylus stroke shows on top of the PDF page and
# is still there after a restart; Send as PDF keeps the PDF page itself under the writing (the app
# logs "kept as the original PDF"; it logs "pages as pictures instead" when it falls back).
step "write on a PDF"
# Press $1 in the open menu, scrolling it up when it is below the screen's edge.
menu_press() {
  local i
  for i in 1 2 3 4; do
    if press "$1" >/dev/null 2>&1; then return 0; fi
    adb shell input swipe $((W / 2)) $((H * 85 / 100)) $((W / 2)) $((H * 45 / 100)) 400; sleep 1
  done
  echo "menu item not found: $1"; return 1
}
adb logcat -c
tap "More"; sleep 2
menu_press "Help and feedback"; sleep 2
press "Tutorials"; sleep 2
press "Annotate a PDF"; sleep 2
press "Sample worksheet"; sleep 6
press "Stop" || true; sleep 2
adb shell pidof app.kahie >/dev/null || { echo "app is not running after importing a PDF"; crashlog; exit 1; }
px0=$((W * 2 / 10)); px1=$((W * 8 / 10)); py0=$((H * 40 / 100)); py1=$((H * 46 / 100))
adb exec-out screencap -p > "$OUT/pdf-before.png"
adb shell input stylus swipe "$px0" "$py0" "$px1" "$py1" 700
adb shell input stylus swipe "$px0" "$py1" "$px1" "$py0" 700
sleep 3
adb exec-out screencap -p > "$OUT/pdf-ink.png"
python3 app/android/ci/ink_check.py "$OUT/pdf-before.png" "$OUT/pdf-ink.png" "$px0" "$py0" "$px1" "$py1" \
  || { echo "ink did not show on the PDF page"; false; }
# Restart (the page is saved on pause): the writing is still on the PDF page.
adb shell input keyevent 3; sleep 2
adb shell am force-stop app.kahie
adb shell am start -W -n app.kahie/.MainActivity --ez noHome true
sleep 6
adb exec-out screencap -p > "$OUT/pdf-restarted.png"
python3 app/android/ci/ink_check.py "$OUT/pdf-before.png" "$OUT/pdf-restarted.png" "$px0" "$py0" "$px1" "$py1" \
  || { echo "the writing on the PDF page was gone after a restart"; false; }
# The home screen's New notebook button offers a notebook from a PDF, and More → Share and export
# offers Send as PDF.
press "Back to notebooks"; sleep 3
press "New notebook"; sleep 2; dump
has "From a PDF" || { echo "no From a PDF under New notebook"; python3 app/android/ci/ui.py "$OUT/ui.xml" --labels; false; }
adb shell input keyevent 4; sleep 2
adb shell input keyevent 4; sleep 3; dump
has "More" || { echo "Back did not return to the notebook from the home screen"; false; }
tap "More"; sleep 2
menu_press "Share and export"; sleep 2
menu_press "Send as PDF…"; sleep 8
adb shell input keyevent 4; sleep 2
adb logcat -d > "$OUT/logcat.txt"
grep -E "PDF export: [1-9][0-9]* of [0-9]+ pages kept as the original PDF" "$OUT/logcat.txt" \
  || { grep -E "PDF export" "$OUT/logcat.txt" || true; echo "the PDF export did not keep the PDF page"; false; }
if grep -E "FATAL EXCEPTION|AndroidRuntime: .*Exception" "$OUT/logcat.txt"; then
  echo "app crashed with a PDF"; crashlog; exit 1
fi
echo "smoke: write on a PDF OK"
