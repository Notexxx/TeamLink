package ru.teamlink.client

import ru.teamlink.shared.dto.Attachment

internal class TestFiles {
    private val data = mutableMapOf<Long, FileContent>()

    fun access(canRead: suspend (Long) -> Boolean) = object : FileApi {
        override suspend fun upload(files: List<PendingFile>) = files.map {
            val id = data.size + 1L
            data[id] = it.snapshot()
            id
        }

        override suspend fun download(fileId: Long): ByteArray {
            if (!canRead(fileId)) throw ProjectFailure("Нет доступа к файлу.")
            return data.getValue(fileId).bytes.copyOf()
        }
    }

    fun metadata(id: Long): Attachment {
        val content = data.getValue(id)
        return Attachment(id, content.name, content.bytes.size.toLong())
    }
}
