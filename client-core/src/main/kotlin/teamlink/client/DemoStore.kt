package teamlink.client

import kotlinx.serialization.json.Json
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.time.Instant
import java.util.Locale
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.name

internal const val MAX_ATTACHMENTS = 5
internal const val MAX_FILE_SIZE = 20 * 1024 * 1024
internal val supportedExtensions = setOf(
    "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "png", "jpg", "jpeg", "webp", "txt", "csv",
)

internal class DemoStore(
    private val directory: Path = Path.of(
        System.getProperty("teamlink.demo.dir") ?: Path.of(System.getProperty("user.home"), ".teamlink-demo").toString(),
    ),
) {
    private val dataPath = directory.resolve("projects.json")
    private val lockPath = directory.resolve("projects.lock")
    private val filesDirectory = directory.resolve("attachments")
    private val json = Json { ignoreUnknownKeys = true }

    fun read(): DemoData = locked { readData() }

    fun renewSession(userId: String, sessionKey: String) = locked {
        val data = readData()
        val timestamp = System.currentTimeMillis()
        val open = data.sessions.filterValues { it.expiresAt > timestamp }
        val renewed = if (data.people.any { it.id == userId && it.active }) {
            open + (sessionKey to DemoSession(userId, timestamp + 6_000))
        } else open - sessionKey
        if (renewed != data.sessions) writeData(data.copy(sessions = renewed))
    }

    fun closeSession(sessionKey: String) = locked {
        val data = readData()
        if (sessionKey in data.sessions) writeData(data.copy(sessions = data.sessions - sessionKey))
    }

    fun addProject(person: Person, title: String, description: String): String = update(person) { data ->
        require(data.user(person).role == Role.MANAGER) { "Создавать проекты может менеджер." }
        val name = data.projectName(person.id, title)
        val project = Project(newId(), name, description.trim(), person.id, setOf(person.id),
            joinedAt = mapOf(person.id to now()))
        data.copy(projects = data.projects + project) to project.id
    }

    fun editProject(person: Person, projectId: String, title: String, description: String) = change(person) { data ->
        val project = data.owned(person, projectId)
        data.withProject(project.copy(title = data.projectName(person.id, title, projectId), description = description.trim()))
    }

    fun setMember(person: Person, projectId: String, memberId: String, included: Boolean) = change(person) { data ->
        val project = data.owned(person, projectId)
        require(memberId != project.ownerId && data.people.any { it.id == memberId && (!included || it.active) }) {
            "Выберите сотрудника."
        }
        if (included == (memberId in project.memberIds)) return@change data
        val updated = if (included) {
            project.copy(memberIds = project.memberIds + memberId, joinedAt = project.joinedAt + (memberId to now()))
        } else {
            project.copy(memberIds = project.memberIds - memberId, joinedAt = project.joinedAt - memberId)
        }
        val next = data.withProject(updated)
        if (included) next.notify(listOf(memberId), "Вы добавлены в проект «${project.title}»",
            Destination(Section.PROJECTS, project.id)) else next
    }

    fun setArchived(person: Person, projectId: String, archived: Boolean) = change(person) { data ->
        val project = data.owned(person, projectId, allowArchived = true)
        data.withProject(project.copy(archived = archived))
    }

    fun saveCategory(person: Person, projectId: String, categoryId: String?, name: String, color: Long) =
        change(person) { data ->
            val project = data.owned(person, projectId)
            val title = name.trim()
            require(title.isNotEmpty()) { "Введите название категории." }
            require(TopicCategory.entries.none { it.label.equals(title, true) } &&
                project.categories.none { it.id != categoryId && it.name.equals(title, true) }) { "Такая категория уже есть." }
            val category = ProjectCategory(categoryId ?: newId(), title, color)
            val categories = if (categoryId == null) project.categories + category
                else project.categories.map { if (it.id == categoryId) category else it }
            data.withProject(project.copy(categories = categories))
        }

    fun addTopic(person: Person, projectId: String, title: String, body: String, label: TopicLabel): String =
        update(person) { data ->
            val project = data.memberProject(person, projectId, writable = true)
            project.checkLabel(label)
            val topic = Topic(newId(), topicTitle(title), body.trim(), label.standard, person.id, now(),
                customCategoryId = label.custom?.id)
            data.withProject(project.copy(topics = project.topics + topic))
                .notify(project.memberIds - person.id, "Новая тема «${topic.title}»",
                    Destination(Section.PROJECTS, project.id, topic.id)) to topic.id
        }

    fun editTopic(person: Person, projectId: String, topicId: String, title: String, body: String, label: TopicLabel) =
        change(person) { data ->
            val project = data.owned(person, projectId)
            project.checkLabel(label)
            val topic = project.findTopic(topicId)
            data.withProject(project.withTopic(topic.copy(title = topicTitle(title), body = body.trim(),
                category = label.standard, customCategoryId = label.custom?.id)))
        }

    fun setTopicStatus(person: Person, projectId: String, topicId: String, closed: Boolean) = change(person) { data ->
        val project = data.owned(person, projectId)
        val topic = project.findTopic(topicId)
        data.withProject(project.withTopic(topic.copy(closed = closed))).notify(
            project.memberIds - person.id, "Тема «${topic.title}» ${if (closed) "закрыта" else "открыта"}",
            Destination(Section.PROJECTS, project.id, topic.id))
    }

    fun setTopicCategory(person: Person, projectId: String, topicId: String, label: TopicLabel) = change(person) { data ->
        val project = data.owned(person, projectId)
        project.checkLabel(label)
        val topic = project.findTopic(topicId)
        data.withProject(project.withTopic(topic.copy(category = label.standard, customCategoryId = label.custom?.id)))
    }

    fun addComment(person: Person, projectId: String, topicId: String, body: String, paths: List<Path>) = locked {
        val data = readData()
        val project = data.memberProject(person, projectId, writable = true)
        val topic = project.findTopic(topicId)
        require(!topic.closed) { "Тема закрыта." }
        require(body.isNotBlank()) { "Введите текст комментария." }
        require(paths.size <= MAX_ATTACHMENTS) { "К комментарию можно прикрепить до 5 файлов." }
        withAttachments(paths) { files ->
            val comment = Comment(newId(), person.id, body.trim(), now(), files)
            writeData(data.withProject(project.withTopic(topic.copy(comments = topic.comments + comment)))
                .notify(project.memberIds - person.id, "Новый комментарий в теме «${topic.title}»",
                    Destination(Section.PROJECTS, project.id, topic.id, comment.id)))
        }
    }

    fun editComment(person: Person, projectId: String, topicId: String, commentId: String, body: String) = change(person) { data ->
        val project = data.memberProject(person, projectId, writable = true)
        val topic = project.findTopic(topicId)
        val comment = topic.comments.find { it.id == commentId }
        require(comment?.authorId == person.id && !topic.closed) { "Комментарий недоступен для изменения." }
        require(body.isNotBlank()) { "Введите текст комментария." }
        val updated = requireNotNull(comment).copy(body = body.trim(), editedAt = now())
        data.withProject(project.withTopic(topic.copy(comments = topic.comments.map { if (it.id == commentId) updated else it })))
    }

    fun sendMessage(person: Person, contactId: String, id: String, body: String) = change(person) { data ->
        if (data.messages.any { it.id == id && it.senderId == person.id }) return@change data
        require(contactId != person.id && data.people.any { it.id == contactId && it.active }) { "Получатель недоступен." }
        require(body.isNotBlank()) { "Введите сообщение." }
        val message = DirectMessage(id, person.id, contactId, body.trim(), now())
        data.copy(messages = data.messages + message).notify(listOf(contactId),
            "Сообщение от ${data.personName(person.id)}", Destination(Section.CHAT, itemId = person.id))
    }

    fun readDialog(person: Person, contactId: String) = change(person) { data ->
        data.copy(messages = data.messages.map {
            if (it.senderId == contactId && it.recipientId == person.id && !it.read) it.copy(read = true) else it
        })
    }

    fun sendLetter(person: Person, recipients: Set<String>, subject: String, body: String, paths: List<Path>) = locked {
        val data = readData()
        data.user(person)
        require(recipients.isNotEmpty() && recipients.all { id -> id != person.id && data.people.any { it.id == id && it.active } }) {
            "Выберите доступных получателей."
        }
        require(subject.isNotBlank() && body.isNotBlank()) { "Заполните тему и текст письма." }
        withAttachments(paths) { attachments ->
            val letter = Letter(newId(), person.id, recipients, subject.trim(), body.trim(), now(), attachments)
            writeData(data.copy(letters = data.letters + letter).notify(recipients, "Новое письмо «${letter.subject}»",
                Destination(Section.INBOX, itemId = letter.id)))
        }
    }

    fun readLetter(person: Person, letterId: String) = change(person) { data ->
        data.copy(letters = data.letters.map {
            if (it.id == letterId && person.id in it.recipients) it.copy(readBy = it.readBy + person.id) else it
        })
    }

    fun readNotices(person: Person, noticeId: String? = null) = change(person) { data ->
        data.copy(notices = data.notices.map {
            if (it.userId == person.id && (noticeId == null || it.id == noticeId)) it.copy(read = true) else it
        })
    }

    fun saveProfile(person: Person, name: String, position: String, emailNotifications: Boolean) = change(person) { data ->
        require(name.isNotBlank()) { "Введите имя." }
        data.withPerson(data.user(person).copy(name = name.trim(), position = position.trim(), emailNotifications = emailNotifications))
    }

    fun saveAccount(admin: Person, accountId: String?, name: String, email: String, role: Role, active: Boolean) =
        change(admin) { data ->
            require(data.user(admin).role == Role.ADMIN) { "Раздел доступен администратору." }
            val address = email.trim()
            require(name.isNotBlank() && Regex("""[^\s@]+@[^\s@]+\.[^\s@]+""").matches(address)) {
                "Введите имя и корректный e-mail."
            }
            require(data.people.none { it.id != accountId && it.email.equals(address, true) }) { "Этот e-mail уже используется." }
            require(accountId != admin.id || (active && role == Role.ADMIN)) { "Свою роль и доступ изменять нельзя." }
            val previous = accountId?.let { id -> requireNotNull(data.people.find { it.id == id }) }
            require(role == Role.MANAGER || data.projects.none { it.ownerId == accountId }) {
                "Сначала передайте проекты другому менеджеру."
            }
            val account = previous ?: Person(newId(), name.trim(), address, role)
            data.withPerson(account.copy(name = name.trim(), email = address, role = role, active = active))
        }

    fun transferProject(admin: Person, projectId: String, newOwnerId: String) = change(admin) { data ->
        require(data.user(admin).role == Role.ADMIN) { "Раздел доступен администратору." }
        require(data.people.any { it.id == newOwnerId && it.role == Role.MANAGER && it.active }) { "Выберите активного менеджера." }
        val project = data.findProject(projectId)
        data.projectName(newOwnerId, project.title, project.id)
        data.withProject(project.copy(ownerId = newOwnerId, memberIds = project.memberIds + newOwnerId,
            joinedAt = project.joinedAt + (newOwnerId to (project.joinedAt[newOwnerId] ?: now()))))
    }

    fun download(person: Person, destination: Destination, attachmentId: String, target: Path) = locked {
        val data = readData()
        data.user(person)
        val available = when (destination.section) {
            Section.PROJECTS -> data.memberProject(person, requireNotNull(destination.projectId))
                .topics.flatMap { topic -> topic.comments.flatMap(Comment::files) }
            Section.INBOX, Section.SENT -> data.letters.find { it.id == destination.itemId && it.visibleTo(person.id) }?.files.orEmpty()
            else -> emptyList()
        }
        require(available.any { it.id == attachmentId }) { "Файл не найден." }
        val temporary = Files.createTempFile(target.toAbsolutePath().parent, ".teamlink-download-", ".tmp")
        try {
            Files.copy(filesDirectory.resolve(attachmentId), temporary, REPLACE_EXISTING)
            Files.move(temporary, target, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun change(person: Person, transform: (DemoData) -> DemoData) =
        update(person) { data -> transform(data) to Unit }

    private fun <T> update(person: Person, transform: (DemoData) -> Pair<DemoData, T>): T = locked {
        val data = readData()
        data.user(person)
        val (updated, result) = transform(data)
        if (data != updated) writeData(updated)
        result
    }

    private fun withAttachments(paths: List<Path>, commit: (List<Attachment>) -> Unit) {
        val saved = mutableListOf<Attachment>()
        try {
            paths.forEach { saved += saveAttachment(it) }
            commit(saved.toList())
        } catch (failure: Exception) {
            saved.forEach { attachment ->
                runCatching { Files.deleteIfExists(filesDirectory.resolve(attachment.id)) }
                    .onFailure(failure::addSuppressed)
            }
            throw failure
        }
    }

    private fun saveAttachment(path: Path): Attachment {
        require(Files.isRegularFile(path) && path.extension.lowercase(Locale.ROOT) in supportedExtensions) {
            "Тип файла «${path.name}» не поддерживается."
        }
        val content = Files.newInputStream(path).use { it.readNBytes(MAX_FILE_SIZE + 1) }
        require(content.size <= MAX_FILE_SIZE) { "Файл «${path.name}» превышает 20 МБ." }
        val attachment = Attachment(newId(), path.name, content.size)
        Files.createDirectories(filesDirectory)
        val temporary = Files.createTempFile(filesDirectory, "upload-", ".tmp")
        try {
            Files.write(temporary, content)
            Files.move(temporary, filesDirectory.resolve(attachment.id), ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temporary)
        }
        return attachment
    }

    private fun readData(): DemoData = if (dataPath.exists()) {
        json.decodeFromString<DemoData>(Files.readString(dataPath))
    } else {
        initialData().also(::writeData)
    }

    private fun writeData(data: DemoData) {
        val temporary = Files.createTempFile(directory, "projects-", ".json")
        try {
            Files.writeString(temporary, json.encodeToString(data))
            Files.move(temporary, dataPath, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun <T> locked(action: () -> T): T = synchronized(processLock) {
        Files.createDirectories(directory)
        FileChannel.open(lockPath, CREATE, WRITE).use { channel ->
            channel.lock().use { action() }
        }
    }

    private companion object {
        val processLock = Any()
    }
}

private fun DemoData.findProject(id: String): Project =
    requireNotNull(projects.find { it.id == id }) { "Проект не найден." }

private fun Project.findTopic(id: String): Topic =
    requireNotNull(topics.find { it.id == id }) { "Тема не найдена." }

private fun DemoData.withProject(project: Project): DemoData =
    copy(projects = projects.map { if (it.id == project.id) project else it })

private fun Project.withTopic(topic: Topic): Project =
    copy(topics = topics.map { if (it.id == topic.id) topic else it })

internal fun now(): String = Instant.now().toString()

private fun DemoData.user(person: Person): Person =
    requireNotNull(people.find { it.id == person.id && it.active }) { "Учётная запись недоступна." }

private fun DemoData.memberProject(person: Person, id: String, writable: Boolean = false): Project {
    val project = findProject(id)
    require(person.id in project.memberIds) { "Нет доступа к проекту." }
    require(!writable || !project.archived) { "Архивный проект доступен только для чтения." }
    return project
}

private fun DemoData.owned(person: Person, id: String, allowArchived: Boolean = false): Project {
    val project = findProject(id)
    require(user(person).role == Role.MANAGER && project.ownerId == person.id) { "Проектом управляет его владелец." }
    require(allowArchived || !project.archived) { "Архивный проект доступен только для чтения." }
    return project
}

private fun DemoData.projectName(ownerId: String, title: String, exclude: String? = null): String {
    val name = title.trim()
    require(name.isNotEmpty()) { "Введите название проекта." }
    require(projects.none { it.id != exclude && it.ownerId == ownerId && it.title.equals(name, true) }) {
        "У менеджера уже есть проект с таким названием."
    }
    return name
}

private fun DemoData.withPerson(person: Person): DemoData =
    copy(people = if (people.any { it.id == person.id }) people.map { if (it.id == person.id) person else it } else people + person)

private fun DemoData.notify(users: Iterable<String>, title: String, destination: Destination): DemoData =
    copy(notices = notices + users.map { Notice(newId(), it, title, now(), destination) })

private fun Project.checkLabel(label: TopicLabel) {
    require(label.custom == null || categories.any { it.id == label.custom.id }) { "Категория недоступна." }
}

private fun topicTitle(title: String): String = title.trim().also {
    require(it.isNotEmpty()) { "Введите заголовок темы." }
}
