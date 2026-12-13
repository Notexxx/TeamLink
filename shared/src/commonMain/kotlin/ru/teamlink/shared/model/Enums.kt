package ru.teamlink.shared.model

import kotlinx.serialization.Serializable

@Serializable
enum class Role {
    ADMIN,
    MANAGER,
    EXECUTOR,
}

@Serializable
enum class TopicStatus {
    OPEN,
    CLOSED,
}

@Serializable
enum class NotificationType {
    PROJECT_ASSIGNED,
    TOPIC_CREATED,
    COMMENT_ADDED,
    TOPIC_UPDATED,
    MESSAGE_RECEIVED,
    MAIL_RECEIVED,
}
