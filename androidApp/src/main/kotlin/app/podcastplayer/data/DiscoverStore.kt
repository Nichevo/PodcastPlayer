package app.podcastplayer.data

import android.content.Context
import app.podcastplayer.core.feed.ParsedPodcast
import app.podcastplayer.core.discovery.DiscoverChoices
import app.podcastplayer.core.discovery.ShowMeta
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Small private preferences files on the phone: per-show feed details (kept outside the
 * database so no schema change is needed) and the choices made on Discover and tidy-up.
 */
class DiscoverStore(context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    private val metaPrefs = context.getSharedPreferences("show_meta", Context.MODE_PRIVATE)
    private val prefs = context.getSharedPreferences("discover", Context.MODE_PRIVATE)
    private val metaSerializer = MapSerializer(Long.serializer(), ShowMeta.serializer())

    private val metaState = MutableStateFlow(
        runCatching { json.decodeFromString(metaSerializer, metaPrefs.getString(META, null) ?: "{}") }.getOrDefault(emptyMap())
    )
    private val choiceState = MutableStateFlow(
        runCatching { json.decodeFromString(DiscoverChoices.serializer(), prefs.getString(CHOICES, null) ?: "{}") }.getOrDefault(DiscoverChoices())
    )

    val meta: StateFlow<Map<Long, ShowMeta>> = metaState.asStateFlow()
    val choices: StateFlow<DiscoverChoices> = choiceState.asStateFlow()

    fun hasMeta(podcastId: Long): Boolean = podcastId in metaState.value

    @Synchronized
    fun setMeta(podcastId: Long, parsed: ParsedPodcast) {
        val m = ShowMeta(parsed.categories, parsed.podroll)
        if (metaState.value[podcastId] == m) return
        metaState.value = metaState.value + (podcastId to m)
        metaPrefs.edit().putString(META, json.encodeToString(metaSerializer, metaState.value)).apply()
    }

    @Synchronized
    fun forget(podcastId: Long) {
        if (podcastId in metaState.value) {
            metaState.value = metaState.value - podcastId
            metaPrefs.edit().putString(META, json.encodeToString(metaSerializer, metaState.value)).apply()
        }
        if (podcastId in choiceState.value.kept) updateChoices { it.copy(kept = it.kept - podcastId) }
    }

    @Synchronized
    fun updateChoices(transform: (DiscoverChoices) -> DiscoverChoices) {
        val after = transform(choiceState.value)
        if (after == choiceState.value) return
        choiceState.value = after
        prefs.edit().putString(CHOICES, json.encodeToString(DiscoverChoices.serializer(), after)).apply()
    }

    private companion object {
        const val META = "meta_v1"
        const val CHOICES = "choices_v1"
    }
}
