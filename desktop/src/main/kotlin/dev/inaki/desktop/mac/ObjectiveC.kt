package dev.inaki.desktop.mac

import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import java.util.concurrent.CopyOnWriteArrayList

/** What the app asks of the frameworks of macOS that no library here covers. */
internal object ObjectiveC {
    private val runtime = NativeLibrary.getInstance("objc")
    private val word = Native.POINTER_SIZE.toLong()

    /** Whatever the system may call or read later, where the collector does not look. */
    private val kept = CopyOnWriteArrayList<Any>()

    fun function(name: String): Function = runtime.getFunction(name)

    /** The class [name] of [framework]. */
    fun type(framework: String, name: String): Pointer {
        NativeLibrary.getInstance(framework)
        return checkNotNull(function("objc_getClass").invokePointer(arrayOf(name))) { "No $name in $framework" }
    }

    fun selector(name: String): Pointer = function("sel_registerName").invokePointer(arrayOf(name))

    /** The arguments of a message to [receiver], for [function] `objc_msgSend`. */
    fun message(receiver: Pointer, selector: String, vararg arguments: Any?): Array<Any?> = arrayOf(receiver, selector(selector), *arguments)

    fun send(receiver: Pointer, selector: String, vararg arguments: Any?): Pointer? =
        function("objc_msgSend").invokePointer(message(receiver, selector, *arguments))

    /** [code] as something the system calls. It is kept for as long as the app runs: for what is made once. */
    fun pointerTo(code: Callback): Pointer = CallbackReference.getFunctionPointer(code).also { kept += code }

    /** [code] as a block, whose first argument is the block itself. Kept like the rest. */
    fun blockOf(code: Callback): Pointer {
        val descriptor = Memory(2 * word).apply {
            setLong(0, 0)
            setLong(word, 4 * word)
        }
        val block = Memory(4 * word).apply {
            setPointer(0, NativeLibrary.getInstance("System").getGlobalVariableAddress("_NSConcreteGlobalBlock"))
            setInt(word, BLOCK_IS_GLOBAL)
            setInt(word + 4, 0)
            setPointer(2 * word, pointerTo(code))
            setPointer(3 * word, descriptor)
        }
        kept.add(descriptor)
        kept.add(block)
        return block
    }

    /** Calls a [block] the system handed over. */
    fun call(block: Pointer, vararg arguments: Any) = Function.getFunction(block.getPointer(2 * word)).invokeVoid(arrayOf(block, *arguments))

    private const val BLOCK_IS_GLOBAL = 1 shl 28
}

internal val onMac = System.getProperty("os.name").startsWith("Mac")
