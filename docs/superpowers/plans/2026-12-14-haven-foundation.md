# Haven, תוכנית 1: היסוד (שלבים 1–2 במסמך העיצוב)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** repo ציבורי `tomerbasat10-debug/haven` עם היסטוריה, שבונה APK בשם `app.haven.tv`, בלי WebView ובלי התכונות שיצאו. הוא מותקן בממיר לצד couch-tv, ונמדד מול 0.13.33.6.

**Architecture:**
- **חילוץ:** `git filter-repo` מענף `native-home` (`3daf3b29`). נשמרים רק `tv-home/android/`, שני קבצי דף הטלפון (`on-tv/web/setup.html`, ‏`shim.js`), `LICENSE` ו-`scripts/privacy-scan.sh`.
- **מחיקה לפני שינוי שם:** קודם מוחקים. ה-package משתנה רק בסוף, כדי שיהיו פחות קבצים להעביר.
- **`MainActivity`:** לא נכתב מאפס. מוציאים ממנו את כל מה שקשור ל-web, ומעבירים את פעולות האפליקציות ו-Watch Next לקבצים משלהם.
- **שרת הטלפון:** הקוד נשאר ב-repo עם הבדיקות שלו, אבל **לא מופעל** בתוכנית הזו. תוכנית 2 מחברת אותו ישירות ל-`HomeSettings`, ומחזירה את עריכת המקום והאנשים.

**Tech Stack:** Kotlin, ‏Android Gradle Plugin (כמו היום), JUnit 4 ו-Robolectric 4.14.1, ‏git-filter-repo, ‏gitleaks, ‏gh CLI, ‏GitHub Actions, ‏adb ו-Perfetto.

**Spec:** `docs/superpowers/specs/2026-12-14-haven-design.md`

## Global Constraints
- **package ו-namespace:** `app.haven.tv`.
- **שם האפליקציה:** `Haven`.
- **repo:** `tomerbasat10-debug/haven`, ציבורי.
- **גרסה ראשונה:** `versionCode = 1`, `versionName = "0.1.0-dev"`.
- **חתימה:** `keys/debug.keystore` (alias `androiddebugkey`, סיסמה `android`). טביעת האצבע `3B:6B:B5:60:9D:63:D3:98:D1:59:3B:53:1C:C1:CC:A3:E9:F1:AF:12:5B:0D:AC:E6:0F:B2:64:44:D2:6B:BD:20`. לא מחליפים מפתח.
- **עדכונים:** `UPDATE_REPO` ברירת מחדל `tomerbasat10-debug/haven`. שם קובץ ה-APK ב-release: `haven.apk`.
- **`LICENSE`:** נשאר MIT עם השורה של Seagey. מוסיפים מתחתיה `Copyright (c) 2026 Tomer Basat` (קוד חדש).
- **לפני כל push:** `scripts/privacy-scan.sh <denylist>` מחזיר exit 0. ה-denylist יושב מחוץ ל-repo: `<project>\keys\privacy-denylist.txt`.
  - לעולם לא נכנסים ל-repo: `config.json`, ‏`keys/`, ‏`dist/` או APK.
- **פעולות שדורשות אישור מפורש של תומר באותו רגע:**
  - יצירת ה-repo ב-GitHub וה-push הראשון.
  - כל push שאחריו.
  - מיזוג PR.
  - העברת תפקיד הבית (HOME) בממיר.
- **עריכה:** חלק מהקבצים ב-CRLF (למשל `HomeView.kt`). עורכים בלי לשנות סופי שורות.
- **זהות ל-git:** `git -c user.name=tomerbasat10-debug -c user.email=tomerbasat10-debug@users.noreply.github.com commit ...`
- **Java:** `JAVA_HOME="C:\Program Files\Microsoft\jdk-21.0.13.21-hotspot"`.
- **בדיקות:** `.\gradlew.bat --no-daemon testDebugUnitTest` מתוך שורש ה-repo החדש.
- **התיקייה המקומית:** `<project>\haven`.

## Review Focus
1. **מידע פרטי בהיסטוריה הציבורית:** כתובות ברשת הביתית, שם העיר, קווי רוחב ואורך, ושמות בני הבית. **מצופה:** הסריקה עוצרת את ה-push הראשון. (משימה 1)
2. **שני שומרי בית בממיר:** ה-`FireWatch` של couch-tv ושל Haven דולקים יחד. **מצופה:**
   - Haven לא מתייחסת ל-`app.couchtv.launcher` כאל "הבית של הטלוויזיה".
   - שלבי ההתקנה מכבים את של couch-tv לפני שמדליקים את של Haven. (משימות 3 ו-6)
3. **שורת הגדרות שפתחה web:** אחרי ההסרה היא לא עושה כלום, או מפילה את האפליקציה. **מצופה:** השורה לא מוצגת בכלל, ו-`SettingsEnv` כבר לא מכיר `openWeb`. (משימה 3)
4. **קריסה חוזרת:** פעם זה עבר לבית ה-web. **מצופה:** עכשיו `CrashGuard` עובר ישר לבית של הטלוויזיה, ולא מנסה בית web שלא קיים. (משימה 3)
5. **המעדכן:** פונה ל-repo הישן או מחפש `couch-tv-home.apk`. **מצופה:** רק `tomerbasat10-debug/haven` ו-`haven.apk`. (משימה 4)

---

### Task 1: חילוץ ה-repo, עם היסטוריה וסריקת פרטיות

**Files:**
- Create: התיקייה `<project>\haven\`, כולה.
- Create: `<project>\keys\privacy-denylist.txt` (מחוץ ל-repo).
- Create (ב-repo): `docs/superpowers/specs/2026-12-14-haven-design.md` ו-`docs/superpowers/plans/2026-12-14-haven-foundation.md`. מעתיקים אותם מ-`tv latncher/docs/...`.

**Interfaces:**
- Produces: repo מקומי שבשורש שלו `app/`, ‏`gradle/`, ‏`gradlew*`, ‏`settings.gradle.kts`, ‏`build.gradle.kts`, ‏`phone/setup.html`, ‏`phone/shim.js`, ‏`LICENSE` ו-`scripts/privacy-scan.sh`.
  - עוד לא נבנה, כי `app/build.gradle.kts` עדיין מצביע על תיקיות שלא חולצו. משימה 2 מתקנת.

- [ ] **Step 1: מתקינים את הכלים.**
  - `python -m pip install git-filter-repo`
  - `winget install gitleaks.gitleaks`
  - בודקים: `git filter-repo --version` ו-`gitleaks version` מדפיסים גרסה. (gitleaks מופיע ב-PATH רק בטרמינל חדש.)

- [ ] **Step 2: משכפלים עותק נקי, לא את ה-worktree.**
  ```
  git clone --no-local --single-branch --branch native-home https://github.com/tomerbasat10-debug/couch-tv.git haven
  ```
  בודקים: `git -C haven rev-parse HEAD` מחזיר `3daf3b29...`.

- [ ] **Step 3: מחלצים.**
  ```
  git filter-repo --path tv-home/android/ --path on-tv/web/setup.html --path on-tv/web/shim.js --path LICENSE --path scripts/privacy-scan.sh --path-rename tv-home/android/: --path-rename on-tv/web/:phone/
  ```
  בודקים:
  - `ls` מראה את מה שמופיע ב-Produces.
  - `git log --oneline | wc -l` גדול מ-100.
  - `git remote -v` ריק (filter-repo מוחק את ה-remote).

- [ ] **Step 4: כותבים את ה-denylist.**
  - שורה לכל מילה: `<city>`, `<latitude>`, `<longitude>`, `<network prefix>`, `<email>`.
  - **שואלים את תומר** אילו שמות של בני הבית להוסיף, ומוסיפים אותם.

- [ ] **Step 5: מריצים את הסריקה על העץ ועל כל ההיסטוריה.**
  `sh scripts/privacy-scan.sh "<project>/keys/privacy-denylist.txt"`
  - **מצופה:** exit 0.
  - **אם יש ממצא בהיסטוריה:** עוצרים, ומראים לתומר את הקבצים ואת ה-commits (בלי הטקסט עצמו). את התיקון עושים ב-`git filter-repo --replace-text`, רק אחרי שתומר אישר.

- [ ] **Step 6: מוסיפים את מסמכי העיצוב והתוכנית, ומבצעים commit.**
  `git add -- docs && git -c user.name=... commit -m "docs: Haven design and foundation plan" -- docs`

### Task 2: מוציאים את מה שלא בגרסה 1, ועדיין עם WebView

**Files:**
- Delete (main, `app/src/main/java/app/couchtv/launcher/`):
  - `AccountLink.kt`, ‏`AtHome.kt`, ‏`Batteries.kt`, ‏`BingDailyPhoto.kt`, ‏`CustomArt.kt`
  - `Doorbell.kt`, ‏`FotMobScores.kt`, ‏`FromComputer.kt`, ‏`HaPage.kt`, ‏`HaServer.kt`
  - `KeyWatch.kt`, ‏`MatterBoot.kt`, ‏`MatterPage.kt`, ‏`PhotoPicker.kt`
  - `SpotifyMediaListener.kt`, ‏`SpotifyPlayer.kt`, ‏`TclPlaceholderInput.kt`, ‏`TvReport.kt`, ‏`VoiceKeys.kt`
  - ו-`home/Reminders*` (מה ש-`RemindersTest` בודק).
- Delete (test):
  - `app/src/test/java/app/couchtv/ha/` (כל התיקייה)
  - `AccountLinkTest`, ‏`AtHomeTest`, ‏`BatteriesTest`, ‏`CustomArtTest`, ‏`HaServerTest`, ‏`MatterBootTest`
  - `NowPlayingPickTest`, ‏`PhotoPickerTest`, ‏`TvReportTest`, ‏`VoiceKeysTest`, ‏`home/RemindersTest`
- Modify:
  - `app/src/main/AndroidManifest.xml`: מוציאים את ה-services וה-receivers של המחלקות שנמחקו, את `@xml/key_watch`, ואת ההרשאות שרק הן צריכות (Spotify notification listener, Matter, Bluetooth/NFC אם יש).
  - `app/build.gradle.kts`: מוציאים את שלוש שורות `sourceSets` של Matter, את `../shared/java`, את ה-`fileTree` של jars ה-Matter, ואת `STUDIO_TEST`.
  - `app/src/main/java/app/couchtv/launcher/MainActivity.kt`: מוחקים את כל הקריאות למחלקות שנמחקו (Doorbell, ‏HaPhone, ‏HomeAssistant, ‏Spotify*, ‏FotMob, ‏BingDailyPhoto, ‏AccountLink, ‏KeyWatch `gear`, ‏`dev.couchtv.WAKE` broadcast).
  - `home/CardsView.kt`, ‏`home/TopBarView.kt`, ‏`home/HomeView.kt`: מוציאים את כרטיס "Now playing", את שבבי התזכורות ואת `kidsPeople`.
  - `app/src/main/res/xml/`: מוחקים `key_watch.xml`.
- Delete: `app/src/main/res/` strings שאין להם יותר שימוש (Lint `UnusedResources` מראה אותם).

**Interfaces:**
- Consumes: ה-repo ממשימה 1.
- Produces: האפליקציה נבנית ועוברת בדיקות. עדיין בשם `app.couchtv.launcher` ועדיין עם WebView.
  - ה-`FireWatch` נשאר שירות הנגישות היחיד ב-manifest.

- [ ] **Step 1: מתקנים את `settings.gradle.kts` ואת `app/build.gradle.kts` לשורש החדש.**
  - `repoRoot` = `rootProject.projectDir`.
  - `phonePage` = `rootProject.layout.projectDirectory.dir("phone")`.
  - ה-`web` של `BundleTvWeb` עוד לא קיים. מוחקים את `BundleTvWeb` ואת `androidComponents.onVariants` כבר עכשיו, ומעתיקים את `phone/setup.html` ו-`phone/shim.js` ל-`app/src/main/assets/www/ontv/` דרך `sourceSets["main"].assets.srcDir`, עם task העתקה קטן או `Copy` task.
  - בלי `www/tv` דף ה-web לא נטען. זה בסדר, כי משימה 3 מוחקת אותו.
  - **הגבלה:** ב-Step הזה רק `HomeMode.useNative` צריך להחזיר `true`.

- [ ] **Step 2: מוחקים את הקבצים והבדיקות ברשימה, ואת ההפניות אליהם.**

- [ ] **Step 3: בונים.**
  `.\gradlew.bat --no-daemon assembleDebug`
  **מצופה:** `BUILD SUCCESSFUL`. כל שגיאת `Unresolved reference` היא הפניה שנשארה: מוחקים את הקריאה, לא משחזרים את המחלקה.

- [ ] **Step 4: מריצים בדיקות.**
  `.\gradlew.bat --no-daemon testDebugUnitTest`
  **מצופה:** הכול עובר.
  - בדיקה שנכשלה רק בגלל כרטיס, כפתור או שורה של תכונה שיצאה: מעדכנים את הציפייה שלה, ורושמים בהודעת ה-commit איזו.

- [ ] **Step 5: Commit.**
  `"Haven: remove features not in v1 (Matter, smart home, Spotify, reminders, kids, account link, KeyWatch, TCL)"`

### Task 3: בלי WebView בכלל

**Files:**
- Delete: `home/WebScreens.kt` (כולל `HomeMode`), ‏`WebData.kt`, ‏`test/.../home/WebScreensTest.kt`, ‏`test/.../home/WebEngineTest.kt`.
- Modify `MainActivity.kt`: מוחקים את
  - `web`, ‏`webScreen`, ‏`webWanted`, ‏`connect`, ‏`showWeb`, ‏`makeWebView`, ‏`prepareWebEngine`
  - כל המקטע "the saved copy" (`offlineDir` עד `mimeFor`)
  - כל המקטע "what the page can ask for" (בערך שורות 1094–1683)
  - `js()`, ‏`fallback`/`showFallback`, ‏`startOf`/`take`/`ask`/`readExtras`, ‏`alone()`, ‏`startPhonePage()`, ‏`PhoneHost`
  - `warmApps`, ‏`watchNextCache`, ‏`copyPhoto`/`photoFile`/`pickIntent`
- Modify `home/SettingsModel.kt`:
  - `SettingsEnv`: מוחקים את `openWeb`.
  - מוחקים את השורות `place`, ‏`edit`, ‏`phone`, ‏`help`, ‏`designs`, ‏`advanced` ואת הטיפול בהן (שורה 181 היום).
  - הדף WEATHER נשאר עם `units` בלבד.
  - הדף PEOPLE מראה רק את השמות.
- Modify `home/HomeView.kt`: מוחקים את `webOpened`, ‏`webClosed`, ‏`covered` ואת ההערות על web screen.
- Modify `CrashGuard.kt`:
  - מוחקים את `nativeHome`, ‏`nativeCrash`, ‏`fromNativeHome` ו-`nativeFailed` (המעבר לבית web).
  - נשארים `standingAside` ו-`openStockHome`.
- Modify `FireWatch.kt`: מוחקים את הענף של Fire TV ואת `amazonSettings`. (Fire TV לא בגרסה 1. בודקים שהענף של Google TV ו-Android TV לא תלוי בו.)
- Modify `AndroidManifest.xml`: מוחקים את `FromComputer`, את `SetupLink` (אם הוא קורא ל-web), ואת `<intent>` של DreamService אם אין לו שימוש.
- Test: `test/.../home/SettingsModelTest.kt`, ‏`test/.../CrashGuardExitTest.kt`, ‏`test/.../FireWatchTest.kt`.

**Interfaces:**
- Consumes: משימה 2.
- Produces:
  - `interface SettingsEnv { fun apps(): List<Pair<String,String>>; fun wakeOn(): Boolean; fun setWakeOn(on: Boolean); fun updateState(): String; fun checkUpdates(); fun installUpdate(); fun setUpdatesAuto(on: Boolean); fun openAndroidSettings(): Boolean; fun version(): String; fun changed() }`
  - `HomeView(a: MainActivity)` בלי `webOpened` ו-`webClosed`.
  - ב-APK אין `android.webkit` בכלל.

- [ ] **Step 1: בדיקות שנכשלות.**
  ```kotlin
  // SettingsModelTest (the file's existing model fixture)
  @Test fun noRowLeadsToTheWeb() {
      val ids = (model.root() + Topic.values().flatMap { model.page(it) } + listOf("quick", "lang", "background", "hidden").flatMap { model.sub(it) }).map { it.id }
      assertTrue(ids.none { it in setOf("place", "edit", "phone", "help", "designs", "advanced") })
  }
  // FireWatchTest (FireWatch.Companion.isStockHome(pkg, cls, homes) exists today)
  @Test fun couchTvIsNotTheTvsOwnHome() {
      assertFalse(FireWatch.isStockHome("app.couchtv.launcher", "app.couchtv.launcher.MainActivity", emptySet()))
  }
  ```
  - **`CrashGuardExitTest`:**
    - `crashingTwiceStillStandsAside` נשארת כמו שהיא. היא הבדיקה שקריסה כפולה עוברת לבית של הטלוויזיה.
    - `killedForMemoryTwiceKeepsTheNativeHome` בודקת את `nativeFailed`, שנמחק. מחליפים אותה ב-`killedForMemoryTwiceDoesNotStandAside`, עם `assertFalse(CrashGuard.standingAside(c))` אחרי `twoUnsettledStarts(REASON_LOW_MEMORY)`.

- [ ] **Step 2: מריצים.**
  `.\gradlew.bat --no-daemon testDebugUnitTest --tests "*SettingsModelTest*" --tests "*CrashGuardExitTest*" --tests "*FireWatchTest*"`
  **מצופה:** `noRowLeadsToTheWeb` נכשלת. `couchTvIsNotTheTvsOwnHome` כבר עוברת, והיא שומרת שזה יישאר כך.

- [ ] **Step 3: מוחקים לפי רשימת הקבצים.**

- [ ] **Step 4: בודקים שאין WebView.**
  - `.\gradlew.bat --no-daemon testDebugUnitTest assembleRelease "-PconfigJson=<repo>/config.example.json"`
  - ואז `grep -rn "android.webkit" app/src/main` ריק.
  - **מצופה:** הכול עובר, וה-APK קטן יותר מ-couch-tv 0.13.33.7.

- [ ] **Step 5: Commit.** `"Haven: no WebView; settings rows that opened the web page are gone"`

### Task 4: `MainActivity` קטן, ושינוי שם ל-Haven

**Files:**
- Create: `AppActions.kt`. מעבירים אליו מ-`MainActivity`, בלי לשנות גוף:
  - `start`, ‏`startSettings`, ‏`launchPackage`, ‏`uninstallApp`, ‏`showAppInfo`
  - `tvSettingsIntent`, ‏`openAndroidSettingsNow`
  - `bannerBytes`, ‏`iconImage`, ‏`drawBanner`, ‏`iconTile`, ‏`sharp`
- Create: `WatchNextActions.kt`. מעבירים אליו:
  - `askWatchNextPermission`, ‏`watchNextRow`, ‏`channelItem`, ‏`openWatchNextItem`
  - `dismissWatchNextItem`, ‏`openShowLink`, ‏`watchNextArt`
  - `setNativeSleepTimer`, ‏`getNativeSleepMinutes`
- Modify: `MainActivity.kt`. נשארים בו רק:
  - lifecycle
  - `renderHeight` ושינוי קנה מידה
  - `dispatchKeyEvent` ו-`homePressed`
  - זמן ההמתנה ושומר המסך (`resetIdleTimer` עד `idleTick`)
  - `WakeFrame` ו-`wakeContentReady`
  - receivers
  - `hideSystemBars`
  - **יעד:** מתחת ל-600 שורות.
- Rename: `app/src/{main,test}/java/app/couchtv/launcher/` → `app/src/{main,test}/java/app/haven/tv/`. מעדכנים `package` ו-`import` בכל הקבצים.
- Modify `app/build.gradle.kts`:
  - `namespace` ו-`applicationId` = `app.haven.tv`
  - `versionCode = 1`, ‏`versionName = "0.1.0-dev"`
  - ברירת המחדל של `updateRepo` = `tomerbasat10-debug/haven`
  - משנים את `COUCHTV_KEYSTORE` ל-`HAVEN_KEYSTORE`
  - מוחקים את `BRIDGES`
- Modify `settings.gradle.kts`: `rootProject.name = "haven"`.
- Modify `Updater.kt`: `ASSET = "haven.apk"`.
- Modify `res/values/strings.xml` ו-`res/values-iw/strings.xml`:
  - `app_name` = `Haven`.
  - `set_wake` = "Open Haven when the TV comes on" / "לפתוח את Haven כשהטלוויזיה נדלקת".
  - כל "Couch TV" שנשאר → "Haven".
- Modify `LICENSE`: מוסיפים שורה לפי ה-Global Constraints.
- Create: `README.md`, קצר:
  - מה זה Haven.
  - התקנה דרך Downloader (הקוד יתווסף בשחרור).
  - הפעלת שירות הנגישות, כולל "Allow restricted settings" וה-ADB.
  - קרדיט ל-couch-tv של Seagey.
- Modify: `test/.../ForkUpdateRepoTest.kt`. משנים שם ל-`UpdateRepoTest.kt`.

**Interfaces:**
- Consumes: משימה 3.
- Produces:
  - `internal object AppActions { fun launchPackage(a: Activity, pkg: String): Boolean; fun uninstallApp(a: Activity, pkg: String): Boolean; fun showAppInfo(a: Activity, pkg: String): Boolean; fun start(a: Activity, i: Intent): Boolean; fun openAndroidSettings(a: Activity): Boolean; fun iconImage(c: Context, pkg: String): ByteArray?; fun bannerImage(c: Context, pkg: String): ByteArray? }`
  - `internal class WatchNextActions(a: Activity) { fun openItem(id: String): Boolean; fun dismissItem(id: String, pkg: String, title: String): Boolean; fun setSleepTimer(minutes: Int): Boolean; fun sleepMinutes(): Int; fun askPermission() }`
  - `MainActivity` חושף `internal val watchNext: WatchNextActions`.
  - ב-`home/` מחליפים `a.launchPackage(x)` ב-`AppActions.launchPackage(a, x)`, וכך גם `uninstallApp`, ‏`showAppInfo` ו-`start`. את `a.openWatchNextItem(id)` מחליפים ב-`a.watchNext.openItem(id)`, וכך גם `dismiss` ו-sleep.
  - package `app.haven.tv`, ‏`BuildConfig.UPDATE_REPO == "tomerbasat10-debug/haven"`.

- [ ] **Step 1: בדיקה שנכשלת.** ב-`UpdateRepoTest`:
  ```kotlin
  @Test fun updatesComeFromHaven() {
      assertEquals("tomerbasat10-debug/haven", BuildConfig.UPDATE_REPO)
      assertEquals("app.haven.tv", BuildConfig.APPLICATION_ID)
      assertEquals("haven.apk", Updater.assetNameForTest())   // add: internal fun assetNameForTest() = ASSET
  }
  ```
  - מריצים: `--tests "*UpdateRepoTest*"`. **מצופה:** FAIL.

- [ ] **Step 2: מעבירים את הפונקציות ל-`AppActions` ול-`WatchNextActions`.**
  - בודקים בבנייה ובבדיקות: עדיין ירוק, עוד לפני שינוי השם.
  - `wc -l MainActivity.kt` מתחת ל-600.
  - Commit: `"MainActivity: app and Watch Next actions in their own files"`.

- [ ] **Step 3: שינוי שם ו-package, לפי רשימת הקבצים.**
  - העברת התיקיות עם `git mv`, כדי לשמור היסטוריה.
  - אחרי זה: `grep -rn "couchtv\|couch-tv\|Couch TV" app/ settings.gradle.kts` ריק, חוץ מ-LICENSE ומהקרדיט ב-README.

- [ ] **Step 4: מריצים הכול.**
  `.\gradlew.bat --no-daemon testDebugUnitTest assembleRelease`
  **מצופה:** הכול עובר. `aapt2 dump badging app/build/outputs/apk/release/app-release.apk` מראה `package: name='app.haven.tv' versionCode='1' versionName='0.1.0-dev'` ו-`application-label:'Haven'`.

- [ ] **Step 5: Commit.** `"Rename to Haven (app.haven.tv), 0.1.0-dev"`

### Task 5: CI, ה-repo ב-GitHub, ו-push ראשון

**Files:**
- Create: `.github/workflows/tests.yml`. מבוסס על `home-tests.yml` של couch-tv:
  - Java 21, ‏platform 34, ‏cache של Robolectric ושל Gradle.
  - init script של ה-mirror של Google ל-Maven (אותו טקסט).
  - הנתיבים מהשורש: `hashFiles('**/*.kts', 'gradle/**')`, ‏`./gradlew --no-daemon testDebugUnitTest assembleDebug`.
  - טריגר: `push` ו-`pull_request` על `main`.
- Create: `.gitignore` עם `config.json`, ‏`*.keystore`, ‏`*.apk`, ‏`build/`, ‏`.gradle/`, ‏`local.properties`, ‏`dist/`.

**Interfaces:**
- Consumes: משימה 4.
- Produces: `https://github.com/tomerbasat10-debug/haven`, ענף `main`, ו-CI ירוק.

- [ ] **Step 1: יוצרים את שני הקבצים, ומבצעים commit.**

- [ ] **Step 2: מריצים את סריקת הפרטיות שוב, על כל ההיסטוריה.**
  פקודה כמו במשימה 1, step 5. **מצופה:** exit 0.

- [ ] **Step 3: עוצרים ושואלים את תומר.**
  "ליצור את `tomerbasat10-debug/haven` הציבורי ולדחוף את `main`?" ממשיכים רק אחרי "כן".

- [ ] **Step 4: יוצרים ודוחפים.**
  - `git branch -M main`
  - `gh repo create tomerbasat10-debug/haven --public --source . --remote origin --push --description "A calm, instant home screen for Android TV and Google TV"`
  - בודקים: `gh run list -R tomerbasat10-debug/haven -L 1`.

- [ ] **Step 5: מחכים לתוצאת ה-CI.**
  - `gh run watch <id> --exit-status`. **מצופה:** success.
  - אם נכשל על Maven 429: `gh run rerun <id> --failed`.

- [ ] **Step 6: מגדירים secret לחתימה.**
  - `HAVEN_KEYSTORE_B64` (base64 של `keys/debug.keystore`), דרך `gh secret set` עם קלט מקובץ, כדי שלא יופיע בשורת פקודה.
  - **שואלים את תומר לפני.** בתוכנית הזו אין עדיין workflow שמשתמש ב-secret. זה מכין את השחרור בתוכנית 4.

### Task 6: התקנה לצד couch-tv, ומדידה

**Files:**
- Create: `<project>\bench-haven-0.1.0-dev.md`. מחוץ ל-repo, כי יש בו IP.

**Interfaces:**
- Consumes: ה-APK של משימה 4. אפשר לבנות מקומית: `HAVEN_KEYSTORE` = `keys/debug.keystore`.

- [ ] **Step 1: מתקינים.**
  - `adb connect <box-ip>:5555`
  - `adb -s <box-ip>:5555 install app/build/outputs/apk/release/app-release.apk`
  - **מצופה:** `Success`.
  - `adb shell pm list packages | grep -E "haven|couchtv"` מראה את שתיהן.

- [ ] **Step 2: בודקים שהאפליקציה עולה, עוד בלי תפקיד הבית.**
  - `adb shell am start -n app.haven.tv/.MainActivity`
  - צילום מסך דרך `scrcpy --no-playback --record` ופריים ב-ffmpeg.
  - **מצופה:** רקע (תמונה או Silk), שעון, Dock עם האפליקציות. אין מסך לבן ואין קריסה.
  - `adb logcat -d | grep -i "FATAL\|AndroidRuntime"` ריק.

- [ ] **Step 3: מודדים, באותה שיטה כמו ב-`bench-0.13.33.6.md`.**
  - עלייה קרה: `am start -W`, חמש פעמים, ולוקחים חציון.
  - זיכרון: `dumpsys meminfo app.haven.tv`, ‏TOTAL PSS.
  - פריימים שנפלו: `dumpsys gfxinfo app.haven.tv` אחרי דקה של ניווט ב-Dock.
  - רושמים בטבלה מול 0.13.33.6.

- [ ] **Step 4: עוצרים ושואלים את תומר** אם להעביר את תפקיד הבית ל-Haven לבדיקה של חזרה מ-Netflix. רק אחרי "כן":
  1. מכבים את שירות הנגישות של couch-tv:
     `settings get secure enabled_accessibility_services`, ואז `settings put` עם הרשימה בלי `app.couchtv.launcher/...FireWatch`.
  2. מדליקים את של Haven:
     `appops set app.haven.tv ACCESS_RESTRICTED_SETTINGS allow`, ואז מוסיפים `app.haven.tv/app.haven.tv.FireWatch` לרשימה.
  3. `cmd role add-role-holder android.app.role.HOME app.haven.tv`
  4. **מודדים חזרה מ-Netflix:** פותחים את Netflix, ולוחצים Home בשלט הפיזי (לא ב-`adb keyevent`, שמטעה בממיר הזה), חמש פעמים. מקליטים ב-scrcpy, ומודדים מהפריים של הלחיצה עד הפריים שבו הבית שלם.
  5. **מחזירים את couch-tv כבית**, באותן פקודות בכיוון ההפוך. Haven עוד בלי מקום ואנשים, אז לא משאירים אותה כבית ביומיום.

- [ ] **Step 5: מדווחים לתומר.**
  - הטבלה, ואיזו גרסה מותקנת כבית עכשיו.
  - מעדכנים את `couch-tv-status.md` (או קובץ סטטוס חדש ל-Haven) בשורה אחת עם הקישור לטבלה.

---

## אחרי התוכנית הזו (כל אחת תוכנית קצרה משלה)
- **תוכנית 1.5, מערכת בדיקות "כמו בן אדם"** (תומר, 14 בדצמבר: מיד אחרי היסוד, לפני כל תכונה):
  - **מקור:** `docs/research/2026-12-14-human-like-testing.md`.
  - **שכבה 1:** לחיצות שלט אקראיות עם seed, מול הממיר. בכל צעד בודקים את הפוקוס דרך `uiautomator dump` ו-`screencap`.
  - **שכבה 2:** תרחישי Maestro: כל הגדרה, עברית ואנגלית, Netflix וחזרה, הפעלה מחדש ויציאה מהמתנה.
  - **שכבה 3:** השוואת פיקסלים מול גרסה קודמת, זיהוי הבזק לבן ב-ffmpeg `signalstats`, ומודל ראייה עם רשימת בדיקה "מ-3 מטר". שכבה זו מדווחת, ותומר מחליט.
  - **שכבה 4:** ספים למספרים: חזרה מ-Netflix, `gfxinfo`, `meminfo`.
  - Firebase Test Lab לא בשימוש: נסגר ב-30 בספטמבר 2027, ואין בו טלוויזיות.
- **תוכנית 2, שלב 3:** API של הטלפון ישירות ל-`HomeSettings`.
  - כתיבת אנשים, מקום עם geocoding של Open-Meteo, אפליקציות מוסתרות וסדר ה-Dock.
  - `phone/setup.html` מקוצץ לתכונות של Haven.
  - שורת "הטלפון" עם QR native.
  - מכאן Haven יכולה להיות הבית ביומיום.
- **תוכנית 3, שלב 4:** רקעים מ-Pexels או Pixabay.
  - Release בשם `backgrounds-1`, הורדה ברקע, תמונה קבועה בתוך ה-APK, ו-`CREDITS.md`.
  - בחירת הקליפים עם תומר.
- **ניסוי מדידה (אחרי תוכנית 1):** מסך אחד, למשל הגדרות, פעם ב-Views ופעם ב-Compose. מודדים בממיר עלייה קרה, PSS ופריימים.
  - **התוצאה קובעת** אם מסכים חדשים (למשל הסידור לפי שעה בגרסה 2) ייכתבו ב-Compose.
  - **ההחלטה של תומר, 14 בדצמבר:** Kotlin עם Views, ו-Compose רק לפי מדידה.
- **תוכנית 4, שלבים 5–7:** רופא לממיר, workflow של שחרור חתום, ‏0.1.0 ב-GitHub Releases, וקוד Downloader.
