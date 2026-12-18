package ru.teamlink.server.db.tables

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.dao.id.LongIdTable
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone
import ru.teamlink.shared.model.Role
import ru.teamlink.shared.model.TopicStatus
import java.time.OffsetDateTime
import java.time.ZoneOffset

object Users : LongIdTable("users") {
    val email = varchar("email", 255).uniqueIndex()
    val fullName = varchar("full_name", 255)
    val passwordHash = varchar("password_hash", 255)
    val role = enumerationByName<Role>("role", 20)
    val isActive = bool("is_active").default(true)
    val emailNotify = bool("email_notify").default(true)
    val position = varchar("position", 255).default("")
    val mustChangePassword = bool("must_change_password").default(false)
    val tokenVersion = integer("token_version").default(0)
    val failedLogins = integer("failed_logins").default(0)
    val lockedUntil = timestampWithTimeZone("locked_until").nullable()
    val createdAt = timestampWithTimeZone("created_at").clientDefault { OffsetDateTime.now(ZoneOffset.UTC) }
}

object Projects : LongIdTable("projects") {
    val name = varchar("name", 200)
    val description = text("description").default("")
    val ownerId = reference("owner_id", Users)
    val isArchived = bool("is_archived").default(false)
    val createdAt = timestampWithTimeZone("created_at").clientDefault { OffsetDateTime.now(ZoneOffset.UTC) }
}

object ProjectMembers : Table("project_members") {
    val projectId = reference("project_id", Projects, onDelete = ReferenceOption.CASCADE)
    val userId = reference("user_id", Users)
    val joinedAt = timestampWithTimeZone("joined_at").clientDefault { OffsetDateTime.now(ZoneOffset.UTC) }
    val isActive = bool("is_active").default(true)

    override val primaryKey = PrimaryKey(projectId, userId)
}

object Categories : LongIdTable("categories") {
    val projectId = reference("project_id", Projects, onDelete = ReferenceOption.CASCADE).nullable()
    val name = varchar("name", 100)
    val color = varchar("color", 20).default("#6B7280")
}

object Topics : LongIdTable("topics") {
    val projectId = reference("project_id", Projects, onDelete = ReferenceOption.CASCADE)
    val categoryId = reference("category_id", Categories)
    val authorId = reference("author_id", Users)
    val title = varchar("title", 300)
    val body = text("body")
    val status = enumerationByName<TopicStatus>("status", 20).default(TopicStatus.OPEN)
    val createdAt = timestampWithTimeZone("created_at").clientDefault { OffsetDateTime.now(ZoneOffset.UTC) }
}

object Comments : LongIdTable("comments") {
    val topicId = reference("topic_id", Topics, onDelete = ReferenceOption.CASCADE)
    val authorId = reference("author_id", Users)
    val body = text("body")
    val createdAt = timestampWithTimeZone("created_at").clientDefault { OffsetDateTime.now(ZoneOffset.UTC) }
    val editedAt = timestampWithTimeZone("edited_at").nullable()
}

object TopicCommentReads : Table("topic_comment_reads") {
    val topicId = reference("topic_id", Topics, onDelete = ReferenceOption.CASCADE)
    val userId = reference("user_id", Users, onDelete = ReferenceOption.CASCADE)
    val lastCommentId = long("last_comment_id").default(0L)
    val updatedAt = timestampWithTimeZone("updated_at").clientDefault { OffsetDateTime.now(ZoneOffset.UTC) }

    override val primaryKey = PrimaryKey(topicId, userId)
}
