// Copyright (C) 2026 YAi. All rights reserved.
dependencies {
    "commonMainApi"(project(":model"))
    "commonMainApi"("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
    "commonMainApi"("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")
    "commonMainApi"("org.jetbrains.kotlinx:kotlinx-datetime:0.6.1")
    "commonMainApi"("io.ktor:ktor-client-core:2.3.12")
    "commonMainApi"("com.squareup.okio:okio:3.9.0")
    "jvmMainApi"("io.ktor:ktor-client-cio:2.3.12")
    if (System.getProperty("os.name").orEmpty().contains("Mac", ignoreCase = true)) {
        "iosArm64MainApi"("io.ktor:ktor-client-darwin:2.3.12")
        "iosSimulatorArm64MainApi"("io.ktor:ktor-client-darwin:2.3.12")
        "iosX64MainApi"("io.ktor:ktor-client-darwin:2.3.12")
    }
}
