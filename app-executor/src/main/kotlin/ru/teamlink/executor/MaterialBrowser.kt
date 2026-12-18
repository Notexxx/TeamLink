package ru.teamlink.executor

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import ru.teamlink.client.CommentApi
import ru.teamlink.shared.dto.Attachment
import ru.teamlink.shared.dto.Comment
import ru.teamlink.shared.dto.Topic

internal data class ProjectFile(val topic: Topic, val comment: Comment, val file: Attachment) {
    val extension = file.name.substringAfterLast('.', "").uppercase()

    fun matches(query: String) = file.name.contains(query, true) ||
        topic.title.contains(query, true) || comment.author.fullName.contains(query, true)
}

internal enum class FileOrder(val label: String) {
    NEWEST("Сначала новые"),
    NAME("По имени"),
    SIZE("По размеру"),
}

internal class MaterialBrowser {
    var query by mutableStateOf("")
        private set
    var extension by mutableStateOf<String?>(null)
        private set
    var order by mutableStateOf(FileOrder.NEWEST)
        private set
    val list = LazyListState()

    fun update(text: String = query, type: String? = extension, sort: FileOrder = order) {
        query = text
        extension = type
        order = sort
        list.requestScrollToItem(0)
    }

    fun visible(rows: List<ProjectFile>): List<ProjectFile> {
        val text = query.trim()
        val matches = rows.filter { (extension == null || it.extension == extension) && it.matches(text) }
        return when (order) {
            FileOrder.NEWEST -> matches.sortedByDescending { it.comment.createdAt }
            FileOrder.NAME -> matches.sortedBy { it.file.name.lowercase() }
            FileOrder.SIZE -> matches.sortedByDescending { it.file.size }
        }
    }
}

internal suspend fun CommentApi.projectFiles(topics: List<Topic>): List<ProjectFile> = coroutineScope {
    topics.chunked(REQUEST_BATCH).flatMap { batch ->
        batch.map { topic ->
            async {
                list(topic.id).flatMap { comment ->
                    comment.files.map { ProjectFile(topic, comment, it) }
                }
            }
        }.awaitAll().flatten()
    }
}

private const val REQUEST_BATCH = 4
