package ru.teamlink.server.db

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.server.db.tables.Attachments
import ru.teamlink.server.db.tables.Categories
import ru.teamlink.server.db.tables.Comments
import ru.teamlink.server.db.tables.DirectMessages
import ru.teamlink.server.db.tables.LetterRecipients
import ru.teamlink.server.db.tables.Letters
import ru.teamlink.server.db.tables.Notifications
import ru.teamlink.server.db.tables.ProjectMembers
import ru.teamlink.server.db.tables.Projects
import ru.teamlink.server.db.tables.TopicCommentReads
import ru.teamlink.server.db.tables.Topics
import ru.teamlink.server.db.tables.Users

class DbSchemaMetadataTest {
    @Test
    fun `exposed table definitions match expected SQL table names`() {
        val tables = listOf(
            Users,
            Projects,
            ProjectMembers,
            Categories,
            Topics,
            Comments,
            TopicCommentReads,
            Letters,
            LetterRecipients,
            Attachments,
            DirectMessages,
            Notifications,
        )

        val actualNames = tables.map { it.tableName }
        val expectedNames = listOf(
            "users",
            "projects",
            "project_members",
            "categories",
            "topics",
            "comments",
            "topic_comment_reads",
            "letters",
            "letter_recipients",
            "attachments",
            "direct_messages",
            "notifications",
        )

        assertEquals(expectedNames, actualNames)
    }

    @Test
    fun `v2 migration file defines all domain tables and key constraints`() {
        val stream = javaClass.classLoader.getResourceAsStream("db/migration/V2__create_tables.sql")
        assertNotNull(stream, "V2__create_tables.sql must exist on classpath")

        val sql = stream!!.bufferedReader().use { it.readText() }

        listOf(
            "CREATE TABLE users",
            "CREATE TABLE projects",
            "CREATE TABLE project_members",
            "CREATE TABLE categories",
            "CREATE TABLE topics",
            "CREATE TABLE comments",
            "CREATE TABLE letters",
            "CREATE TABLE letter_recipients",
            "CREATE TABLE attachments",
            "CREATE TABLE direct_messages",
            "CREATE TABLE notifications",
            "UNIQUE NULLS NOT DISTINCT (project_id, name)",
            "chk_attachments_parent",
            "uq_direct_messages_sender_client",
            "to_tsvector('russian'",
        ).forEach { expectedFragment ->
            assertTrue(sql.contains(expectedFragment), "Missing expected SQL fragment: $expectedFragment")
        }
    }

    @Test
    fun `v3 migration relaxes attachment parent constraint for pending uploads`() {
        val stream = javaClass.classLoader.getResourceAsStream("db/migration/V3__allow_pending_attachments.sql")
        assertNotNull(stream, "V3__allow_pending_attachments.sql must exist on classpath")

        val sql = stream!!.bufferedReader().use { it.readText() }

        listOf(
            "DROP CONSTRAINT chk_attachments_parent",
            "ADD CONSTRAINT chk_attachments_parent",
            "NOT (comment_id IS NOT NULL AND letter_id IS NOT NULL)",
            "idx_attachments_uploader_pending",
        ).forEach { expectedFragment ->
            assertTrue(sql.contains(expectedFragment), "Missing expected SQL fragment: $expectedFragment")
        }
    }

    @Test
    fun `v4 migration adds profile fields, token version, and topic_comment_reads table`() {
        val stream = javaClass.classLoader.getResourceAsStream("db/migration/V4__profile_and_comment_reads.sql")
        assertNotNull(stream, "V4__profile_and_comment_reads.sql must exist on classpath")

        val sql = stream!!.bufferedReader().use { it.readText() }

        listOf(
            "ADD COLUMN position",
            "ADD COLUMN must_change_password",
            "ADD COLUMN token_version",
            "CREATE TABLE topic_comment_reads",
            "idx_topic_comment_reads_user",
        ).forEach { expectedFragment ->
            assertTrue(sql.contains(expectedFragment), "Missing expected SQL fragment: $expectedFragment")
        }
    }
}
