import dev.nucleusframework.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.desktop)
    alias(libs.plugins.nucleus)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.room)
}

kotlin {
    jvmToolchain(21)
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(project(":core"))
    implementation(project(":shared"))
    implementation(libs.compose.desktop.ui)
    implementation(libs.compose.desktop.foundation)
    implementation(libs.compose.desktop.material3)
    implementation(libs.nucleus.application)
    implementation(libs.nucleus.window.material3)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.sqlite.bundled)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
}

nucleus.application {
    mainClass = "dev.inaki.desktop.MainKt"
    nativeDistributions {
        targetFormats(TargetFormat.Dmg)
        packageName = "Inaki"
        packageVersion = "1.0.0"
        macOS {
            bundleID = "es.albertohernandez.inaki.desktop"
        }
    }
}
