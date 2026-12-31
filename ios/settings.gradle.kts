// Copyright (C) 2026 YAi. All rights reserved.
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}
rootProject.name = "YAiPlayerCore"
include("model", "common", "m3u", "xtream", "stalker", "xmltv", "audio", "features", "shared")
