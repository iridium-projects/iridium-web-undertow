plugins {
    alias(libs.plugins.iridium.component)
    alias(libs.plugins.iridium.test)
}

iridiumComponent {
    provides.set("web-server")
}

dependencies {
    implementation(libs.undertow.core)
    api(libs.slf4j.jul)
}

repositories {
    maven {
        url = uri("https://nexus.int.yyuh.de/repository/maven-public")
    }
    maven {
        url = uri("https://nexus.int.yyuh.de/repository/maven-snapshots")
    }
}

extensions.configure<org.gradle.api.publish.PublishingExtension> {
    repositories.clear()
    repositories {
        maven {
            name = "nexusDeploy"
            url = uri(
                if (version.toString().endsWith("-SNAPSHOT")) {
                    "https://nexus.int.yyuh.de/repository/maven-snapshots"
                } else {
                    "https://nexus.int.yyuh.de/repository/maven-releases"
                },
            )
            credentials(org.gradle.api.artifacts.repositories.PasswordCredentials::class.java) {
                username = providers.gradleProperty("nexusUsername").orNull
                password = providers.gradleProperty("nexusPassword").orNull
            }
        }
    }
}

tasks.withType(org.gradle.api.publish.maven.tasks.PublishToMavenRepository::class.java).configureEach {
    enabled = repository.name == "nexusDeploy"
}
