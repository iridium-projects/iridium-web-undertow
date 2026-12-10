pluginManagement {
    plugins {
        id("org.gradle.toolchains.foojay-resolver-convention") version "0.10.0"
        id("iridium.dev") version "0.0.5"
    }

    if (settings.rootDir.name != "iridium") {
        val conventions = file("../iridium-conventions")
        if (conventions.resolve("settings.gradle.kts").isFile) {
            includeBuild(conventions)
        }

        val gradle = file("../iridium-gradle")
        if (gradle.resolve("settings.gradle.kts").isFile) {
            includeBuild(gradle)
        }

        val local = file("../iridium-framework")
        if (local.resolve("settings.gradle.kts").isFile) {
            includeBuild(local)
        }
    }

    repositories {
//        maven {
//            url = uri("https://nexus.int.yyuh.de/repository/maven-public")
//        }
//        maven {
//            url = uri("https://nexus.int.yyuh.de/repository/maven-snapshots")
//        }
//        maven {
//            url = uri("https://maven.iridium4j.io/releases")
//        }
        gradlePluginPortal()
    }
}


rootProject.name = "iridium-web-undertow"
