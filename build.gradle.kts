plugins {
    kotlin("jvm") version "2.0.21"
    id("com.github.johnrengelman.shadow") version "8.1.1"
    application
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.postgresql:postgresql:42.7.5")
    implementation("org.json:json:20240303")
}

kotlin {
    jvmToolchain(17)
}

application {
    mainClass.set("ServerKt")
}

tasks.shadowJar {
    archiveBaseName.set("srandam-backend")
    archiveClassifier.set("")
    archiveVersion.set("")
    mergeServiceFiles()
}
