package app.podcastplayer.pc.player

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import java.util.UUID

/** Windows' own objects (COM), used through the table of functions that each starts with. */
internal class Com(private val at: Pointer) {
    fun call(place: Int, vararg args: Any?): Int = Function.getFunction(at.getPointer(0).getPointer(place * Native.POINTER_SIZE.toLong())).invokeInt(arrayOf(at, *args))
    fun must(place: Int, vararg args: Any?) { val r = call(place, *args); check(r >= 0) { "Windows' function $place gave ${Integer.toHexString(r)}" } }
    /** The object that function [place] gives back after [args]. */
    fun get(place: Int, vararg args: Any?): Com = PointerByReference().let { must(place, *args, it); Com(it.value) }
    /** The same object seen from another side, or null if it hasn't got that one. */
    fun side(id: String): Com? = PointerByReference().let { if (call(0, guid(id), it) >= 0 && it.value != null) Com(it.value) else null }
    fun release() { call(2) }

    companion object {
        fun ole(name: String): Function = Function.getFunction("ole32", name)

        fun make(kind: String, side: String): Com {
            val made = PointerByReference()
            val r = ole("CoCreateInstance").invokeInt(arrayOf(guid(kind), null, 1 or 2 or 4, guid(side), made))
            check(r >= 0) { "Windows gave ${Integer.toHexString(r)}" }
            return Com(made.value)
        }

        fun guid(id: String) = Memory(16).apply { write(0, bytes(id), 0, 16) }

        /** An id the way Windows keeps it: the first three parts back to front, the rest as written. */
        fun bytes(id: String): ByteArray {
            val u = UUID.fromString(id)
            val b = ByteArray(16) { i -> ((if (i < 8) u.mostSignificantBits else u.leastSignificantBits) ushr (56 - 8 * (i % 8))).toByte() }
            return byteArrayOf(b[3], b[2], b[1], b[0], b[5], b[4], b[7], b[6]) + b.copyOfRange(8, 16)
        }
    }
}

internal inline fun <T> Com.use(block: (Com) -> T): T = try { block(this) } finally { release() }
