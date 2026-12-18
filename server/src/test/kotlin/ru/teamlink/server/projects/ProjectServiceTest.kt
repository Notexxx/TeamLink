package ru.teamlink.server.projects

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import ru.teamlink.server.auth.AccessPolicy
import ru.teamlink.server.auth.AuthenticatedUser
import ru.teamlink.server.auth.InMemoryUserRepository
import ru.teamlink.server.auth.NewUserData
import ru.teamlink.server.auth.UpdateUserData
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.common.ConflictException
import ru.teamlink.server.common.ForbiddenException
import ru.teamlink.server.common.NotFoundException
import ru.teamlink.shared.dto.CreateProjectRequest
import ru.teamlink.shared.dto.PROJECT_NAME_LIMIT
import ru.teamlink.shared.dto.UpdateProjectRequest
import ru.teamlink.shared.model.Role

class ProjectServiceTest {
    private lateinit var userRepository: InMemoryUserRepository
    private lateinit var projectRepository: InMemoryProjectRepository
    private lateinit var projectService: ProjectService

    private lateinit var admin: AuthenticatedUser
    private lateinit var manager: AuthenticatedUser
    private lateinit var otherManager: AuthenticatedUser
    private lateinit var executor: AuthenticatedUser
    private lateinit var deactivatedUser: AuthenticatedUser

    @BeforeEach
    fun setUp() {
        userRepository = InMemoryUserRepository()
        projectRepository = InMemoryProjectRepository(userRepository)
        projectService = ProjectService(projectRepository, userRepository, AccessPolicy())

        admin = createUser("admin@teamlink.test", "Администратор", Role.ADMIN)
        manager = createUser("manager@teamlink.test", "Менеджер 1", Role.MANAGER)
        otherManager = createUser("manager2@teamlink.test", "Менеджер 2", Role.MANAGER)
        executor = createUser("executor@teamlink.test", "Исполнитель", Role.EXECUTOR)
        deactivatedUser = createUser("banned@teamlink.test", "Заблокированный", Role.EXECUTOR)
        userRepository.update(deactivatedUser.id, UpdateUserData(isActive = false))
    }

    @Test
    fun `createProject validates role, name length, duplicates including archive, and adds owner`() {
        assertThrows(ForbiddenException::class.java) {
            projectService.createProject(executor, CreateProjectRequest("Проект", ""))
        }
        assertThrows(BadRequestException::class.java) {
            projectService.createProject(manager, CreateProjectRequest("   ", ""))
        }
        assertThrows(BadRequestException::class.java) {
            projectService.createProject(manager, CreateProjectRequest("я".repeat(PROJECT_NAME_LIMIT + 1), ""))
        }

        val created = projectService.createProject(manager, CreateProjectRequest("  Сайт клиента  ", "  Описание  "))
        assertEquals("Сайт клиента", created.name)
        assertEquals("Описание", created.description)
        assertEquals(manager.id, created.ownerId)
        assertEquals(1, created.memberCount)
        assertEquals(0, created.openTopicCount)
        assertFalse(created.isArchived)

        assertThrows(ConflictException::class.java) {
            projectService.createProject(manager, CreateProjectRequest("сайт клиента", ""))
        }

        projectService.updateProject(manager, created.id, UpdateProjectRequest(isArchived = true))
        assertThrows(ConflictException::class.java) {
            projectService.createProject(manager, CreateProjectRequest("САЙТ КЛИЕНТА", ""))
        }

        val sameNameOtherOwner = projectService.createProject(otherManager, CreateProjectRequest("Сайт клиента", ""))
        assertEquals(otherManager.id, sameNameOtherOwner.ownerId)
    }

    @Test
    fun `updateProject enforces ownership, archive read-only rule, and unique name`() {
        val first = projectService.createProject(manager, CreateProjectRequest("Портал", "Описание"))
        val second = projectService.createProject(manager, CreateProjectRequest("Мобильное приложение", ""))

        assertThrows(ForbiddenException::class.java) {
            projectService.updateProject(otherManager, first.id, UpdateProjectRequest(name = "Чужой"))
        }
        assertThrows(ForbiddenException::class.java) {
            projectService.updateProject(executor, first.id, UpdateProjectRequest(description = "Нет прав"))
        }
        assertThrows(ConflictException::class.java) {
            projectService.updateProject(manager, first.id, UpdateProjectRequest(name = "мобильное приложение"))
        }

        val renamed = projectService.updateProject(manager, first.id, UpdateProjectRequest(name = "  ПОРТАЛ  "))
        assertEquals("ПОРТАЛ", renamed.name)
        assertEquals("Описание", renamed.description)

        val archived = projectService.updateProject(manager, first.id, UpdateProjectRequest(isArchived = true))
        assertTrue(archived.isArchived)

        assertThrows(BadRequestException::class.java) {
            projectService.updateProject(manager, first.id, UpdateProjectRequest(description = "Нельзя в архиве"))
        }
        assertThrows(BadRequestException::class.java) {
            projectService.updateProject(
                manager,
                first.id,
                UpdateProjectRequest(name = "Нельзя одновременно", isArchived = false),
            )
        }

        val restored = projectService.updateProject(manager, first.id, UpdateProjectRequest(isArchived = false))
        assertFalse(restored.isArchived)

        val adminUpdated = projectService.updateProject(
            admin,
            second.id,
            UpdateProjectRequest(description = "От админа"),
        )
        assertEquals("От админа", adminUpdated.description)
    }

    @Test
    fun `listProjects filters by role and active membership`() = runBlocking {
        val managerProject = projectService.createProject(manager, CreateProjectRequest("Проект М1", ""))
        val otherProject = projectService.createProject(otherManager, CreateProjectRequest("Проект М2", ""))
        projectRepository.setOpenTopicCount(managerProject.id, 3)

        assertEquals(listOf(otherProject.id, managerProject.id), projectService.listProjects(admin).map { it.id })
        assertEquals(listOf(managerProject.id), projectService.listProjects(manager).map { it.id })
        assertEquals(emptyList<Long>(), projectService.listProjects(executor).map { it.id })

        projectService.addMember(manager, managerProject.id, executor.id)
        val executorProjects = projectService.listProjects(executor)
        assertEquals(listOf(managerProject.id), executorProjects.map { it.id })
        assertEquals(2, executorProjects.single().memberCount)
        assertEquals(3, executorProjects.single().openTopicCount)

        projectService.removeMember(manager, managerProject.id, executor.id)
        assertEquals(emptyList<Long>(), projectService.listProjects(executor).map { it.id })
    }

    @Test
    fun `member management handles add, idempotent re-add, soft remove, reactivate, and guards`() = runBlocking {
        val project = projectService.createProject(manager, CreateProjectRequest("Команда", ""))

        assertThrows(ForbiddenException::class.java) {
            projectService.listMembers(executor, project.id)
        }
        assertThrows(ForbiddenException::class.java) {
            runBlocking { projectService.addMember(otherManager, project.id, executor.id) }
        }
        assertThrows(NotFoundException::class.java) {
            runBlocking { projectService.addMember(manager, project.id, 9999L) }
        }
        assertThrows(BadRequestException::class.java) {
            runBlocking { projectService.addMember(manager, project.id, deactivatedUser.id) }
        }

        val added = projectService.addMember(manager, project.id, executor.id)
        assertEquals(executor.id, added.userId)
        assertEquals(executor.email, added.email)

        projectService.addMember(manager, project.id, executor.id)
        assertEquals(2, projectService.listMembers(executor, project.id).size)
        assertEquals(2, projectService.listMembers(admin, project.id).size)

        assertThrows(BadRequestException::class.java) {
            projectService.removeMember(manager, project.id, manager.id)
        }

        projectService.removeMember(manager, project.id, executor.id)
        assertEquals(1, projectService.listMembers(manager, project.id).size)
        assertThrows(ForbiddenException::class.java) {
            projectService.listMembers(executor, project.id)
        }
        assertThrows(NotFoundException::class.java) {
            projectService.removeMember(manager, project.id, executor.id)
        }

        projectService.addMember(manager, project.id, executor.id)
        assertEquals(2, projectService.listMembers(executor, project.id).size)

        projectService.updateProject(manager, project.id, UpdateProjectRequest(isArchived = true))
        assertThrows(BadRequestException::class.java) {
            runBlocking { projectService.addMember(manager, project.id, otherManager.id) }
        }
        assertThrows(BadRequestException::class.java) {
            projectService.removeMember(manager, project.id, executor.id)
        }
    }

    private fun createUser(email: String, fullName: String, role: Role): AuthenticatedUser {
        val record = userRepository.create(
            NewUserData(
                email = email,
                fullName = fullName,
                passwordHash = "hash",
                role = role,
            ),
        )
        return AuthenticatedUser(record.id, record.email, record.role)
    }
}
