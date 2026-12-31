plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("mate"))
android {
    namespace = "app.yai.shells.mate"
    compileSdk { version = release(37) }
    defaultConfig { minSdk = 26 }
    buildFeatures { compose = true }
    testOptions.unitTests.isIncludeAndroidResources = true
}

// Pictures of the screens, taken by CI (theme-shots.yml) — nothing here reaches the apps.
tasks.withType<Test>().configureEach {
    // A result taken from the build cache brings no pictures with it (26.12).
    outputs.cacheIf { false }
    systemProperty("roborazzi.test.record", "true")
    systemProperty("shots.dir", rootProject.layout.buildDirectory.dir("theme-shots").get().asFile.absolutePath)
    maxHeapSize = "2g"
}

dependencies {
    api(project(":vizo"))
    implementation(platform("androidx.compose:compose-bom:2026.08.00"))
    implementation("androidx.activity:activity-compose:1.13.0")
    testImplementation(platform("androidx.compose:compose-bom:2026.08.00"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.50.0")
}
