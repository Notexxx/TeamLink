package ru.teamlink.server.discussions

import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.insertAndGetId
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import ru.teamlink.server.db.tables.Categories

interface CategoryRepository {
    fun findAvailableForProject(projectId: Long): List<CategoryRecord>
    fun findById(id: Long): CategoryRecord?
    fun create(data: NewCategoryData): CategoryRecord
    fun update(id: Long, data: UpdateCategoryData): CategoryRecord?
}

class ExposedCategoryRepository : CategoryRepository {
    override fun findAvailableForProject(projectId: Long): List<CategoryRecord> = transaction {
        Categories.selectAll()
            .where { Categories.projectId.isNull() or (Categories.projectId eq projectId) }
            .orderBy(Categories.id to SortOrder.ASC)
            .map { it.toCategoryRecord() }
            .sortedWith(compareBy<CategoryRecord> { it.projectId != null }.thenBy { it.id })
    }

    override fun findById(id: Long): CategoryRecord? = transaction {
        Categories.selectAll()
            .where { Categories.id eq id }
            .singleOrNull()
            ?.toCategoryRecord()
    }

    override fun create(data: NewCategoryData): CategoryRecord = transaction {
        val id = Categories.insertAndGetId {
            it[projectId] = data.projectId
            it[name] = data.name
            it[color] = data.color
        }.value

        Categories.selectAll()
            .where { Categories.id eq id }
            .single()
            .toCategoryRecord()
    }

    override fun update(id: Long, data: UpdateCategoryData): CategoryRecord? = transaction {
        val updatedCount = Categories.update({ Categories.id eq id }) {
            it[name] = data.name
            it[color] = data.color
        }
        if (updatedCount == 0) {
            null
        } else {
            Categories.selectAll()
                .where { Categories.id eq id }
                .singleOrNull()
                ?.toCategoryRecord()
        }
    }
}

private fun ResultRow.toCategoryRecord(): CategoryRecord = CategoryRecord(
    id = this[Categories.id].value,
    projectId = this[Categories.projectId]?.value,
    name = this[Categories.name],
    color = this[Categories.color],
)
