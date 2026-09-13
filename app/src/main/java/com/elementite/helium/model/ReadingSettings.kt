package com.elementite.helium.model

import org.json.JSONObject

enum class ReadingTheme(val label: String, val background: String, val foreground: String) {
    Light("Light", "#FAFAF7", "#202020"),
    Sepia("Sepia", "#F2E6CE", "#493B2B"),
    Dark("Dark", "#181818", "#DADADA"),
    Black("Black", "#000000", "#DADADA")
}

enum class PageAnimation(val label: String) {
    Slide("Slide"),
    Curl("Page curl")
}

data class ReadingSettings(
    val fontFamily: String = "serif",
    val fontSize: Float = 18f,
    val lineHeight: Float = 1.6f,
    val alignment: String = "left",
    val theme: ReadingTheme = ReadingTheme.Dark,
    val brightness: Float? = null,
    val pageAnimation: PageAnimation = PageAnimation.Slide
) {
    fun rendererJson(): String = JSONObject().apply {
        put("fontFamily", fontFamily)
        put("fontSize", fontSize.toDouble())
        put("lineHeight", lineHeight.toDouble())
        put("alignment", alignment)
        put("background", theme.background)
        put("foreground", theme.foreground)
    }.toString()
}
