// Copyright (C) 2026 YAi. All rights reserved.
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.konan.target.Family

kotlin {
    targets.withType(KotlinNativeTarget::class.java).configureEach {
        if (konanTarget.family == Family.IOS) {
            binaries.framework {
                baseName = "YAiCore"
                isStatic = true
                export(project(":model"))
                export(project(":common"))
                export(project(":m3u"))
                export(project(":xtream"))
                export(project(":stalker"))
                export(project(":xmltv"))
                export(project(":features"))
                export(project(":audio"))
            }
        }
    }
    sourceSets {
        commonMain.dependencies {
            api(project(":model"))
            api(project(":common"))
            api(project(":m3u"))
            api(project(":xtream"))
            api(project(":stalker"))
            api(project(":xmltv"))
            api(project(":features"))
            api(project(":audio"))
        }
    }
}
