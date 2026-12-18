# TapDroid

Android macro platform: build step-by-step macros and run them from a floating button.
Taps, gestures, screen capture and text recognition run through [Shizuku](https://shizuku.rikka.app/),
so no root is needed and your own touches keep working while a macro runs.

## Features

- **Touch:** tap, long press, swipe, and recorded multi-finger gestures played back at any origin
- **Screen:** wait for / if an image (OpenCV template match), wait for / if text (on-device OCR),
  read text into a variable, capture your next tap
- **Logic:** repeat, if/else, labels and go to, break, stop, collapsible groups
- **Variables:** local `$name` and global `$$name` values (numbers, text, points, lists, dicts) with a
  formula engine, e.g. `$dict[3] + 2 * $$globalVar`, plus text templates like `Found {$n}`
- **Text:** paste, type or set field text, compare text similarity (0 to 1)
- **System:** launch apps, Back/Home/Recents, notifications, vibration
- **Virtual display:** run an app on a hidden second screen in a floating window; while it's running (even minimized
  or hidden) macros run in it, so they keep tapping there while you use the phone normally
- Editor with copy/cut/paste, multi-select grouping and on-screen point/area picking

## Requirements

- Android 11+ (arm64)
- Shizuku running, with TapDroid granted access
- "Display over other apps" for the floating button; notifications for capture prompts
- Optional: the "TapDroid text fill" accessibility service for the Set field text mode

## Install and updates

Download the latest `TapDroid-<version>.apk` from [Releases](../../releases).
The app checks releases on its own (Settings > Updates) and installs new versions in place.

## Building

```
./gradlew assembleDebug        # debug APK
./gradlew testDebugUnitTest    # unit tests
```

Release builds are signed with the key described by either environment variables
(`TAPDROID_KEYSTORE`, `TAPDROID_KEYSTORE_PASSWORD`, `TAPDROID_KEY_ALIAS`, `TAPDROID_KEY_PASSWORD`)
or a local, uncommitted `keystore.properties`:

```
storeFile=keystore/tapdroid.jks
storePassword=...
keyAlias=tapdroid
keyPassword=...
```

Without either, `assembleRelease` falls back to the debug key.

## Releasing

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts` and add a `## [x.y.z]` section to `CHANGELOG.md`.
2. Push to `main`. The **Release** workflow sees the new version, runs the tests, signs the APK, publishes it with the
   changelog section as release notes and creates the `vX.Y.Z` tag. (Pushing a `vX.Y.Z` tag yourself works too.)
   Versions with a `-` (e.g. `1.0.0-beta`) become pre-releases, which the in-app updater skips.

Repository secrets the workflow needs: `TAPDROID_KEYSTORE_BASE64` (base64 of the .jks),
`TAPDROID_KEYSTORE_PASSWORD`, `TAPDROID_KEY_ALIAS`, `TAPDROID_KEY_PASSWORD`.

Older version tags are listed in `.github/tags.txt`; the **Sync tags** workflow creates any that are missing.

## History

Versions 0.1.0 to 0.5.1 were developed as **Tapline** (`com.tapline`); see [CHANGELOG.md](CHANGELOG.md).
