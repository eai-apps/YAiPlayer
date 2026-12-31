// Copyright (C) 2026 YAi. All rights reserved.
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

plugins {
    kotlin("jvm") version "2.0.21" apply false
    kotlin("multiplatform") version "2.0.21" apply false
}

/** Модули ядра, чей код уже в commonMain (уже перенесены). */
val commonModules = setOf("model", "audio")

subprojects {
    // Ядро — Kotlin Multiplatform сейчас цель jvm,
    // код переносится в commonMain по модулям; цели iOS добавим, когда начнём iPhone/iPad.
    apply(plugin = "org.jetbrains.kotlin.multiplatform")

    group = "com.yai.player.core"
    version = "0.2.0"

    extensions.configure<KotlinMultiplatformExtension> {
        jvm {
            compilerOptions.jvmTarget.set(JvmTarget.JVM_11)
        }
        // Модули, уже перенесённые в commonMain, собираются ещё и под linuxX64: это проверка, что в общем коде
        // нет вызовов только для JVM. Когда начнём iPhone, здесь же появятся iosArm64/iosSimulatorArm64.
        if (project.name in commonModules) linuxX64()
        // Apple-цели собираются только на macOS: на Linux их объявление ломает конфигурацию Gradle.
        val mac = System.getProperty("os.name").orEmpty().contains("Mac", ignoreCase = true)
        if (mac) {
            iosArm64()
            iosSimulatorArm64()
            // macos-15-intel собирает симулятор под x86_64, поэтому нужна и цель iosX64.
            iosX64()
            // Промежуточный iosMain нужен каталогам src/iosMain. Шаблон иерархии
            // на этих модулях его не создаёт: иначе iosMainApi не находится.
            val commonMain = sourceSets.getByName("commonMain")
            val iosMain = sourceSets.maybeCreate("iosMain")
            iosMain.dependsOn(commonMain)
            sourceSets.getByName("iosArm64Main").dependsOn(iosMain)
            sourceSets.getByName("iosSimulatorArm64Main").dependsOn(iosMain)
            sourceSets.getByName("iosX64Main").dependsOn(iosMain)
        }
    }
    // Общие тесты идут и на JVM, и на iOS: там другой Regex и другие ошибки.
    if (project.name == "shared") {
        extensions.configure<KotlinMultiplatformExtension> { sourceSets.getByName("commonTest").dependencies { implementation(kotlin("test")) } }
    }
    tasks.withType<Test>().configureEach {
        useJUnit()
        testLogging { events("failed", "skipped") }
    }

    dependencies {
        "jvmTestImplementation"("junit:junit:4.13.2")
        // модулям без сети (audio, local) поддельный сервер не нужен: у них только kotlin-stdlib и JUnit
        if (project.name !in setOf("audio")) {
            "jvmTestImplementation"("com.squareup.okhttp3:mockwebserver:4.12.0")
        }
    }
}
