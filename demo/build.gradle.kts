import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin {
    compilerOptions { jvmTarget = JvmTarget.JVM_17 }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

application { mainClass = "com.offlinewardrobe.demo.MainKt" }

tasks.named<JavaExec>("run") {
    workingDir = rootDir
    systemProperty("java.awt.headless", "true")
}

dependencies {
    implementation(project(":core"))
}
