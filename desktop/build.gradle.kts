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

compose.resources {
    packageOfResClass = "dev.inaki.desktop.resources"
}

dependencies {
    implementation(project(":core"))
    implementation(project(":shared"))
    implementation(libs.compose.desktop.ui)
    implementation(libs.compose.desktop.foundation)
    implementation(libs.compose.desktop.material3)
    implementation(libs.compose.desktop.resources)
    implementation(libs.nucleus.application)
    implementation(libs.nucleus.window.material3)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.sqlite.bundled)
    implementation(libs.jna.platform)
    ksp(libs.androidx.room.compiler)

    testImplementation(testFixtures(project(":shared")))
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.okhttp.tls)
    testImplementation(libs.compose.desktop.ui.test)
    testImplementation(compose.desktop.currentOs)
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

/**
 * The app for this Mac, signed with a development certificate. The Keychain tells apps by their
 * signature: with this one it keeps recognising Iñaki after every build, instead of asking again.
 * Another certificate: `-Pinaki.mac.identity=<name or hash>`.
 */
tasks.register<Exec>("signedApp") {
    dependsOn("createDistributable")
    val built = layout.buildDirectory.dir("compose/binaries/main/app/Inaki.app")
    val signed = layout.buildDirectory.dir("signed/Inaki.app")
    val entitlements = layout.projectDirectory.file("macos/entitlements.plist")
    val identity = providers.gradleProperty("inaki.mac.identity").orElse("Apple Development")
    commandLine(
        "/bin/sh", "-ec",
        """
        rm -rf "$2" && mkdir -p "$(dirname "$2")" && cp -R "$1" "$2"
        codesign --force --deep --options runtime --entitlements "$3" --sign "$4" "$2"
        codesign --verify --deep --strict "$2"
        """.trimIndent(),
        "sign", built.get().asFile.path, signed.get().asFile.path, entitlements.asFile.path, identity.get(),
    )
}
