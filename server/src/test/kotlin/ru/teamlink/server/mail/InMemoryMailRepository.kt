package ru.teamlink.server.mail

import ru.teamlink.server.auth.UserRepository
import ru.teamlink.server.files.InMemoryFileRepository
import java.time.OffsetDateTime
import java.util.concurrent.atomic.AtomicLong

class InMemoryMailRepository(
    private val userRepository: UserRepository,
    private val fileRepository: InMemoryFileRepository = InMemoryFileRepository(),
) : MailRepository {
    private val sequence = AtomicLong(0L)
    private val storage = LinkedHashMap<Long, StoredLetter>()

    override fun findInbox(userId: Long): List<LetterRecord> = storage.values
        .filter { userId in it.readAtByRecipient }
        .sortedWith(compareByDescending<StoredLetter> { it.sentAt }.thenByDescending { it.id })
        .map { it.toRecord() }

    override fun findSent(userId: Long): List<LetterRecord> = storage.values
        .filter { it.senderId == userId }
        .sortedWith(compareByDescending<StoredLetter> { it.sentAt }.thenByDescending { it.id })
        .map { it.toRecord() }

    override fun findById(letterId: Long): LetterRecord? = storage[letterId]?.toRecord()

    override fun create(data: NewLetterData): LetterRecord {
        val letterId = sequence.incrementAndGet()
        if (data.fileIds.isNotEmpty()) {
            fileRepository.attachToLetter(
                fileIds = data.fileIds,
                senderId = data.senderId,
                letterId = letterId,
                recipientIds = data.recipientIds,
            )
        }
        val stored = StoredLetter(
            id = letterId,
            senderId = data.senderId,
            subject = data.subject,
            body = data.body,
            sentAt = data.sentAt,
            readAtByRecipient = data.recipientIds.sorted().associateWith { null }.toMutableMap(),
        )
        storage[letterId] = stored
        return stored.toRecord()
    }

    override fun markAsRead(letterId: Long, userId: Long, readAt: OffsetDateTime): Boolean {
        val stored = storage[letterId]
        val shouldMark = stored != null &&
            userId in stored.readAtByRecipient &&
            stored.readAtByRecipient[userId] == null
        if (shouldMark) {
            stored.readAtByRecipient[userId] = readAt
        }
        return shouldMark
    }

    private fun StoredLetter.toRecord(): LetterRecord {
        val sender = checkNotNull(userRepository.findById(senderId)) {
            "Sender $senderId not found in InMemoryUserRepository"
        }
        val recipients = readAtByRecipient.entries
            .sortedBy { it.key }
            .map { (recipientId, readAt) ->
                val user = checkNotNull(userRepository.findById(recipientId)) {
                    "Recipient $recipientId not found in InMemoryUserRepository"
                }
                LetterRecipientRecord(userId = recipientId, fullName = user.fullName, readAt = readAt)
            }
        return LetterRecord(
            id = id,
            senderId = senderId,
            senderName = sender.fullName,
            recipients = recipients,
            subject = subject,
            body = body,
            sentAt = sentAt,
            files = fileRepository.findByLetter(id),
        )
    }

    private data class StoredLetter(
        val id: Long,
        val senderId: Long,
        val subject: String,
        val body: String,
        val sentAt: OffsetDateTime,
        val readAtByRecipient: MutableMap<Long, OffsetDateTime?>,
    )
}
