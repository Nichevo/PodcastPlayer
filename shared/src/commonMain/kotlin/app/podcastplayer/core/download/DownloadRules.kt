package app.podcastplayer.core.download

import kotlinx.serialization.Serializable

/** Which networks automatic downloads may use. */
@Serializable
enum class NetworkPolicy { WIFI_ONLY, WIFI_AND_CELLULAR, NEVER }

@Serializable
data class DownloadSettings(
    val network: NetworkPolicy = NetworkPolicy.WIFI_ONLY,
    val requireCharging: Boolean = false,
    /** Latest N episodes of each podcast to keep downloaded. */
    val keepLatestPerPodcast: Int = 3,
    /** Total space the app may use for audio, in bytes. */
    val storageCapBytes: Long = 10L * 1024 * 1024 * 1024,
    /** The app never fills the device below this much free space. */
    val minFreeBytes: Long = 2L * 1024 * 1024 * 1024,
    /** Ask before a single download larger than this on cellular. */
    val largeDownloadWarnBytes: Long = 200L * 1024 * 1024,
    val deleteAfterPlayed: Boolean = true,
    val keepFavourites: Boolean = true,
)

/** Per-podcast overrides; null means "use the global setting". */
@Serializable
data class PodcastDownloadOverrides(
    val autoDownload: Boolean = true,
    val network: NetworkPolicy? = null,
    val keepLatest: Int? = null,
)

enum class Network { NONE, WIFI, CELLULAR }

enum class DownloadDecision { NOW, WAIT_FOR_WIFI, WAIT_FOR_CHARGING, NOT_ALLOWED }

object DownloadRules {

    /**
     * Whether an episode may download right now.
     * [userOverride] is the per-episode "Get now" button: it downloads once on any network.
     */
    fun decide(
        settings: DownloadSettings,
        overrides: PodcastDownloadOverrides?,
        network: Network,
        charging: Boolean,
        userOverride: Boolean,
    ): DownloadDecision {
        if (network == Network.NONE) return DownloadDecision.WAIT_FOR_WIFI
        if (userOverride) return DownloadDecision.NOW
        val policy = overrides?.network ?: settings.network
        if (policy == NetworkPolicy.NEVER) return DownloadDecision.NOT_ALLOWED
        if (policy == NetworkPolicy.WIFI_ONLY && network != Network.WIFI) return DownloadDecision.WAIT_FOR_WIFI
        if (settings.requireCharging && !charging) return DownloadDecision.WAIT_FOR_CHARGING
        return DownloadDecision.NOW
    }

    fun keepLatestFor(settings: DownloadSettings, overrides: PodcastDownloadOverrides?): Int =
        (overrides?.keepLatest ?: settings.keepLatestPerPodcast).coerceAtLeast(0)
}
