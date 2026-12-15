plugins {
    id("com.android.application")
}

// The EchoVault web app (index.html, manifest, icons at the repo root) is bundled into the APK
// as assets/web/, so the app works offline and always matches this branch.
val webAssetsDir = layout.buildDirectory.dir("generated/echovault-web")
val copyWebApp by tasks.registering(Sync::class) {
    from(rootProject.file("../index.html"))
    from(rootProject.file("../manifest.webmanifest"))
    from(rootProject.file("../icons")) { into("icons") }
    into(webAssetsDir.map { it.dir("web") })
}

android {
    namespace = "my.echovault.recorder"
    compileSdk = 35

    defaultConfig {
        applicationId = "my.echovault.recorder"
        minSdk = 29
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        // The version people see ("v0.2") lives in android/VERSION; bump it for each test build.
        versionName = rootProject.file("VERSION").readText().trim()
    }

    // One fixed signing key for every build, so each new version installs over the last one
    // (Android refuses an update signed with a different key). CI passes the key's path and
    // password; the key itself is never in this repo. Local builds without it use the usual
    // debug key.
    val evKeystore = System.getenv("EV_KEYSTORE_FILE")
    signingConfigs {
        if (!evKeystore.isNullOrBlank()) {
            create("echovault") {
                storeFile = file(evKeystore)
                storePassword = System.getenv("EV_KEYSTORE_PASS")
                keyAlias = System.getenv("EV_KEY_ALIAS") ?: "echovault"
                keyPassword = System.getenv("EV_KEYSTORE_PASS")
            }
        }
    }

    buildTypes {
        getByName("debug") {
            isMinifyEnabled = false
            if (!evKeystore.isNullOrBlank()) signingConfig = signingConfigs.getByName("echovault")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets {
        getByName("main") {
            assets.srcDir(webAssetsDir)
        }
    }

    lint {
        abortOnError = false
    }
}

tasks.named("preBuild") {
    dependsOn(copyWebApp)
}

tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }.configureEach {
    dependsOn(copyWebApp)
}
