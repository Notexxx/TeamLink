package ru.teamlink.server.search

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import ru.teamlink.server.auth.AuthenticatedUser
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.shared.dto.Destination
import ru.teamlink.shared.dto.ResultKind
import ru.teamlink.shared.dto.SearchHit
import ru.teamlink.shared.model.Role

class SearchServiceTest {
    @Test
    fun `search validates query length and forwards trimmed query with role flag`() {
        val recorded = mutableListOf<RecordedCall>()
        val sampleHit = SearchHit(
            target = Destination(ResultKind.TOPIC, id = 4L, projectId = 2L, topicId = 4L),
            title = "Отчёт по макету",
            preview = "Готов макет",
            context = "Портал",
        )
        val service = SearchService { userId, isAdmin, query, limitPerKind ->
            recorded += RecordedCall(userId, isAdmin, query, limitPerKind)
            listOf(sampleHit)
        }

        val admin = AuthenticatedUser(1L, "admin@teamlink.test", Role.ADMIN)
        val executor = AuthenticatedUser(2L, "executor@teamlink.test", Role.EXECUTOR)

        assertThrows(BadRequestException::class.java) { service.search(executor, null) }
        assertThrows(BadRequestException::class.java) { service.search(executor, "   ") }
        assertThrows(BadRequestException::class.java) { service.search(executor, "а") }
        assertThrows(BadRequestException::class.java) {
            service.search(executor, "я".repeat(SearchService.MAX_QUERY_LENGTH + 1))
        }

        assertEquals(listOf(sampleHit), service.search(executor, "  макет  "))
        assertEquals(listOf(sampleHit), service.search(admin, "договор"))
        assertEquals(
            listOf(
                RecordedCall(2L, false, "макет", SearchService.DEFAULT_LIMIT_PER_KIND),
                RecordedCall(1L, true, "договор", SearchService.DEFAULT_LIMIT_PER_KIND),
            ),
            recorded,
        )
    }

    @Test
    fun `escapeLikePattern escapes wildcards and backslashes`() {
        assertEquals("%макет%", escapeLikePattern("макет"))
        assertEquals("%100\\%\\_test\\\\a%", escapeLikePattern("""100%_test\a"""))
    }

    private data class RecordedCall(
        val userId: Long,
        val isAdmin: Boolean,
        val query: String,
        val limitPerKind: Int,
    )
}
