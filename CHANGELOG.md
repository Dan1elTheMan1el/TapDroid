# Changelog

Versions up to 0.5.1 were released as **Tapline** (package `com.tapline`).

## 0.10.4
- Timeouts can go to a label: Wait for, Capture tap and Set field text (retry) now offer Stop macro, Continue or Go to label.

## 0.10.3
- Set field text can retry: try every x ms, give up after a time limit, then stop the macro or continue.
- Fix: a stopped macro could still start its next tap, and a tap, swipe or gesture cut short could leave the finger pressed down.
- Fix: starting a macro right after stopping one no longer lets the two runs overlap.

## 0.10.2
- Fix: if the Shizuku helper process was restarted (for example killed by Android while idle), the virtual display died with it but TapDroid kept sending taps to it, so taps silently stopped working. TapDroid now notices (helper restart or display removed), closes the display cleanly and tells you.
- A run aimed at a virtual display that's gone now stops with a clear error instead of tapping nothing.
- Reconnecting to the Shizuku helper can no longer get stuck after a bind that never answered.
- Action log: every tap, swipe and gesture says whether it went to the main screen or the virtual display, and why Android refused an event if it did.

## 0.10.1
- The Running page scrolls as a whole; the live log has a fixed height instead of being squeezed by the cards above it.

## 0.10.0
- Action blocks: reusable sets of steps with named inputs, their own local variables, and any number of outputs (or none). Make them under Macros > Action blocks.
- New "Run block" step (Add step > Action blocks): fill in each input with a value, formula or text, and choose which variable each output goes to.
- New "Return" step leaves a block early.
- Exporting a macro also exports the blocks it uses; importing keeps the links to them.

## 0.9.0
- The app now has two pages: Macros (your list) and Running (virtual display, run controls and a live action log).
- Run, pause and stop macros from the Running page; the floating button follows along.
- While the floating window is hidden or minimized, the Running page shows a live, touchable preview of the virtual display.
- The window header's red button is gone: yellow hides the window, either to a bubble or completely (Settings > Virtual display).
- Notification fixes: the service notification no longer gets stuck after everything is closed, shows Pause/Resume/Stop only while a macro runs, and "Close all" closes the virtual display too. Leftover "tap to capture" prompts are cleared.

## 0.8.4
- The floating window has a small bar underneath showing the running step; the header keeps just the buttons.

## 0.8.3
- Opening the window's app full screen (green button) no longer stops a running macro: it carries on on the main screen.
- Capture tap now shows a "Tap to capture" layer in the floating window while it waits.

## [0.8.2]
- Window header scales with the window (icons shrink, step text hides when narrow); minimum width is now 60dp
- Ghost button: makes the window see-through and lets taps pass to the app underneath; header stays usable.
  Opacity in Settings > Virtual display (up to 80%, Android's limit for pass-through)
- Taps sent to the virtual display (yours or a macro's) no longer take focus from the main screen on Android 14+,
  so typing elsewhere keeps its keyboard

## [0.8.1]
- Virtual display: short pause after each image/text match (default 200 ms, Settings > Virtual display). Checks there take
  ~30 ms versus ~250 ms for a main-screen screenshot, so macros were tapping buttons that were still animating in
- "Must stay visible for (ms)" on Wait for image/text and If image/text: the match must hold still that long before it counts
- Action log notes settle pauses, stability confirmations and matches that disappear

## [0.8.0]
- Action log (home menu, or the info icon in the editor): every step, tap, swipe, gesture, key, wait and screen check of
  the last 10 runs with millisecond timestamps, the gap since the previous entry, and which screen the run targeted
- Touches report actual vs requested hold/duration, how many events were sent, and any Android refused
- Failed image searches report their best score and where it was; failed text searches report what OCR read
- Copy or share a run's log as text

## [0.7.3]
- Macros run on the virtual display whenever it's running, including while its window is minimized or hidden;
  only a stopped display sends them to the main screen

## [0.7.2]
- Fix: waits and hold times were skipped on the virtual display while its window was showing. Preview drawing no longer
  blocks the display's frames, and presses there wait until the app has handled them
- No more per-macro "Runs on" setting: a macro started while the virtual display window is floating runs in it,
  otherwise on the main screen (picking points and recording follow the same rule)
- Window header follows macOS: red hides the window (app keeps running), yellow minimizes to the bubble,
  green opens the app normally on the main screen
- Stopping the virtual display moves its app to the main screen instead of closing it
- App picker shows app icons; "Restart the app" is off by default

## [0.7.1]
- Virtual display window: macOS-style header with red (stop), yellow (minimize) and green (hide) lights, Back icon; no app name
- Drag anywhere on the header, buttons included, to move the window
- When the floating button's macro runs on the virtual display and the window is showing, play/pause (long-press to stop)
  and the current step move into the window header, and the floating button hides

## [0.7.0]
- Virtual display: run an app on a hidden second screen (created through Shizuku) while you keep using the phone
- Floating window with live picture; touch it to use the app; Back, minimize to a bubble, hide, resize, stop
- Macros get a "Runs on" setting: Main screen or Virtual display. On the virtual display, taps, gestures, keys,
  paste/type, image/text checks, Read text, Capture tap and Launch app all target it
- Pick on screen and gesture recording use the virtual display's picture and window for those macros
- Switch to let every app open on a secondary display (force resizable activities)

## [0.6.1]
- Export macros (all, a selection, or one from its menu) to a .zip with their captured images and, optionally, global variables
- Import macros from TapDroid or Tapline (0.5.2+) exports; nothing existing is overwritten

## [0.6.0]
- Renamed to TapDroid; new package `com.danielthemaniel.tapdroid` (installs alongside Tapline)
- Built-in update checker: checks GitHub releases, shows release notes, downloads and installs the new APK
- Releases are built and signed by GitHub Actions

## [0.5.1]
- Repeat and If blocks collapse like groups
- Copy, cut and paste steps (with their children); the clipboard works across macros

## [0.5.0]
- Compare text step (0 to 1 similarity) and `similar(a, b)` in formulas
- Capture tap step: wait for your next tap and save its position

## [0.4.1]
- Area coordinates and regex group fields accept formulas

## [0.4.0]
- Areas get X / Y / width / height fields; image steps no longer open the screenshot picker automatically
- Read text step: OCR an area once into a variable

## [0.3.1]
- Paste text: "Set field text" mode via an accessibility service

## [0.3.0]
- Action groups: long-press to select neighbouring steps, then name and collapse them
- Paste text step (paste, type, copy only)

## [0.2.0]
- Labels and Go to label
- Local (`$name`) and global (`$$name`) variables, variables screens, Variable step
- Formula engine and f(x) button on step fields; save OCR text to variables; If / Wait until on formulas

## [0.1.0]
- First version: floating button, Shizuku input injection and screen capture, gestures, image and text waits, repeats and ifs
