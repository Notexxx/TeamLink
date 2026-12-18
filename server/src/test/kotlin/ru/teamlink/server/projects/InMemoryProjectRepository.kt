package ru.teamlink.server.projects

import ru.teamlink.server.auth.UserRepository
import java.time.Clock
import java.time.OffsetDateTime
import java.util.concurrent.atomic.AtomicLong

class InMemoryProjectRepository(
    private val userRepository: UserRepository,
    private val clock: Clock = Clock.systemUTC(),
) : ProjectRepository {
    private val sequence = AtomicLong(0L)
    private val projects = LinkedHashMap<Long, StoredProject>()
    private val memberships = LinkedHashMap<Pair<Long, Long>, StoredMembership>()
    private val openTopics = LinkedHashMap<Long, Int>()

    override fun findById(id: Long): ProjectRecord? = projects[id]?.toRecord()

    override fun findAll(): List<ProjectRecord> =
        projects.values.sortedByDescending { it.id }.map { it.toRecord() }

    override fun findByUser(userId: Long): List<ProjectRecord> =
        projects.values
            .filter { project ->
                project.ownerId == userId || isActiveMember(project.id, userId)
            }
            .sortedByDescending { it.id }
            .map { it.toRecord() }

    override fun existsByOwnerAndNameIgnoreCase(
        ownerId: Long,
        name: String,
        excludeProjectId: Long?,
    ): Boolean {
        val target = name.trim()
        return projects.values.any { project ->
            project.ownerId == ownerId &&
                project.id != excludeProjectId &&
                project.name.trim().equals(target, ignoreCase = true)
        }
    }

    override fun existsOwnedBy(ownerId: Long): Boolean =
        projects.values.any { it.ownerId == ownerId }

    override fun create(data: NewProjectData): ProjectRecord {
        val id = sequence.incrementAndGet()
        val now = OffsetDateTime.now(clock)
        val stored = StoredProject(
            id = id,
            name = data.name,
            description = data.description,
            ownerId = data.ownerId,
            isArchived = false,
            createdAt = now,
        )
        projects[id] = stored
        memberships[id to data.ownerId] = StoredMembership(
            projectId = id,
            userId = data.ownerId,
            joinedAt = now,
            isActive = true,
        )
        return stored.toRecord()
    }

    override fun update(id: Long, data: UpdateProjectData): ProjectRecord? {
        val current = projects[id] ?: return null
        val updated = current.copy(
            name = data.name ?: current.name,
            description = data.description ?: current.description,
            isArchived = data.isArchived ?: current.isArchived,
            ownerId = data.ownerId ?: current.ownerId,
        )
        projects[id] = updated
        data.ownerId?.let { addMember(id, it) }
        return updated.toRecord()
    }

    override fun isActiveMember(projectId: Long, userId: Long): Boolean =
        memberships[projectId to userId]?.isActive == true

    override fun findActiveMembers(projectId: Long): List<ProjectMemberRecord> =
        memberships.values
            .filter { it.projectId == projectId && it.isActive }
            .sortedWith(compareBy<StoredMembership> { it.joinedAt }.thenBy { it.userId })
            .map { it.toRecord() }

    override fun addMember(projectId: Long, userId: Long): ProjectMemberRecord {
        val key = projectId to userId
        val existing = memberships[key]
        val active = when {
            existing == null -> StoredMembership(projectId, userId, OffsetDateTime.now(clock), isActive = true)
            existing.isActive -> existing
            else -> existing.copy(joinedAt = OffsetDateTime.now(clock), isActive = true)
        }
        memberships[key] = active
        return active.toRecord()
    }

    override fun removeMember(projectId: Long, userId: Long): Boolean {
        val key = projectId to userId
        val existing = memberships[key]
        if (existing == null || !existing.isActive) {
            return false
        }
        memberships[key] = existing.copy(isActive = false)
        return true
    }

    fun setOpenTopicCount(projectId: Long, count: Int) {
        openTopics[projectId] = count
    }

    private fun StoredProject.toRecord(): ProjectRecord = ProjectRecord(
        id = id,
        name = name,
        description = description,
        ownerId = ownerId,
        isArchived = isArchived,
        createdAt = createdAt,
        memberCount = memberships.values.count { it.projectId == id && it.isActive },
        openTopicCount = openTopics[id] ?: 0,
    )

    private fun StoredMembership.toRecord(): ProjectMemberRecord {
        val user = checkNotNull(userRepository.findById(userId)) {
            "User $userId not found in InMemoryUserRepository"
        }
        return ProjectMemberRecord(
            projectId = projectId,
            userId = userId,
            fullName = user.fullName,
            email = user.email,
            joinedAt = joinedAt,
            isActive = isActive,
        )
    }

    private data class StoredProject(
        val id: Long,
        val name: String,
        val description: String,
        val ownerId: Long,
        val isArchived: Boolean,
        val createdAt: OffsetDateTime,
    )

    private data class StoredMembership(
        val projectId: Long,
        val userId: Long,
        val joinedAt: OffsetDateTime,
        val isActive: Boolean,
    )
}
