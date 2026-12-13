plugins {
    id("com.android.application") version "8.13.2"
}

dependencies {
    implementation("org.opencv:opencv:4.12.0")
}

android {
    namespace = "dev.parallax.cv10"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.parallax.cv10"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets["main"].assets.srcDir(rootProject.file(".toolchain/vendor/assets"))
    sourceSets["main"].jniLibs.srcDir(rootProject.file(".toolchain/vendor/jniLibs"))
}
