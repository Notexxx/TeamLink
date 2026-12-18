package ru.teamlink.shared.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
data class Contact(
    val id: Long,
    val fullName: String,
    val email: String,
    val online: Boolean = false,
    val unread: Int = 0,
)

@Serializable
data class ReadMessages(val with: Long, val through: Long)

@Serializable
data class OutgoingMessage(val recipientId: Long, val body: String, @SerialName("client_id") val clientId: String)

@Serializable
data class Message(
    val id: Long,
    val senderId: Long,
    val recipientId: Long,
    val body: String,
    val sentAt: Instant,
    val read: Boolean = false,
) {
    fun belongsTo(me: Long, peer: Long) =
        (senderId == me && recipientId == peer) || (recipientId == me && senderId == peer)
}
