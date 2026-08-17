package com.elementite.helium.model

data class BookAuthor(
    val id: Long,
    val name: String,
    val sortName: String?,
    val role: String?,
    val position: Int,
)