package app.sliver.core.model

import kotlinx.serialization.Serializable

@Serializable enum class AppCategory {
    GAMES, AUDIO, VIDEO, IMAGES, SOCIAL, NEWS, MAPS, PRODUCTIVITY, ACCESSIBILITY, OTHER,
}

@Serializable data class AppKey(val packageName: String, val className: String, val userSerial: Long)
data class AppEntry(
    val key: AppKey,
    val label: String,
    val firstInstallTime: Long,
    val category: AppCategory = AppCategory.OTHER,
)
