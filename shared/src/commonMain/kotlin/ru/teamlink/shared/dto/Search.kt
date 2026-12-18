package ru.teamlink.shared.dto

import kotlinx.serialization.Serializable

@Serializable
enum class ResultKind { TOPIC, COMMENT, MAIL, MESSAGE, PROJECT }

@Serializable
data class Destination(
    val kind: ResultKind,
    val id: Long,
    val projectId: Long? = null,
    val topicId: Long? = null,
    val peerId: Long? = null,
)

@Serializable
data class SearchHit(
    val target: Destination,
    val title: String,
    val preview: String,
    val context: String = "",
)
