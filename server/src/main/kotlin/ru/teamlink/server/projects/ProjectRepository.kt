package ru.teamlink.server.projects

import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.count
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.insertAndGetId
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import ru.teamlink.server.db.tables.ProjectMembers
import ru.teamlink.server.db.tables.Projects
import ru.teamlink.server.db.tables.Topics
import ru.teamlink.server.db.tables.Users
import ru.teamlink.shared.model.TopicStatus
import java.time.OffsetDateTime
import java.time.ZoneOffset

interface ProjectRepository {
    fun findById(id: Long): ProjectRecord?
    fun findAll(): List<ProjectRecord>
    fun findByUser(userId: Long): List<ProjectRecord>
    fun existsByOwnerAndNameIgnoreCase(ownerId: Long, name: String, excludeProjectId: Long? = null): Boolean
    fun existsOwnedBy(ownerId: Long): Boolean
    fun create(data: NewProjectData): ProjectRecord
    fun update(id: Long, data: UpdateProjectData): ProjectRecord?
    fun isActiveMember(projectId: Long, userId: Long): Boolean
    fun findActiveMembers(projectId: Long): List<ProjectMemberRecord>
    fun addMember(projectId: Long, userId: Long): ProjectMemberRecord
    fun removeMember(projectId: Long, userId: Long): Boolean
}

class ExposedProjectRepository : ProjectRepository {
    override fun findById(id: Long): ProjectRecord? = transaction {
        val row = Projects.selectAll()
            .where { Projects.id eq id }
            .singleOrNull()
            ?: return@transaction null
        loadProjectRecords(listOf(row)).single()
    }

    override fun findAll(): List<ProjectRecord> = transaction {
        val rows = Projects.selectAll()
            .orderBy(Projects.id to SortOrder.DESC)
            .toList()
        loadProjectRecords(rows)
    }

    override fun findByUser(userId: Long): List<ProjectRecord> = transaction {
        val memberProjectIds = ProjectMembers
            .select(ProjectMembers.projectId)
            .where { (ProjectMembers.userId eq userId) and (ProjectMembers.isActive eq true) }
            .map { it[ProjectMembers.projectId].value }
            .distinct()

        val rows = Projects.selectAll()
            .where {
                if (memberProjectIds.isEmpty()) {
                    Projects.ownerId eq userId
                } else {
                    (Projects.ownerId eq userId) or (Projects.id inList memberProjectIds)
                }
            }
            .orderBy(Projects.id to SortOrder.DESC)
            .toList()

        loadProjectRecords(rows)
    }

    override fun existsByOwnerAndNameIgnoreCase(
        ownerId: Long,
        name: String,
        excludeProjectId: Long?,
    ): Boolean = transaction {
        val targetName = name.trim()
        Projects.select(Projects.id, Projects.name)
            .where { Projects.ownerId eq ownerId }
            .any { row ->
                row[Projects.id].value != excludeProjectId &&
                    row[Projects.name].trim().equals(targetName, ignoreCase = true)
            }
    }

    override fun existsOwnedBy(ownerId: Long): Boolean = transaction {
        Projects.select(Projects.id)
            .where { Projects.ownerId eq ownerId }
            .empty()
            .not()
    }

    override fun create(data: NewProjectData): ProjectRecord = transaction {
        val projectId = Projects.insertAndGetId {
            it[name] = data.name
            it[description] = data.description
            it[ownerId] = data.ownerId
            it[isArchived] = false
        }.value

        ProjectMembers.insert {
            it[ProjectMembers.projectId] = projectId
            it[userId] = data.ownerId
            it[isActive] = true
        }

        val row = Projects.selectAll()
            .where { Projects.id eq projectId }
            .single()
        loadProjectRecords(listOf(row)).single()
    }

    override fun update(id: Long, data: UpdateProjectData): ProjectRecord? = transaction {
        val hasChanges = listOf(data.name, data.description, data.isArchived, data.ownerId).any { it != null }
        if (!hasChanges) {
            val existing = Projects.selectAll()
                .where { Projects.id eq id }
                .singleOrNull()
                ?: return@transaction null
            return@transaction loadProjectRecords(listOf(existing)).single()
        }

        val updatedCount = Projects.update({ Projects.id eq id }) { statement ->
            data.name?.let { statement[name] = it }
            data.description?.let { statement[description] = it }
            data.isArchived?.let { statement[isArchived] = it }
            data.ownerId?.let { statement[ownerId] = it }
        }
        if (updatedCount == 0) {
            null
        } else {
            data.ownerId?.let { ensureActiveMembership(id, it) }
            val row = Projects.selectAll()
                .where { Projects.id eq id }
                .singleOrNull()
                ?: return@transaction null
            loadProjectRecords(listOf(row)).single()
        }
    }

    override fun isActiveMember(projectId: Long, userId: Long): Boolean = transaction {
        ProjectMembers.select(ProjectMembers.projectId)
            .where {
                (ProjectMembers.projectId eq projectId) and
                    (ProjectMembers.userId eq userId) and
                    (ProjectMembers.isActive eq true)
            }
            .empty()
            .not()
    }

    override fun findActiveMembers(projectId: Long): List<ProjectMemberRecord> = transaction {
        (ProjectMembers innerJoin Users)
            .selectAll()
            .where { (ProjectMembers.projectId eq projectId) and (ProjectMembers.isActive eq true) }
            .orderBy(ProjectMembers.joinedAt to SortOrder.ASC, ProjectMembers.userId to SortOrder.ASC)
            .map { it.toProjectMemberRecord() }
    }

    override fun addMember(projectId: Long, userId: Long): ProjectMemberRecord = transaction {
        ensureActiveMembership(projectId, userId)
        (ProjectMembers innerJoin Users)
            .selectAll()
            .where { (ProjectMembers.projectId eq projectId) and (ProjectMembers.userId eq userId) }
            .single()
            .toProjectMemberRecord()
    }

    override fun removeMember(projectId: Long, userId: Long): Boolean = transaction {
        val updatedCount = ProjectMembers.update({
            (ProjectMembers.projectId eq projectId) and
                (ProjectMembers.userId eq userId) and
                (ProjectMembers.isActive eq true)
        }) {
            it[isActive] = false
        }
        updatedCount > 0
    }
}

private fun ensureActiveMembership(projectId: Long, userId: Long) {
    val existing = ProjectMembers.selectAll()
        .where { (ProjectMembers.projectId eq projectId) and (ProjectMembers.userId eq userId) }
        .singleOrNull()

    if (existing == null) {
        ProjectMembers.insert {
            it[ProjectMembers.projectId] = projectId
            it[ProjectMembers.userId] = userId
            it[isActive] = true
        }
    } else if (!existing[ProjectMembers.isActive]) {
        ProjectMembers.update({
            (ProjectMembers.projectId eq projectId) and (ProjectMembers.userId eq userId)
        }) {
            it[isActive] = true
            it[joinedAt] = OffsetDateTime.now(ZoneOffset.UTC)
        }
    }
}

private fun loadProjectRecords(rows: List<ResultRow>): List<ProjectRecord> {
    if (rows.isEmpty()) return emptyList()

    val projectIds = rows.map { it[Projects.id].value }

    val memberCountExpr = ProjectMembers.userId.count()
    val memberCounts = ProjectMembers
        .select(ProjectMembers.projectId, memberCountExpr)
        .where { (ProjectMembers.projectId inList projectIds) and (ProjectMembers.isActive eq true) }
        .groupBy(ProjectMembers.projectId)
        .associate { it[ProjectMembers.projectId].value to it[memberCountExpr].toInt() }

    val openTopicCountExpr = Topics.id.count()
    val openTopicCounts = Topics
        .select(Topics.projectId, openTopicCountExpr)
        .where { (Topics.projectId inList projectIds) and (Topics.status eq TopicStatus.OPEN) }
        .groupBy(Topics.projectId)
        .associate { it[Topics.projectId].value to it[openTopicCountExpr].toInt() }

    return rows.map { row ->
        val projectId = row[Projects.id].value
        ProjectRecord(
            id = projectId,
            name = row[Projects.name],
            description = row[Projects.description],
            ownerId = row[Projects.ownerId].value,
            isArchived = row[Projects.isArchived],
            createdAt = row[Projects.createdAt],
            memberCount = memberCounts[projectId] ?: 0,
            openTopicCount = openTopicCounts[projectId] ?: 0,
        )
    }
}

private fun ResultRow.toProjectMemberRecord(): ProjectMemberRecord = ProjectMemberRecord(
    projectId = this[ProjectMembers.projectId].value,
    userId = this[ProjectMembers.userId].value,
    fullName = this[Users.fullName],
    email = this[Users.email],
    joinedAt = this[ProjectMembers.joinedAt],
    isActive = this[ProjectMembers.isActive],
)
