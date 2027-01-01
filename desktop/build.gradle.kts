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
    implementation(libs.dbus.java.core)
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
        // The one of the Mac is made by macInstaller, from the signed app.
        targetFormats(TargetFormat.Deb, TargetFormat.Pacman)
        packageName = "Inaki"
        // Raised with each version that is installed, with its notes in CHANGELOG.md. A Mac takes none under 1.
        packageVersion = "1.0.5"
        description = "Client of the Inaki gateway"
        homepage = "https://github.com/alberto2112/inaki-clients"
        // Dates in the person's language: without it the packaged Java only knows English.
        modules("jdk.localedata")
        // The audio player loads this one even for local files, and never opens them without it.
        modules("jdk.httpserver")
        // The file dialogs of Linux, which talk to the desktop over D-Bus, close the app without it.
        modules("jdk.security.auth")
        linux {
            // The command it is opened with. "inaki" alone is the one of the gateway.
            packageName = "inaki-desktop"
            // The menu shows the name of the app, not the one of the command. It counts for every kind of package.
            appImage { desktopEntries = mapOf("Name" to "Inaki") }
            iconFile.set(rootProject.layout.projectDirectory.file("art/app-icon/inaki_android_512x512.png"))
            debMaintainer = "alberto2112 <alberto2112@users.noreply.github.com>"
            menuGroup = "Network;InstantMessaging;"
            debDepends = listOf(
                // The keyring, the pages of the artifacts, and opening files and links.
                "libsecret-1-0", "libwebkit2gtk-4.1-0", "xdg-utils",
                // Audio. The voice notes recorded on a phone are AAC, which needs libav.
                "gstreamer1.0-plugins-good", "gstreamer1.0-libav", "libasound2t64 | libasound2",
                // The windows of Java, which the others do not bring.
                "libgl1", "libegl1", "libxtst6",
            )
            // The same ones, as Arch calls them.
            pacmanDepends = listOf(
                "libsecret", "webkit2gtk-4.1", "xdg-utils",
                "gst-plugins-good", "gst-libav", "alsa-lib",
                "libglvnd", "libxtst",
            )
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

/** The installer for this Mac: the signed app, to be dragged to Applications. */
tasks.register<Exec>("macInstaller") {
    dependsOn("signedApp")
    val signed = layout.buildDirectory.dir("signed/Inaki.app")
    val contents = layout.buildDirectory.dir("installer")
    val installer = layout.buildDirectory.file("Inaki-${nucleus.application.nativeDistributions.packageVersion}-arm64.dmg")
    commandLine(
        "/bin/sh", "-ec",
        """
        rm -rf "$2" && mkdir -p "$2" && cp -R "$1" "$2/" && ln -s /Applications "$2/Applications"
        hdiutil create -quiet -ov -volname Inaki -srcfolder "$2" -format UDZO "$3"
        rm -rf "$2"
        hdiutil verify -quiet "$3"
        """.trimIndent(),
        "installer", signed.get().asFile.path, contents.get().asFile.path, installer.get().asFile.path,
    )
}
