package ru.teamlink.server.search

import ru.teamlink.server.auth.AuthenticatedUser
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.shared.dto.SearchHit
import ru.teamlink.shared.model.Role

/**
 * Единый полнотекстовый поиск по проектам, темам, комментариям, почте и личному чату.
 */
class SearchService(
    private val searchRepository: SearchRepository,
) {
    fun search(actor: AuthenticatedUser, rawQuery: String?): List<SearchHit> {
        val query = validateQuery(rawQuery)
        return searchRepository.search(
            userId = actor.id,
            isAdmin = actor.role == Role.ADMIN,
            query = query,
            limitPerKind = DEFAULT_LIMIT_PER_KIND,
        )
    }

    private fun validateQuery(rawQuery: String?): String {
        val query = rawQuery?.trim().orEmpty()
        if (query.length < MIN_QUERY_LENGTH) {
            throw BadRequestException("Введите хотя бы $MIN_QUERY_LENGTH символа для поиска.")
        }
        if (query.length > MAX_QUERY_LENGTH) {
            throw BadRequestException("Поисковый запрос не должен превышать $MAX_QUERY_LENGTH символов.")
        }
        return query
    }

    companion object {
        const val MIN_QUERY_LENGTH = 2
        const val MAX_QUERY_LENGTH = 200
        const val DEFAULT_LIMIT_PER_KIND = 25
    }
}
