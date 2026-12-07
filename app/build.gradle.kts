import java.util.Locale

plugins {
    id("com.android.application")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}
val linkHost = providers.gradleProperty("musichubLinkHost")
    .orElse(providers.environmentVariable("MUSICHUB_LINK_HOST")).orElse("musichub.6969inot69.workers.dev")
    .get().trim().lowercase(Locale.ROOT)
val linkHostPattern = Regex("""(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?""")
require(linkHost.isEmpty() || (linkHost.matches(linkHostPattern) &&
    linkHost !in setOf("youtube.com", "youtu.be", "google.com", "googlevideo.com") &&
    listOf(".youtube.com", ".google.com", ".googlevideo.com", ".invalid", ".test", ".example", ".localhost")
        .none { linkHost.endsWith(it) })) {
    "MUSICHUB_LINK_HOST must be an owned DNS hostname without scheme, port or path"
}

android {
    namespace = "com.musichub"
    compileSdk {
        version = release(36) { minorApiLevel = 1 }
    }
    defaultConfig {
        applicationId = "com.musichub"
        minSdk = 26
        targetSdk = 36
        versionCode = 19
        versionName = "0.2.14"
        buildConfigField("String", "MUSICHUB_LINK_HOST", "\"$linkHost\"")
        if (linkHost.isNotEmpty()) manifestPlaceholders["musicHubLinkHost"] = linkHost
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    buildFeatures { compose = true; buildConfig = true }
    if (linkHost.isNotEmpty()) {
        // The production host is enabled by default; an explicit empty override disables App Links.
        sourceSets.getByName("debug").manifest.srcFile("src/links/AndroidManifest.xml")
        sourceSets.getByName("release").manifest.srcFile("src/links/AndroidManifest.xml")
    }
}
kotlin { jvmToolchain(17) }
ksp { arg("room.schemaLocation", "${projectDir}/schemas") }
dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    implementation(project(":core"))
    implementation(project(":extractor"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("com.google.android.gms:play-services-auth:21.6.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.compose.foundation:foundation:1.10.6")
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.media3:media3-exoplayer:1.9.4")
    implementation("androidx.media3:media3-session:1.9.4")
    implementation("androidx.media3:media3-datasource-okhttp:1.9.4")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")
    implementation("androidx.datastore:datastore-preferences:1.2.1")
    implementation("androidx.work:work-runtime-ktx:2.11.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
