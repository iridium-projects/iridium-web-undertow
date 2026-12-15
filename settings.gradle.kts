pluginManagement {
    repositories {
        mavenLocal()
        maven("https://maven.iridium4j.io/releases")
        maven("https://artifacts.int.yyuh.de/repository/maven-public")
        gradlePluginPortal()
    }
}

plugins {
    id("iridium.settings") version "0.0.1"
}

rootProject.name = "iridium-web-undertow"
