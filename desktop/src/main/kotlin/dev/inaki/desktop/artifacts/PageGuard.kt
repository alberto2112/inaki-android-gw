package dev.inaki.desktop.artifacts

import com.sun.jna.Callback
import com.sun.jna.Function
import com.sun.jna.Pointer
import dev.inaki.desktop.mac.ObjectiveC
import dev.inaki.desktop.mac.ObjectiveC.selector
import dev.inaki.desktop.mac.onMac

/**
 * Keeps the microphone and the camera from every page on the Mac. Once the app may use the microphone, a
 * web view gives it to any page that asks without a word to the person, and Nucleus has no say in it there;
 * on the other systems it already refuses.
 */
internal object PageGuard {
    /** Told once, before the first page. It throws when it cannot protect them: then none may be shown. */
    fun install() = installed

    private val installed: Unit by lazy {
        if (!onMac) return@lazy
        val guard = delegate
        // Whoever sets another one later sets the guard: there is no page without it.
        replace("setUIDelegate:") { before, view, selector, _ -> before.invokeVoid(arrayOf(view, selector, guard)) }
        // Every web view is given this delegate before it loads anything: the other one goes along with it.
        replace("setNavigationDelegate:") { before, view, selector, given ->
            ObjectiveC.send(view, "setUIDelegate:", guard)
            before.invokeVoid(arrayOf(view, selector, given))
        }
    }

    /** Puts [other] in the place of the method [name] of every web view, with what was there before. */
    private fun replace(name: String, other: (before: Function, view: Pointer, selector: Pointer, given: Pointer?) -> Unit) {
        val method = checkNotNull(
            ObjectiveC.function("class_getInstanceMethod").invokePointer(arrayOf(ObjectiveC.type("WebKit", "WKWebView"), selector(name))),
        ) { "The web view changed" }
        val before = Function.getFunction(ObjectiveC.function("method_getImplementation").invokePointer(arrayOf(method)))
        val code = object : SetDelegate {
            override fun invoke(view: Pointer, selector: Pointer, given: Pointer?) = other(before, view, selector, given)
        }
        ObjectiveC.function("method_setImplementation").invokePointer(arrayOf(method, ObjectiveC.pointerTo(code)))
    }

    /** Answers what the pages ask for. */
    internal val delegate: Pointer by lazy {
        val type = checkNotNull(
            ObjectiveC.function("objc_allocateClassPair")
                .invokePointer(arrayOf(ObjectiveC.type("Foundation", "NSObject"), "InakiPageGuard", 0L)),
        ) { "There is another guard" }
        val refuse = object : Ask {
            override fun invoke(self: Pointer, selector: Pointer, view: Pointer?, origin: Pointer?, frame: Pointer?, kind: Long, answer: Pointer) =
                ObjectiveC.call(answer, DENY)
        }
        ObjectiveC.function("class_addMethod").invokeInt(arrayOf(type, selector(ASKED), ObjectiveC.pointerTo(refuse), "v@:@@@q@?"))
        ObjectiveC.function("objc_registerClassPair").invokeVoid(arrayOf(type))
        checkNotNull(ObjectiveC.send(type, "new"))
    }

    internal const val ASKED = "webView:requestMediaCapturePermissionForOrigin:initiatedByFrame:type:decisionHandler:"

    /** `WKPermissionDecisionDeny`. */
    internal const val DENY = 2L

    private interface SetDelegate : Callback {
        fun invoke(view: Pointer, selector: Pointer, given: Pointer?)
    }

    private interface Ask : Callback {
        fun invoke(self: Pointer, selector: Pointer, view: Pointer?, origin: Pointer?, frame: Pointer?, kind: Long, answer: Pointer)
    }
}
