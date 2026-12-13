package ru.teamlink.server.db.tables

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.dao.id.LongIdTable
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone
import ru.teamlink.shared.model.NotificationType
import java.time.OffsetDateTime
import java.time.ZoneOffset

object Letters : LongIdTable("letters") {
    val senderId = reference("sender_id", Users)
    val subject = varchar("subject", 300)
    val body = text("body")
    val sentAt = timestampWithTimeZone("sent_at").clientDefault { OffsetDateTime.now(ZoneOffset.UTC) }
}

object LetterRecipients : Table("letter_recipients") {
    val letterId = reference("letter_id", Letters, onDelete = ReferenceOption.CASCADE)
    val userId = reference("user_id", Users)
    val readAt = timestampWithTimeZone("read_at").nullable()

    override val primaryKey = PrimaryKey(letterId, userId)
}

object Attachments : LongIdTable("attachments") {
    val commentId = reference("comment_id", Comments, onDelete = ReferenceOption.CASCADE).nullable()
    val letterId = reference("letter_id", Letters, onDelete = ReferenceOption.CASCADE).nullable()
    val uploaderId = reference("uploader_id", Users)
    val fileName = varchar("file_name", 255)
    val size = long("size")
    val mimeType = varchar("mime_type", 255)
    val storagePath = varchar("storage_path", 500)
    val createdAt = timestampWithTimeZone("created_at").clientDefault { OffsetDateTime.now(ZoneOffset.UTC) }
}

object DirectMessages : LongIdTable("direct_messages") {
    val senderId = reference("sender_id", Users)
    val recipientId = reference("recipient_id", Users)
    val clientId = javaUUID("client_id")
    val body = text("body")
    val sentAt = timestampWithTimeZone("sent_at").clientDefault { OffsetDateTime.now(ZoneOffset.UTC) }
    val readAt = timestampWithTimeZone("read_at").nullable()
}

object Notifications : LongIdTable("notifications") {
    val userId = reference("user_id", Users, onDelete = ReferenceOption.CASCADE)
    val type = enumerationByName<NotificationType>("type", 50)
    val payload = text("payload").default("{}")
    val isRead = bool("is_read").default(false)
    val createdAt = timestampWithTimeZone("created_at").clientDefault { OffsetDateTime.now(ZoneOffset.UTC) }
}
