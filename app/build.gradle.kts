plugins { id("com.android.application") }

android {
    namespace = "dev.dozyfj.glass"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.dozyfj.glass"
        // Android 12+: Material You (системные цвета) и размытие за окном для «жидкого стекла».
        minSdk = 31
        targetSdk = 35
        versionCode = 6
        versionName = "1.3.1"
    }
    signingConfigs {
        create("glass") {
            // Постоянный ключ в репозитории: обновления ставятся поверх без удаления.
            storeFile = rootProject.file("signing/glass-release.jks")
            storePassword = "glass-public"
            keyAlias = "glass"
            keyPassword = "glass-public"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("glass")
        }
        debug { signingConfig = signingConfigs.getByName("glass") }
    }
    lint { checkReleaseBuilds = false; abortOnError = false }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
