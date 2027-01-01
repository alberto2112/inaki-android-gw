package dev.inaki.desktop.linux

import java.io.Closeable
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.matchrules.DBusMatchRuleBuilder
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant

/** `org.freedesktop.portal.Screenshot`. */
@DBusInterfaceName("org.freedesktop.portal.Screenshot")
interface PortalScreenshot : DBusInterface {
    @Suppress("FunctionName")
    fun Screenshot(parentWindow: String, options: Map<String, Variant<*>>): DBusPath
}

/** `org.freedesktop.portal.Request`: what was asked of a portal, which answers later. */
@DBusInterfaceName("org.freedesktop.portal.Request")
interface PortalRequest : DBusInterface {
    /** [response] is 0 when it was done. */
    class Response(path: String, val response: UInt32, val results: Map<String, Variant<*>>) : DBusSignal(path, response, results)
}

/**
 * The way to capture the screen under Wayland. The desktop asks the person the first time, and
 * remembers what they said.
 */
internal class ScreenshotPortal(private val connect: () -> DBusConnection) {
    /** The address of the picture, or null when the desktop or the person refused it. */
    fun take(waitSeconds: Long): String? {
        connect().use { bus ->
            val token = "inaki_" + UUID.randomUUID().toString().replace("-", "")
            // Known beforehand: the answer may come before the one to the call.
            val request = "/org/freedesktop/portal/desktop/request/${bus.uniqueName.drop(1).replace('.', '_')}/$token"
            val answer = CompletableFuture<PortalRequest.Response>()
            val rule = DBusMatchRuleBuilder.create().withType(PortalRequest.Response::class.java).withPath(request).build()
            bus.addSigHandler<PortalRequest.Response>(rule) { answer.complete(it) }.use {
                bus.getRemoteObject(NAME, PATH, PortalScreenshot::class.java)
                    .Screenshot("", mapOf("handle_token" to Variant(token), "interactive" to Variant(false)))
                val said = answer.get(waitSeconds, TimeUnit.SECONDS)
                return if (said.response.toInt() == 0) said.results["uri"]?.value as? String else null
            }
        }
    }

    companion object {
        const val NAME = "org.freedesktop.portal.Desktop"
        const val PATH = "/org/freedesktop/portal/desktop"
    }
}
