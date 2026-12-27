<h1 align="center">Haven</h1>

<p align="center">A calm, quick home screen for Android TV and Google TV. No ads, no account, less than 1 MB.</p>

<p align="center">
  <a href="https://github.com/tomerbasat10-debug/haven/releases/latest"><b>Download the latest version</b></a> ·
  <a href="#install">Install</a> ·
  <a href="#keep-haven-as-the-home">Keep it as the home</a> ·
  <a href="#build">Build</a>
</p>

![The Haven home: the time, the weather, Keep watching and the Dock over an aerial video](docs/images/home.jpg)

Your apps sit in a Dock, what you were watching is one press away, and a slow aerial video plays behind them.
Everything runs on the TV itself: there is no web page inside and no server on a computer.

## What it does

- **Dock.** Your apps, in your order. **More apps** opens the rest.
- **Keep watching.** Picks up from the apps that report it to Android TV (Watch Next).
- **Top Shelf.** Rest on an app in the Dock and the last thing you watched in it fills the top of the screen.
- **Backgrounds.** Apple TV's aerial videos, in 1080p or 4K, or **Silk**, a still background that uses no internet.
- **Time and weather.** For a city you search for, in °C or °F, with a 12 or 24 hour clock.
- **Shabbat.** Candle lighting and Havdalah times from Wednesday evening until Saturday midnight, and a warm look while
  Shabbat is in.
- **Top buttons.** Sleep timer, inputs, screensaver and screen off. Buttons the TV does not support stay hidden.
- **People.** With two or more, the top of the home shows who is watching.
- **Hebrew and English,** with a full right-to-left layout.
- **A quiet clock** after five minutes without a key press.

| ![The menu of an app: Move, Hide from home, App info, Uninstall](docs/images/apps.jpg) | ![Haven's settings](docs/images/settings.jpg) |
|---|---|
| **Hold OK on an app** to move, hide or uninstall it | **Settings,** all inside Haven |

| ![Haven in Hebrew on Friday evening, with the Shabbat greeting and times](docs/images/shabbat-hebrew.jpg) | ![Haven with the Silk background](docs/images/silk.jpg) |
|---|---|
| **Shabbat,** in Hebrew | **Silk** |

## Install

Haven needs Android 6.0 or newer.

**On the TV**

1. Install **Downloader** (by AFTVnews) from the Play Store.
2. Type this address in Downloader:

   ```
   github.com/tomerbasat10-debug/haven/releases/latest/download/haven.apk
   ```

3. Install `haven.apk` when Downloader offers it, then open Haven from your apps.

**From a computer,** with `haven.apk` from the [latest release](https://github.com/tomerbasat10-debug/haven/releases/latest)
and ADB:

```sh
adb install haven.apk
```

### Updates

Haven can check this repository's releases once a week, only if you switch on **Settings, This TV, Tell me about new
versions**. **Check for updates** in the same place looks straight away. Before Android's installer opens, Haven checks
the file's size, SHA-256 and signing key. Nothing is installed until you confirm it on the TV.

## Keep Haven as the home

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

> [!WARNING]
> The `enabled_accessibility_services` line replaces any other accessibility services you have on. If you use others,
> read the current value first (`adb shell settings get secure enabled_accessibility_services`) and add Haven's to it,
> separated by `:`.

The **Screensaver** top button needs "modify system settings", which most TVs can only allow from a computer:

```sh
adb shell appops set app.haven.tv WRITE_SETTINGS allow
```

If Haven ever crashes again and again, it steps aside and lets the TV's own home open.

## What it connects to

Haven has no account, no ads and no analytics. It talks only to:

| Where | What for |
|---|---|
| `sylvan.apple.com` | The aerial videos, unless you choose Silk |
| `open-meteo.com` | City search and the weather for the place you chose |
| `hebcal.com`, `mako.co.il` | Shabbat times, when Shabbat mode is on |
| `github.com` | Updates, when you ask or have switched the weekly check on |

The pictures in Keep watching load from wherever each app keeps them.

## Build

```sh
./gradlew testDebugUnitTest assembleRelease
```

Needs JDK 17 or newer and the Android SDK (compileSdk 34). Haven is written in Kotlin with plain Android views; Media3
plays the videos. An APK you build is signed with your own key, so it cannot update one installed from the releases.

## Credit

Haven grew out of [couch-tv](https://github.com/Seagey/couch-tv) by Seagey, MIT licensed. Most of the code is
Seagey's; see [LICENSE](LICENSE).

- The aerial videos belong to Apple. Haven plays them from Apple's servers and does not include them. Haven is not
  connected to Apple.
- Weather: [Open-Meteo](https://open-meteo.com). Shabbat times: [Hebcal](https://www.hebcal.com) and Mako.
- The clock uses the [Inter](https://rsms.me/inter/) typeface, SIL Open Font License.
- The films in the screenshots are the Blender Foundation's open films, used under Creative Commons Attribution:
  Big Buck Bunny and Sintel (CC BY 3.0), Elephants Dream (CC BY 2.5).
