pluginManagement {
    repositories {
        mavenLocal()
        maven("https://maven.iridium4j.io/releases")
        maven("https://artifacts.int.yyuh.de/repository/maven-public")
        gradlePluginPortal()
    }
}

plugins {
    id("iridium.settings") version "27.0.0"
}

rootProject.name = "iridium-web-undertow"
