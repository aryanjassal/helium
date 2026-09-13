package com.elementite.helium.data.local

import androidx.room3.Entity
import androidx.room3.PrimaryKey
import com.elementite.helium.model.ReadingSettings
import com.elementite.helium.model.ReadingTheme
import com.elementite.helium.model.PageAnimation

/** One global options row, independent of books and their lifecycle. */
@Entity(tableName = "user_preferences")
data class UserPreferencesEntity(
    @PrimaryKey val id: Int = 1,
    val fontFamily: String,
    val fontSize: Float,
    val lineHeight: Float,
    val alignment: String,
    val theme: String,
    val brightness: Float?,
    val pageAnimation: String = "Slide"
) {
    fun toSettings(): ReadingSettings = ReadingSettings(
        fontFamily = fontFamily.takeIf { it in setOf("serif", "sans-serif") } ?: "serif",
        fontSize = fontSize.takeIf { it.isFinite() }?.coerceIn(12f, 36f) ?: 18f,
        lineHeight = lineHeight.takeIf { it.isFinite() }?.coerceIn(1f, 2.4f) ?: 1.6f,
        alignment = alignment.takeIf { it in setOf("left", "center", "right", "justify") } ?: "left",
        theme = ReadingTheme.entries.firstOrNull { it.name == theme } ?: ReadingTheme.Dark,
        brightness = brightness?.takeIf { it.isFinite() }?.coerceIn(0.02f, 1f),
        pageAnimation = PageAnimation.entries.firstOrNull { it.name == pageAnimation } ?: PageAnimation.Slide
    )

    companion object {
        fun from(settings: ReadingSettings) = UserPreferencesEntity(
            fontFamily = settings.fontFamily,
            fontSize = settings.fontSize,
            lineHeight = settings.lineHeight,
            alignment = settings.alignment,
            theme = settings.theme.name,
            brightness = settings.brightness,
            pageAnimation = settings.pageAnimation.name
        )
    }
}
