package com.elementite.helium.data.importer

import org.json.JSONObject

data class ParsedEpubAuthor(
    val name: String
)

data class ParsedEpubSeries(val name: String, val position: Double?)

data class ParsedEpubMetadata(
    val title: String?,
    val authors: List<ParsedEpubAuthor>,
    val identifier: String?,
    val language: String?,
    val description: String?,
    val publisher: String?,
    val series: List<ParsedEpubSeries>,
    val rawJson: String
) {
    companion object {
        fun fromJson(json: String): ParsedEpubMetadata {
            val root = JSONObject(json)
            val authorsJson = root.optJSONArray("authors")

            val authors = buildList {
                if (authorsJson != null) {
                    for (index in 0 until authorsJson.length()) {
                        val name =
                            authorsJson.optJSONObject(index)?.optString("name")?.trim().orEmpty()

                        if (name.isNotEmpty()) {
                            add(ParsedEpubAuthor(name))
                        }
                    }
                }
            }
            val seriesJson = root.optJSONArray("series")
            val series = buildList {
                if (seriesJson != null) for (index in 0 until seriesJson.length()) {
                    val item = seriesJson.optJSONObject(index) ?: continue
                    val name = item.optString("name").trim()
                    if (name.isNotEmpty()) add(ParsedEpubSeries(name, item.optDouble("position").takeUnless { it.isNaN() }))
                }
            }

            return ParsedEpubMetadata(
                title = root.optionalString("title"),
                authors = authors,
                identifier = root.optionalString("identifier"),
                language = root.optionalString("language"),
                description = root.optionalString("description"),
                publisher = root.optionalString("publisher"),
                series = series,
                rawJson = root.optJSONObject("raw")?.toString() ?: "{}",
            )
        }
    }
}

private fun JSONObject.optionalString(key: String): String? {
    if (isNull(key)) {
        return null
    }

    return optString(key).trim().takeIf(String::isNotEmpty)
}
