plugins {
    kotlin("jvm") version "2.0.21"
    id("com.gradleup.shadow") version "9.6.1"
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.postgresql:postgresql:42.7.5")
    implementation("org.json:json:20240303")
}

kotlin {
    jvmToolchain(21)
}

tasks.shadowJar {
    archiveBaseName.set("srandam-backend")
    archiveClassifier.set("")
    archiveVersion.set("")
    mergeServiceFiles()

    manifest {
        attributes["Main-Class"] = "ServerKt"
    }
}
