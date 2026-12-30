// Reading and summing up without Android, so tests run on any machine.
plugins {
    id("org.jetbrains.kotlin.jvm")
}

kotlin {
    compilerOptions.jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    testImplementation("junit:junit:4.13.2")
}

// What app and server have to agree on.
tasks.withType<Test>().configureEach {
    val vectors = rootDir.resolve("vectors")
    inputs.dir(vectors)
    systemProperty("vectors", vectors.path)
}
