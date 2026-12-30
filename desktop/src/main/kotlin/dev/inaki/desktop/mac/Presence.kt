package dev.inaki.desktop.mac

import com.sun.jna.Callback
import com.sun.jna.Pointer
import com.sun.jna.platform.mac.CoreFoundation.CFStringRef
import dev.inaki.desktop.mac.ObjectiveC.selector

/** Whether anybody is at the Mac and with the app, and the app awake while nobody looks at it. */
internal object Presence {
    /**
     * Tells [onChange] when the screen goes off or is locked or another app comes to the front, and
     * when none is so any more; and [onFullScreenLeft] when a window is back from full screen. Once,
     * on the main thread.
     */
    fun watch(onChange: (away: Boolean) -> Unit, onFullScreenLeft: () -> Unit, inFront: Boolean = inFront()) {
        val off = mutableSetOf<String>()
        fun change(what: String, now: Boolean) {
            if (now) off += what else off -= what
            onChange(off.isNotEmpty())
        }
        val told = mapOf(
            LOCKED to { change("locked", true) },
            UNLOCKED to { change("locked", false) },
            SCREENS_OFF to { change("dark", true) },
            SCREENS_ON to { change("dark", false) },
            BEHIND to { change("behind", true) },
            IN_FRONT to { change("behind", false) },
            FULL_SCREEN_LEFT to onFullScreenLeft,
        )
        val observer = observer { told[it]?.invoke() }
        val everyone = checkNotNull(ObjectiveC.send(ObjectiveC.type("Foundation", "NSDistributedNotificationCenter"), "defaultCenter"))
        // At once: an app that is not in use would be told when it is again.
        for (name in listOf(LOCKED, UNLOCKED)) {
            ObjectiveC.send(everyone, "addObserver:selector:name:object:suspensionBehavior:", observer, selector(TOLD), text(name), null, DELIVER_IMMEDIATELY)
        }
        val workspace = checkNotNull(ObjectiveC.send(workspace(), "notificationCenter"))
        for (name in listOf(SCREENS_OFF, SCREENS_ON)) ObjectiveC.send(workspace, "addObserver:selector:name:object:", observer, selector(TOLD), text(name), null)
        for (name in listOf(BEHIND, IN_FRONT, FULL_SCREEN_LEFT)) ObjectiveC.send(center(), "addObserver:selector:name:object:", observer, selector(TOLD), text(name), null)
        // Opened behind another app, its window says it is in use until it is for the first time.
        if (!inFront) change("behind", true)
    }

    private fun inFront(): Boolean {
        val app = checkNotNull(ObjectiveC.send(ObjectiveC.type("AppKit", "NSRunningApplication"), "currentApplication"))
        // A BOOL is one byte: what comes with it means nothing.
        return ObjectiveC.function("objc_msgSend").invokeInt(ObjectiveC.message(app, "isActive")) and 0xFF != 0
    }

    /**
     * Keeps macOS from putting the app to nap while its window is out of sight: messages would arrive
     * late. The Mac sleeps when it wants to all the same.
     */
    fun stayAwake() {
        val process = checkNotNull(ObjectiveC.send(ObjectiveC.type("Foundation", "NSProcessInfo"), "processInfo"))
        val activity = ObjectiveC.send(process, "beginActivityWithOptions:reason:", AWAKE_BUT_MAY_SLEEP, text("Waiting for messages"))
        activity?.let { ObjectiveC.send(it, "retain") }
    }

    internal fun center(): Pointer = checkNotNull(ObjectiveC.send(ObjectiveC.type("Foundation", "NSNotificationCenter"), "defaultCenter"))

    internal fun workspace(): Pointer = checkNotNull(ObjectiveC.send(ObjectiveC.type("AppKit", "NSWorkspace"), "sharedWorkspace"))

    /** Never released: these live as long as the app. */
    internal fun text(text: String): Pointer = CFStringRef.createCFString(text).pointer

    /** An object that hands [tell] the name of what it is told. */
    private fun observer(tell: (name: String) -> Unit): Pointer {
        val type = checkNotNull(
            ObjectiveC.function("objc_allocateClassPair")
                .invokePointer(arrayOf(ObjectiveC.type("Foundation", "NSObject"), "InakiPresence", 0L)),
        ) { "It is being watched already" }
        val code = object : Told {
            override fun invoke(self: Pointer, selector: Pointer, notification: Pointer) {
                ObjectiveC.send(notification, "name")?.let { tell(CFStringRef(it).stringValue()) }
            }
        }
        ObjectiveC.function("class_addMethod").invokeInt(arrayOf(type, selector(TOLD), ObjectiveC.pointerTo(code), "v@:@"))
        ObjectiveC.function("objc_registerClassPair").invokeVoid(arrayOf(type))
        return checkNotNull(ObjectiveC.send(type, "new"))
    }

    private interface Told : Callback {
        fun invoke(self: Pointer, selector: Pointer, notification: Pointer)
    }

    private const val TOLD = "told:"
    private const val LOCKED = "com.apple.screenIsLocked"
    private const val UNLOCKED = "com.apple.screenIsUnlocked"
    internal const val SCREENS_OFF = "NSWorkspaceScreensDidSleepNotification"
    internal const val SCREENS_ON = "NSWorkspaceScreensDidWakeNotification"

    internal const val BEHIND = "NSApplicationDidResignActiveNotification"
    internal const val IN_FRONT = "NSApplicationDidBecomeActiveNotification"
    internal const val FULL_SCREEN_LEFT = "NSWindowDidExitFullScreenNotification"

    /** `NSNotificationSuspensionBehaviorDeliverImmediately`. */
    private const val DELIVER_IMMEDIATELY = 4L

    /** `NSActivityUserInitiatedAllowingIdleSystemSleep`. */
    private const val AWAKE_BUT_MAY_SLEEP = 0x00EFFFFFL
}
