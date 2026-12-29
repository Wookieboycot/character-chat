plugins { id("com.android.application") }

val version = rootProject.file("version.txt").readText().trim()
val (major, minor, patch) = version.split(".").map { it.toInt() }
val keyFile: String? = System.getenv("SIGNING_KEY_FILE")

android {
    namespace = "io.github.wookieboycot.characterchat"
    compileSdk = 37
    ndkVersion = "28.2.13676358"
    defaultConfig {
        applicationId = "io.github.wookieboycot.characterchat"
        minSdk = 33
        targetSdk = 36
        versionCode = major * 10000 + minor * 100 + patch
        versionName = version
        externalNativeBuild { cmake { arguments += listOf("-DCMAKE_BUILD_TYPE=Release"); targets += "characterchat" } }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.31.6" } }
    signingConfigs {
        if (keyFile != null) create("release") {
            storeFile = file(keyFile); storeType = "PKCS12"
            storePassword = System.getenv("SIGNING_PASSWORD"); keyPassword = storePassword
            keyAlias = System.getenv("SIGNING_ALIAS")
        }
    }
    buildTypes {
        debug { ndk { abiFilters += (System.getenv("DEBUG_ABI") ?: "arm64-v8a") } }
        release {
            ndk { abiFilters += "arm64-v8a" }
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
}

dependencies { testImplementation("junit:junit:4.13.2") }
