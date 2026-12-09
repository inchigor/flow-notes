plugins {
    id("com.android.application")
    kotlin("plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.flownotes.android"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.flownotes.android"
        minSdk = 26
        targetSdk = 37
        versionCode = 10
        versionName = "2.2.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val localDebugKey = rootProject.file(".local/debug.keystore")
    if (localDebugKey.isFile) signingConfigs.getByName("debug").storeFile = localDebugKey

    val syncProbeKey = providers.environmentVariable("FLOW_NOTES_PROBE_ANDROID_KEY").orNull
    if (syncProbeKey != null) {
        val key = file(syncProbeKey).canonicalFile
        require(key.isFile && !key.toPath().startsWith(rootProject.file("..").canonicalFile.toPath()))
        signingConfigs.getByName("debug").storeFile = key
    }
    buildTypes.getByName("debug").applicationIdSuffix = ".syncdev"

    sourceSets.getByName("main").assets.srcDir(rootProject.file("../shared/sync/schema"))
    sourceSets.getByName("main").assets.srcDir(rootProject.file("../macos/public/guide"))
    sourceSets.getByName("androidTest").assets.srcDir(rootProject.file("../shared/fixtures"))

    buildFeatures { compose = true }
    androidResources { localeFilters += listOf("en", "ru") }
    bundle { language { enableSplit = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.work:work-runtime:2.11.2")
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    implementation("androidx.room:room-runtime:2.8.3")
    implementation("androidx.room:room-ktx:2.8.3")
    ksp("androidx.room:room-compiler:2.8.3")

    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}
