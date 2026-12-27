# Haven

Haven is a home screen for Android TV and Google TV boxes. It is small and quick: your apps in a Dock, Keep
watching from the apps you use, the time and the weather, Shabbat times, and an aerial video background. No web
page, no server on a computer, no account.

## Install

1. On the TV, install **Downloader** (by AFTVnews) from the Play Store.
2. Open Downloader and type the code for the latest release. The code will be added here with the first release.
3. Install `haven.apk` when Downloader offers it, then open Haven from your apps.

Updates come from this repository's GitHub releases (Settings, Updates on the TV).

## Keep Haven as the home (the Home button watch)

On most TVs the Home button opens the TV's own home. Haven's **Home button watch** is an accessibility service:
it sees that the TV's own home came on screen and brings Haven back on top. It reads no screen content.

Switch it on in the TV's Settings, Accessibility, **Haven Home button watch**. The sleep timer uses it too, to turn the
TV off when the time is up (Android 9 and newer).

On Android 13 and newer, Android blocks this for apps installed from outside the Play Store ("Restricted setting").
Allow it first:

- Settings, Apps, Haven, the three dots menu at the top, **Allow restricted settings**. Then switch the watch on.
- Some TVs have no such menu. From a computer with ADB instead:

  ```sh
  adb shell appops set app.haven.tv ACCESS_RESTRICTED_SETTINGS allow
  adb shell settings put secure enabled_accessibility_services app.haven.tv/.FireWatch
  adb shell settings put secure accessibility_enabled 1
  ```

  Optionally, so Haven can switch the watch back on by itself after the TV stops it:

  ```sh
  adb shell pm grant app.haven.tv android.permission.WRITE_SECURE_SETTINGS
  ```

  The `enabled_accessibility_services` line replaces any other accessibility services you have on. If you use
  others, read the current value first (`adb shell settings get secure enabled_accessibility_services`) and add
  Haven's to it, separated by `:`.

The **Screensaver** top button needs "modify system settings", which most TVs can only allow from a computer:

```sh
adb shell appops set app.haven.tv WRITE_SETTINGS allow
```

## Build

```sh
./gradlew testDebugUnitTest assembleRelease
```

Needs JDK 17 or newer and the Android SDK (compileSdk 34).

## Credit

Haven grew out of [couch-tv](https://github.com/Seagey/couch-tv) by Seagey, MIT licensed. Most of the code is
Seagey's; see [LICENSE](LICENSE).
