package ru.teamlink.shared.api

val ApiPaths.files: String get() = "$API_V1/files"

fun ApiPaths.file(id: Long) = "$files/$id"
