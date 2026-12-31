import dev.nucleusframework.desktop.application.dsl.TargetFormat
import java.util.UUID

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
    implementation(libs.nucleus.webview)
    implementation(libs.nucleus.audio.player)
    implementation(libs.nucleus.media.control)
    implementation(libs.nucleus.notification.macos)
    implementation(libs.nucleus.notification.linux)
    implementation(libs.nucleus.launcher.linux)
    implementation(libs.nucleus.tray)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.sqlite.bundled)
    implementation(libs.jna.platform)
    implementation(libs.coil.compose)
    implementation(libs.filekit.dialogs)
    ksp(libs.androidx.room.compiler)

    testImplementation(testFixtures(project(":shared")))
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.okhttp.tls)
    testImplementation(libs.compose.desktop.ui.test)
    testImplementation(compose.desktop.currentOs)
}

val macBundleId = "es.albertohernandez.inaki.desktop"

nucleus.application {
    mainClass = "dev.inaki.desktop.MainKt"
    nativeDistributions {
        targetFormats(TargetFormat.Dmg)
        packageName = "Inaki"
        packageVersion = "1.0.0"
        // Dates in the person's language: without it the packaged Java only knows English.
        modules("jdk.localedata")
        // The audio player loads this one even for local files, and never opens them without it.
        modules("jdk.httpserver")
        // The file dialogs of Linux, which talk to the desktop over D-Bus, close the app without it.
        modules("jdk.security.auth")
        linux {
            iconFile.set(rootProject.layout.projectDirectory.file("art/app-icon/inaki_android_512x512.png"))
        }
        macOS {
            bundleID = macBundleId
            iconFile.set(layout.projectDirectory.file("macos/Inaki.icns"))
            infoPlist {
                extraKeysRawXml = "<key>NSLocalNetworkUsageDescription</key>" +
                    "<string>Inaki connects to the servers you add on your own network.</string>" +
                    "<key>NSMicrophoneUsageDescription</key><string>Inaki listens only while you record a voice note.</string>"
                localization(
                    "es",
                    mapOf(
                        "NSLocalNetworkUsageDescription" to "Iñaki se conecta a los servidores de su red que usted agregue.",
                        "NSMicrophoneUsageDescription" to "Iñaki solo escucha mientras usted graba una nota de voz.",
                    ),
                )
                localization(
                    "fr",
                    mapOf(
                        "NSLocalNetworkUsageDescription" to "Iñaki se connecte aux serveurs de votre réseau que vous ajoutez.",
                        "NSMicrophoneUsageDescription" to "Iñaki n’écoute que pendant que vous enregistrez un message vocal.",
                    ),
                )
            }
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
        perl -0777 -pi -e 'BEGIN { ${'$'}id = pack("H*", shift) } s/\x1b\0\0\0\x18\0\0\0\K.{16}/${'$'}id/s or die "no LC_UUID"' "$5" "$2/Contents/MacOS/Inaki"
        codesign --force --deep --options runtime --entitlements "$3" --sign "$4" "$2"
        codesign --verify --deep --strict "$2"
        """.trimIndent(),
        "sign", built.get().asFile.path, signed.get().asFile.path, entitlements.asFile.path, identity.get(),
        // Every jpackage launcher has the LC_UUID of the JDK's template, and macOS tells apps apart by it
        // for the local network permission: with a shared one, it blocks this app as if it were another.
        UUID.nameUUIDFromBytes(macBundleId.toByteArray()).toString().replace("-", ""),
    )
}
