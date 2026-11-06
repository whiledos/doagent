plugins {
    application
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("io.sigpipe:jbsdiff:1.0")
    implementation("org.apache.commons:commons-compress:1.28.0")
}

application {
    mainClass = "PatchTool"
}
