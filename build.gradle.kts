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
