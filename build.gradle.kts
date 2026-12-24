import cc.asylum.iridium.gradle.model.Slots

plugins {
    alias(iridiumLibs.plugins.iridium.component)
    id("iridium.java")
    id("iridium.publish")
    id("iridium.test")
}

iridiumComponent {
    provides.set(Slots.WEB_SERVER)
}

dependencies {
    implementation(iridiumLibs.undertow.core)
    api(iridiumLibs.slf4j.jul)

    testImplementation(iridiumLibs.avaje.jsonb)
    testAnnotationProcessor(iridiumLibs.avaje.jsonb.generator)
}
