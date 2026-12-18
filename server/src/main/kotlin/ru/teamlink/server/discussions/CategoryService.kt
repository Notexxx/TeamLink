package ru.teamlink.server.discussions

import ru.teamlink.server.auth.AuthenticatedUser
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.common.ConflictException
import ru.teamlink.server.common.NotFoundException
import ru.teamlink.shared.dto.CategoryChange
import ru.teamlink.shared.dto.TopicCategory

/**
 * Бизнес-логика управления категориями тем проекта.
 */
class CategoryService(
    private val categoryRepository: CategoryRepository,
    private val guard: DiscussionGuard,
) {
    fun listCategories(actor: AuthenticatedUser, projectId: Long): List<TopicCategory> {
        guard.requireMemberAccess(actor, projectId)
        return categoryRepository.findAvailableForProject(projectId).map { it.toDto() }
    }

    fun createCategory(
        actor: AuthenticatedUser,
        projectId: Long,
        request: CategoryChange,
    ): TopicCategory {
        val project = guard.requireOwnerAccess(actor, projectId)
        guard.requireNotArchived(project)

        val validated = validateCategoryChange(projectId, request, excludeId = null)
        return categoryRepository.create(
            NewCategoryData(
                projectId = projectId,
                name = validated.name,
                color = validated.color,
            ),
        ).toDto()
    }

    fun updateCategory(
        actor: AuthenticatedUser,
        categoryId: Long,
        request: CategoryChange,
    ): TopicCategory {
        val existing = requireCategory(categoryId)
        val projectId = requireCustomCategoryProjectId(existing)
        val project = guard.requireOwnerAccess(actor, projectId)
        guard.requireNotArchived(project)

        val validated = validateCategoryChange(projectId, request, excludeId = categoryId)
        val updated = categoryRepository.update(
            id = categoryId,
            data = UpdateCategoryData(name = validated.name, color = validated.color),
        ) ?: notFound()
        return updated.toDto()
    }

    private fun requireCategory(categoryId: Long): CategoryRecord =
        categoryRepository.findById(categoryId) ?: notFound()

    private fun requireCustomCategoryProjectId(category: CategoryRecord): Long =
        category.projectId ?: throw BadRequestException("Стандартные категории нельзя изменять.")

    private fun validateCategoryChange(
        projectId: Long,
        request: CategoryChange,
        excludeId: Long?,
    ): ValidatedCategory {
        val name = request.name.trim()
        val color = request.color.trim()
        validateCategoryFields(name, color)

        val existing = categoryRepository.findAvailableForProject(projectId)
        val duplicate = existing.any { row ->
            row.id != excludeId && row.name.trim().equals(name, ignoreCase = true)
        }
        if (duplicate) {
            throw ConflictException("Такая категория уже есть.")
        }
        return ValidatedCategory(name = name, color = color)
    }

    private fun validateCategoryFields(name: String, color: String) {
        if (name.isEmpty() || name.length > CATEGORY_NAME_LIMIT) {
            throw BadRequestException("Название категории должно содержать от 1 до $CATEGORY_NAME_LIMIT символов.")
        }
        if (!color.matches(HEX_COLOR_REGEX)) {
            throw BadRequestException("Укажите цвет в формате #RRGGBB.")
        }
    }

    private fun notFound(): Nothing = throw NotFoundException("Категория не найдена.")

    private data class ValidatedCategory(val name: String, val color: String)

    private companion object {
        const val CATEGORY_NAME_LIMIT = 100
        val HEX_COLOR_REGEX = Regex("#[0-9a-fA-F]{6}")
    }
}
