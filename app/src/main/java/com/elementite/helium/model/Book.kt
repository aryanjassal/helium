package com.elementite.helium.model

enum class ReadingStatus(val databaseValue: Int) {
    PLANNING(0),
    READING(1),
    FINISHED(2),
    DROPPED(3);

    companion object {
        fun fromDatabaseValue(value: Int): ReadingStatus {
            return entries.firstOrNull {
                it.databaseValue == value
            } ?: PLANNING
        }
    }
}

data class Book(
    val id: String,

    val contentHash: String,

    val sourceUri: String,

    val sourceDisplayName: String,

    val sourceFileSize: Long,

    val sourceLastModified: Long?,

    val isAvailable: Boolean,

    val publicationIdentifier: String?,

    val title: String,

    val authors: List<BookAuthor>,

    val series: List<SeriesMembership>,

    val language: String?,

    val description: String?,

    val coverFileName: String?,

    val progress: Double,

    val locator: String?,

    val status: ReadingStatus,

    val rating: Int?,

    val addedAt: Long,

    val lastOpenedAt: Long?,

    val totalReadingTimeMillis: Long
)
