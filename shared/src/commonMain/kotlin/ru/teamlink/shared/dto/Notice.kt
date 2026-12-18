package ru.teamlink.shared.dto

import kotlinx.serialization.Serializable
import ru.teamlink.shared.model.NotificationType
import kotlin.time.Instant

@Serializable
data class Notice(
    val id: Long,
    val type: NotificationType,
    val text: String,
    val time: Instant,
    val target: Destination,
    val read: Boolean = false,
)

@Serializable
data class MarkNotices(val ids: Set<Long>)
