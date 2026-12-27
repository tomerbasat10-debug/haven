---
name: haven-verify
description: Use after every UI, navigation, focus, animation, text, language or performance change to Haven (app.haven.tv), and before saying that such a change works, is fixed or is done. Builds and installs the debug APK, drives the running app with the TV remote, checks focus after each press, Hebrew, Back, logs and performance.
---

# Haven: verify on a running app

Run every command from the repo root (Git Bash). Work through a to g in order, then report as in h.
A step that failed or was skipped is reported as such, never as working.

## Setup

- **Device:** `adb devices`. None: ask Tomer which emulator to start (`couchtv` or `googletv`), or for the TV's address.
- Never wipe the emulator, clear app data or uninstall. If an install is refused (signature), stop and ask.
- One tool per device: never run Maestro and agent-device at the same time. Never run `uiautomator dump` meanwhile
  either: it crashes with "UiAutomationService already registered", which is not a Haven crash.
- Set these in **each** Bash call (shell state is not kept), with the right serial:

```bash
SERIAL=emulator-5582
S="--platform android --target tv --serial $SERIAL --session haven"
V=.claude/skills/haven-verify
O="$(cygpath -m "${TMPDIR:-/tmp}")/haven-verify"; mkdir -p "$O"
press() { agent-device tv-remote press "$1" $S >/dev/null && sleep 0.8 && agent-device snapshot --json $S > "$O/snap.json" && echo "$1 -> $(node $V/focus.mjs "$O/snap.json")"; }
```

## a. Build, install, launch

```bash
export JAVA_HOME="C:\\Program Files\\Microsoft\\jdk-21.0.13.21-hotspot"
./gradlew.bat --no-daemon testDebugUnitTest assembleDebug
APK=app/build/outputs/apk/debug/app-debug.apk
agent-device install app.haven.tv $APK $S
sha256sum $APK; adb -s $SERIAL shell 'sha256sum $(pm path app.haven.tv | sed s/package://)'   # must be equal: the version never changes
adb -s $SERIAL shell "date '+%m-%d %H:%M:%S.000'" | tee "$O/since"                              # for step e
agent-device open app.haven.tv --activity app.haven.tv/.MainActivity --relaunch $S
```

- `--activity` is needed: LeakCanary adds a second launcher icon to debug builds.
- First launch after a fresh install asks for the TV listings permission: `press select` on "Allow".
- The debug build installs over a release build only if both have the same key. On the TV box, ask before replacing it.

## b. Move with the remote only

`press up|down|left|right|select|back`. Never `press @ref`, `click`, coordinates, swipe, or `adb shell input`.
The remote's gear key is `press android-keycode:176`. Long OK: `agent-device tv-remote longpress select $S`.

- After 5 minutes without a key the screensaver is on, and the first key only wakes the home.
- Do not test the Home button here: UI automation can suspend the Home button watch (`FireWatch`). Use the real remote.

## c. Check the focus after every press

`press` prints it. Compare with what you expected **before** the next press; "nothing moved" is a finding too.

The Dock, top bar, settings and More apps are each one focusable view that paints its own highlight, so the
`[focused]` mark in a normal snapshot names only the container. `focus.mjs` reads the highlighted child:

| Screen (file in `app/src/main/java/app/haven/tv/home/`) | How to open | Focus from `focus.mjs` |
|---|---|---|
| Dock (`DockView`): apps, Settings, More apps | start screen | name |
| Top bar (`TopBarView`): people, quick buttons | Up from the Dock | quick buttons: name. People: **screenshot** |
| Settings (`SettingsPanel`, pages in `SettingsModel`) | gear, OK | page and row, also in Hebrew |
| More apps (`AppGridView`) | last Dock tile, OK | name and place ("Kids, tile 3 of 11") |
| Sleep timer (`HomeView.SleepMenu`), app menu (`AppMenu`, long OK on an app) | OK on the moon | **screenshot** |
| Keep watching (`ShelfRowView`), cards (`CardsView`) | Up from the Dock, when there is content | **screenshot** |

`how=unknown` means look: `agent-device screenshot "$O/now.png" $S`, then Read the picture. Never guess.
The sizes in `focus.mjs` are for 1080p. If a change alters the focus scale, check it against a screenshot first.

## d. Animation, blur, colour: video, then frames

```bash
agent-device record start "$O/clip.mp4" --hide-touches $S
press right; press left                       # the change being checked
agent-device record stop $S
rm -f "$O"/f-*.png; ffmpeg -v error -i "$O/clip.mp4" -vf "fps=15,scale=640:-1,tile=4x4" "$O/f-%02d.png"
```

Read the sheets. Look for jumps, flashes, cut edges, wrong colours, unreadable text. For one detail, take full size
frames: `ffmpeg -ss 1.2 -i "$O/clip.mp4" -frames:v 5 "$O/full-%d.png"`. Tomer decides on taste: show him the pictures.

## e. Logs

`agent-device logs` fails on Windows (0.22.15: `EPERM: operation not permitted, fsync`), so read them with adb:

```bash
T="$(tr -d '\r' < "$O/since")"
adb -s $SERIAL logcat -d -b crash -T "$T"                                          # expected: nothing about app.haven.tv
adb -s $SERIAL logcat -d -T "$T" | grep -E 'ANR in app.haven.tv|Process: app.haven.tv|APPLICATION LEAKS'
adb -s $SERIAL logcat -d -T "$T" --pid=$(adb -s $SERIAL shell pidof app.haven.tv | tr -d '\r') '*:W'
```

"0 APPLICATION LEAKS" is fine. Haven's own tag is `haven`. Codec2 and OpenGLRenderer warnings come from the emulator. A new pid without a relaunch is a crash.

## f. Performance

```bash
node $V/perf.mjs $SERIAL "what changed"
```

Nothing else may run on the device, and no recording. It takes cold start (median of 5), `perf memory sample` at rest and
`perf frames` over 16 Dock moves, saves to `../perf/haven-verify/`, and prints the previous run beside it.

- Emulator numbers are **not** TV box numbers, and debug is not release (no R8, LeakCanary inside). Compare like with like.
- Numbers move between runs. For a change that matters, run it 3 times before calling it better or worse.
- Worse: use the `android-profiler` skill (jank, startup) or `bitmap-memory-analyzer` (memory).

## g. Hebrew and Back, on every screen touched

```bash
adb -s $SERIAL shell cmd locale set-app-locales app.haven.tv --locales he      # app settings stay as they are
# walk the same screens again with press, one screenshot per screen
adb -s $SERIAL shell cmd locale set-app-locales app.haven.tv --locales '""'    # always put it back
```

This works only while Haven's own Language setting is not chosen, and on Android 13 or newer. Check: text not cut, right
aligned, icons and arrows on the correct side, Left and Right as expected.

**Back** from every screen touched returns one step, to the item it was opened from, and on the Dock does nothing: Haven
must never close.

## h. Report, in Hebrew

End with `agent-device close $S`. Say "done" only with evidence:

- **נבדק:** each screen and press, the focus that was read, the result, and pictures
- **ביצועים:** before and after, emulator or TV box, debug or release
- **לא נבדק:** everything skipped or not possible (for example the real TV box, the Home button)
- **מותקן:** version, commit, and device

Do not commit or push unless Tomer asked for it.
