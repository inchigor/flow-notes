plugins {
    id("com.android.application") version "9.4.0"
}

android {
    namespace = "com.flownotes.syncprobe"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.flownotes.syncprobe"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val probeKey = providers.environmentVariable("FLOW_NOTES_PROBE_ANDROID_KEY").orNull
    signingConfigs.getByName("debug") {
        storeFile = probeKey?.let { path ->
            val key = file(path).canonicalFile
            require(key.isFile && !key.toPath().startsWith(file("../../..").canonicalFile.toPath())) {
                "Store the probe signing key outside the repository"
            }
            key
        }
    }

    sourceSets.getByName("androidTest").assets.srcDir("../fixtures")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation("androidx.activity:activity:1.11.0")
    implementation("androidx.work:work-runtime:2.11.2")
    implementation("com.google.android.gms:play-services-auth:22.0.0")

    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}
