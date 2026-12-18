package ru.teamlink.server.files

import ru.teamlink.server.auth.AccessPolicy
import ru.teamlink.server.auth.AuthenticatedUser
import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.common.ForbiddenException
import ru.teamlink.server.common.NotFoundException
import ru.teamlink.server.projects.ProjectRepository
import ru.teamlink.shared.dto.UploadedFile
import ru.teamlink.shared.dto.attachmentError
import ru.teamlink.shared.dto.attachmentType

/**
 * Бизнес-логика загрузки и скачивания вложений с проверкой ограничений и прав доступа (ТП-06, ТП-09, СТ-04).
 */
class FileService(
    private val fileRepository: FileRepository,
    private val fileStorage: FileStorage,
    private val projectRepository: ProjectRepository,
    private val accessPolicy: AccessPolicy,
) {
    fun upload(actor: AuthenticatedUser, fileName: String, bytes: ByteArray): UploadedFile {
        attachmentError(fileName, bytes.size.toLong())?.let { throw BadRequestException(it) }
        val normalizedName = fileName.trim()
        val mimeType = attachmentType(normalizedName)
            ?: throw BadRequestException("Неподдерживаемый тип файла.")
        val extension = normalizedName.substringAfterLast('.').lowercase()

        val storagePath = fileStorage.save(bytes, extension)
        var persisted = false
        return try {
            val saved = fileRepository.create(
                NewAttachmentData(
                    uploaderId = actor.id,
                    fileName = normalizedName,
                    size = bytes.size.toLong(),
                    mimeType = mimeType,
                    storagePath = storagePath,
                ),
            )
            persisted = true
            UploadedFile(id = saved.id)
        } finally {
            if (!persisted) {
                runCatching { fileStorage.delete(storagePath) }
            }
        }
    }

    fun download(actor: AuthenticatedUser, fileId: Long): DownloadedFile {
        val context = fileRepository.findAccessContext(fileId, actor.id)
            ?: throw NotFoundException("Файл не найден.")

        ensureDownloadAccess(actor, context)

        val attachment = context.attachment
        val bytes = fileStorage.read(attachment.storagePath)
            ?: throw NotFoundException("Содержимое файла не найдено в хранилище.")

        return DownloadedFile(
            fileName = attachment.fileName,
            mimeType = attachment.mimeType,
            size = attachment.size,
            bytes = bytes,
        )
    }

    private fun ensureDownloadAccess(actor: AuthenticatedUser, context: AttachmentAccessContext) {
        val attachment = context.attachment
        when {
            attachment.commentId != null -> ensureCommentAccess(actor, context.projectId)

            attachment.letterId != null -> {
                val isParticipant = actor.id == context.letterSenderId || context.isLetterRecipient
                if (!isParticipant) {
                    throw ForbiddenException("Нет доступа к этому файлу.")
                }
            }

            attachment.uploaderId != actor.id -> {
                throw ForbiddenException("Нет доступа к этому файлу.")
            }
        }
    }

    private fun ensureCommentAccess(actor: AuthenticatedUser, projectId: Long?) {
        val targetProjectId = projectId ?: throw NotFoundException("Файл не найден.")
        val project = projectRepository.findById(targetProjectId) ?: throw NotFoundException("Проект не найден.")
        val isActiveMember = projectRepository.isActiveMember(targetProjectId, actor.id)
        accessPolicy.requireProjectMember(actor, project.ownerId, isActiveMember)
    }
}
