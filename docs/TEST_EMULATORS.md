# The emulators for the device tests

The device tests (`./gradlew connectedAndroidTest`, 400 and more tests) run on three versions of Android before every push: 8, 11 and 17.
This page says exactly which emulator each one is, so that a second machine tests the same thing.

## The three emulators

All three use the same device: the "Pixel 6" profile of Android Studio.

| | Android 8 | Android 11 | Android 17 |
|---|---|---|---|
| API level | 26 | 30 | 37.0 |
| System image | Default Android System Image (AOSP, without Google APIs) | Default Android System Image (AOSP, without Google APIs) | Google APIs, 16 KB page size |
| SDK package | `system-images;android-26;default;x86_64` | `system-images;android-30;default;x86_64` | `system-images;android-37.0;google_apis_ps16k;x86_64` |
| Revision of the image | 1 | 10 | 4 |
| Architecture | x86_64 | x86_64 | x86_64 |
| Play Store | no | no | no |
| Why this version | The oldest that the app supports (min SDK 26) | The version of CI, and old enough for the limit of 999 SQL variables (`LargeFeedTest`) | The newest, and the one of the owner's phone |

Device settings, the same for all three:

| Setting | Value |
|---|---|
| Device profile | Pixel 6 (`pixel_6`) |
| Screen | 1080 x 2400 pixels |
| Density | 420 dpi, which makes 411 x 914 dp |
| Orientation | Portrait |
| RAM | 2 GB |
| VM heap | 228 MB |
| Internal storage | 10 GB |
| SD card | 512 MB |
| CPU cores | 4 |
| Hardware keyboard | no |
| Graphics | automatic |
| Text size, animations | Android's defaults (text 100%, animations on) |

The emulator itself is version 37.3.10 here.

**Android 17: which image.** The first machine uses API 37.0 with the image "Google APIs, 16 KB page size" (`google_apis_ps16k`). A second
machine that uses API 37.0 "Google APIs" (`google_apis`, 4 KB pages) has the same Android and the same Google APIs; the difference is the
page size of memory. The app has no native code of its own, so its tests should not notice. If a test passes on one and fails on the
other, say which image it was.

**Android 8 and 11: no Google APIs.** These two are plain AOSP images. The play build runs on them, and its Cast button simply finds no
Google Play services.

## How they are started

Each emulator starts fresh for every run and keeps nothing afterwards:

```
emulator -avd <name> -port <port> -read-only -no-snapshot-save -no-boot-anim -no-audio -no-window
```

- `-read-only` matters: `connectedAndroidTest` uninstalls the app and its data, and the tests change the settings of the device.
- Wait for `sys.boot_completed`, then `adb shell wm density reset` and unlock the screen (`adb shell input keyevent 82`).
- Before a run: day theme, text size 100%, portrait (`cmd uimode night no`, `settings put system font_scale 1.0`,
  `settings put system user_rotation 0`).

To make one from the command line (replace the package and the name):

```
sdkmanager "system-images;android-30;default;x86_64"
avdmanager create avd -n wp30 -k "system-images;android-30;default;x86_64" -d pixel_6
```

Then set `hw.ramSize=2G`, `vm.heapSize=228M`, `disk.dataPartition.size=10G` and `hw.cpu.ncore=4` in the `config.ini` of the emulator.

## The fourth: CI's emulator

GitHub's CI runs the same tests on one more emulator, on every push:

| Setting | Value |
|---|---|
| API level | 30 |
| System image | Google APIs |
| Architecture | x86_64 |
| Screen | 320 x 640 pixels at 160 dpi, which makes 320 x 640 dp |
| Animations | off |

Its screen is much smaller than a Pixel 6. A screen test that passes on the three emulators above can fail there, because a text is
below the fold or a row needs more lines. So before a push the Android 11 emulator runs the whole suite once at CI's size:

```
adb shell wm size 320x640
adb shell wm density 160
```

and afterwards `adb shell wm size reset` and `adb shell wm density reset`.

## What differs between them, and matters to tests

- **A metered connection.** `CarTest` makes the Wi-Fi of the emulator metered through the shell
  (`cmd netpolicy set metered-network AndroidWifi true`). Only on Android 17 do apps then see a metered connection; on Android 8 and 11 the
  test for a stream that may not play skips itself.
- **Android 8: the text-to-speech app** (`com.svox.pico`) sometimes crashes and its dialog takes the focus from a test. That is no fault of
  the app: close the dialog and run the class again.
- **Android 17** can show "System UI isn't responding" right after it starts. Wait or dismiss it before a run.
- **A busy machine.** Running Gradle (lint, release builds) while the three emulators test slows them down. The tests must hold then too;
  one that does not has a fault in it, as `StopWhenClosedDeviceTest` had.
