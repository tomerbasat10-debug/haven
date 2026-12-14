plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

/** The phone's Home settings page (phone/setup.html, shim.js), copied in as assets/www/ontv for PhoneServer.kt.
 *  A Sync, not a Copy: a file taken out of phone/ goes from the generated assets too. */
val phonePage = rootProject.layout.projectDirectory.dir("phone")
val copyPhonePage = tasks.register<Sync>("copyPhonePage") {
    from(phonePage) { include("setup.html", "shim.js") }
    into(layout.buildDirectory.dir("generated/phonepage/www/ontv"))
}
val phonePageAssets = layout.buildDirectory.dir("generated/phonepage")
// AGP's legacy srcDir does not carry the task with it: every variant's build waits for the copy
tasks.named("preBuild") { dependsOn(copyPhonePage) }

android {
    testOptions { unitTests.isIncludeAndroidResources = true }
    namespace = "app.couchtv.launcher"
    compileSdk = 34
    defaultConfig {
        applicationId = "app.couchtv.launcher"
        minSdk = 23          // Android 6.0 (older Mi TVs); Fire OS 6 (7.1) sticks install it too
        targetSdk = 34
        versionCode = 55
        versionName = "0.13.33.7"
        // Where the bridge might be: ./gradlew assembleRelease -PbridgeUrls=http://my-computer.local:5400
        // (comma separated, more than one is fine). The last one that answered is remembered on the TV.
        // Without it, apply.sh tells the app the address when it installs (the "bridge" extra), and
        // with no address at all (option A) the copy of the home built into the app is the home.
        val urls = (project.findProperty("bridgeUrls") as String? ?: "").split(",").map { it.trim() }.filter { it.isNotEmpty() }
        buildConfigField("String[]", "BRIDGES", "{" + urls.joinToString(", ") { "\"" + it + "\"" } + "}")
        // Whose GitHub releases Home settings, Updates offers: -PupdateRepo=owner/name for a fork
        // with releases of its own, -PupdateRepo= (empty) for none. Updater.kt checks the format.
        val updateRepo = (project.findProperty("updateRepo") as String? ?: "tomerbasat10-debug/couch-tv").trim()
        buildConfigField("String", "UPDATE_REPO", "\"" + updateRepo.filter { it.isLetterOrDigit() || it in "/._-" } + "\"")
        // Which releases it takes (ReleaseChannel.kt): "stable" for every build people download (never
        // a pre-release), "beta" only for a test build installed by hand: -PupdateChannel=beta.
        val channel = if ((project.findProperty("updateChannel") as String? ?: "").trim() == "beta") "beta" else "stable"
        buildConfigField("String", "UPDATE_CHANNEL", "\"" + channel + "\"")
        // A beta build names its own version (-PbetaVersionCode=15 -PbetaVersionName=0.13-beta.1). Its
        // versionCode sits between this release and the next one, so the next stable release must use
        // a higher versionCode than any beta handed out (Android never steps a version down).
        if (channel == "beta") {
            (project.findProperty("betaVersionCode") as String?)?.toIntOrNull()?.let { versionCode = it }
            (project.findProperty("betaVersionName") as String?)?.trim()?.takeIf { Regex("[0-9][0-9.]*-beta\\.[0-9]+").matches(it) }?.let { versionName = it }
        }
    }
    buildFeatures { buildConfig = true }
    // Test builds: when COUCHTV_KEYSTORE names a keystore (a debug-style key, alias androiddebugkey,
    // password android), release builds are signed with it, so one test build can update the last (#4).
    val fixedKey = System.getenv("COUCHTV_KEYSTORE")?.let { file(it) }?.takeIf { it.isFile }
    signingConfigs {
        if (fixedKey != null) create("fixed") {
            storeFile = fixedKey
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("fixed") ?: signingConfigs.getByName("debug")
        }
        // Measuring on the TV (tools/bench-native.sh, tools/perfetto): the release build exactly, plus
        // <profileable android:shell="true"/> (src/benchmark/AndroidManifest.xml), so a user-build TV lets
        // Perfetto take heap dumps and simpleperf sample it. Same key and package: it installs over release.
        create("benchmark") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // One APK for every TV (couch-tv-home.apk), native libraries compressed, the same as the on-TV app:
    // nothing native here today, so this changes nothing until one comes (scripts/check-release-apks.py).
    packaging { jniLibs { useLegacyPackaging = true } }
    // The phone's Home settings page (phone/setup.html, shim.js), served by PhoneServer.kt as assets/www/ontv
    sourceSets["main"].assets.srcDir(phonePageAssets)
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    // The phone's Home settings page with no computer at home (PhoneServer.kt): the same small web server
    // as the on-TV app (BSD 3-clause)
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    // The native home's aerial video background (Apache 2.0): ExoPlayer and the parts it needs
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-datasource:1.4.1")
    implementation("androidx.media3:media3-database:1.4.1")
    // Debug builds only: finds leaked activities and views by itself (Apache 2.0)
    debugImplementation("com.squareup.leakcanary:leakcanary-android:2.14")
    // Unit tests for the plain Kotlin rules (FireWatchTest), run with testDebugUnitTest (EPL 1.0).
    testImplementation("junit:junit:4.13.2")
    // The real org.json for the plain JUnit tests: android.jar only
    // has empty stand ins for it off a TV (public domain licence, test only, not in the app)
    testImplementation("org.json:json:20240303")
    // SetupLinkTest, FireWatchDeclinedTest: Android's own classes on a computer (MIT), the same version as the on-TV app's tests
    testImplementation("org.robolectric:robolectric:4.14.1")
}
