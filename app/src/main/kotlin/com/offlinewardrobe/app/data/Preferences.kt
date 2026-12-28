package com.offlinewardrobe.app.data

import android.content.Context
import com.offlinewardrobe.core.MirrorState
import com.offlinewardrobe.core.Silhouette
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class MotionChoice(val label: String) { SYSTEM("Follow phone setting"), REDUCED("Reduced"), FULL("Full") }

@Serializable
data class Settings(
    val silhouette: Silhouette = Silhouette(),
    val motion: MotionChoice = MotionChoice.SYSTEM,
    val includeDirty: Boolean = false,
)

/** Small on-device settings. The mirror's last state is kept so a restart shows the same mix. */
class Preferences(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _settings = MutableStateFlow(load("settings", Settings.serializer()) ?: Settings())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    var mirror: MirrorState
        get() = load("mirror", MirrorState.serializer()) ?: MirrorState()
        set(value) = save("mirror", MirrorState.serializer(), value)

    fun update(change: (Settings) -> Settings) {
        val next = change(_settings.value).let { it.copy(silhouette = it.silhouette.cleaned()) }
        _settings.value = next
        save("settings", Settings.serializer(), next)
    }

    private fun <T> load(key: String, serializer: KSerializer<T>): T? = prefs.getString(key, null)?.let {
        // A setting written by another version is not worth a crash; fall back to defaults.
        try { json.decodeFromString(serializer, it) } catch (_: IllegalArgumentException) { null }
    }

    private fun <T> save(key: String, serializer: KSerializer<T>, value: T) {
        prefs.edit().putString(key, json.encodeToString(serializer, value)).apply()
    }
}
