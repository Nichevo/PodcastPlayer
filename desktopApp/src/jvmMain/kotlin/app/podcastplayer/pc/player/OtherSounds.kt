package app.podcastplayer.pc.player

import com.sun.jna.ptr.FloatByReference
import com.sun.jna.ptr.IntByReference

/**
 * Which other programs are making a sound right now, as Windows' volume mixer knows it. Only how loud
 * each one is gets read, never what it plays. Always asked from the same thread.
 */
internal object OtherSounds {
    /** One program's place in the volume mixer. */
    data class Session(val pid: Long, val loudness: Float, val muted: Boolean, val windowsOwn: Boolean)

    /** Why Windows couldn't tell, the last time that it was asked. */
    @Volatile var problem: String? = null
        private set
    private val windows = System.getProperty("os.name").startsWith("Windows")
    private val began = ThreadLocal.withInitial { Com.ole("CoInitializeEx").invokeInt(arrayOf(null, 0)) }
    private val me = ProcessHandle.current().pid()

    /** The names of programs that can be heard, without this one and Windows' own pings; null if there's no telling. */
    fun now(): Set<String>? {
        if (!windows) return null
        return runCatching { sessions() }.onFailure { problem = it.toString() }.getOrNull()
            ?.filter { it.pid != me && !it.windowsOwn && !it.muted && it.loudness > QUIET }?.mapTo(HashSet()) { name(it.pid) }
            ?.also { problem = null }
    }

    /** Everything in the mixer, for every speaker and headset that's connected. */
    fun sessions(): List<Session> {
        began.get()
        return Com.make(DEVICES, DEVICES_SIDE).use { all ->
            // 0: what plays sound (not microphones). 1: only what's connected and switched on.
            all.get(LIST_DEVICES, 0, 1).use { devices ->
                List(count(devices)) { i -> runCatching { devices.get(ITEM, i).use(::sessionsOf) }.getOrDefault(emptyList()) }.flatten()
            }
        }
    }

    private fun count(list: Com) = IntByReference().also { list.must(COUNT, it) }.value

    private fun sessionsOf(device: Com): List<Session> =
        device.get(ACTIVATE, Com.guid(SESSION_MANAGER), 1 or 2 or 4, null).use { manager ->
            manager.get(LIST_SESSIONS).use { list ->
                List(count(list)) { i -> runCatching { list.get(ITEM, i).use(::session) }.getOrNull() }.filterNotNull()
            }
        }

    private fun session(s: Com): Session? {
        val pid = IntByReference()
        val own = s.side(SESSION)?.use { it.must(PROCESS_ID, pid); it.call(IS_SYSTEM_SOUNDS) == 0 } ?: return null
        val loud = FloatByReference()
        s.side(METER)?.use { it.must(PEAK, loud) } ?: return null
        val muted = IntByReference()
        s.side(VOLUME)?.use { it.call(IS_MUTED, muted) }
        return Session(pid.value.toLong() and 0xFFFFFFFFL, loud.value, muted.value != 0, own)
    }

    private fun name(pid: Long): String = title(ProcessHandle.of(pid).flatMap { it.info().command() }.orElse(""))

    /** A program's name for people, from its file. */
    fun title(command: String): String {
        val file = command.substringAfterLast('\\').substringAfterLast('/')
        val plain = if (file.lowercase().endsWith(".exe")) file.dropLast(4) else file
        return KNOWN[plain.lowercase()] ?: plain.replaceFirstChar { it.uppercase() }.ifBlank { "Another program" }
    }

    private val KNOWN = mapOf(
        "msedge" to "Edge", "msedgewebview2" to "Edge WebView", "ms-teams" to "Teams", "vlc" to "VLC", "obs64" to "OBS", "mpc-hc64" to "MPC-HC",
        "microsoft.media.player" to "Media Player", "wmplayer" to "Windows Media Player", "applicationframehost" to "A Windows app", "whatsapp.root" to "WhatsApp",
    )

    /** About -60 dB: below this nobody hears anything. */
    private const val QUIET = 0.001f

    private const val DEVICES = "BCDE0395-E52F-467C-8E3D-C4579291692E"
    private const val DEVICES_SIDE = "A95664D2-9614-4F35-A746-DE8DB63617E6"
    private const val SESSION_MANAGER = "77AA99A0-1BD6-484F-8BC7-2C654C9A9B6F"
    private const val SESSION = "BFB7FF88-7239-4FC9-8FA2-07C950BE9C6D"
    private const val METER = "C02216F6-8C67-4B5B-9D00-D008E73E0064"
    private const val VOLUME = "87CE5498-68D6-44E5-9215-6DA47EF883D8"

    // The places in each object's table, in the order of Windows' own headers.
    private const val LIST_DEVICES = 3
    private const val COUNT = 3
    private const val ITEM = 4
    private const val ACTIVATE = 3
    private const val LIST_SESSIONS = 5
    private const val PROCESS_ID = 14
    private const val IS_SYSTEM_SOUNDS = 15
    private const val PEAK = 3
    private const val IS_MUTED = 6
}
