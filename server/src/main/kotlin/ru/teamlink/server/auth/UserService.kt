package ru.teamlink.server.auth

import ru.teamlink.server.common.BadRequestException
import ru.teamlink.server.common.ConflictException
import ru.teamlink.server.common.NotFoundException
import ru.teamlink.shared.dto.Contact
import ru.teamlink.shared.dto.CreateUserRequest
import ru.teamlink.shared.dto.UpdateUserRequest
import ru.teamlink.shared.dto.UserDto

class UserService(
    private val userRepository: UserRepository,
    private val passwordHasher: PasswordHasher,
    private val accessPolicy: AccessPolicy,
    private val onlineUserIds: () -> Set<Long> = { emptySet() },
    private val unreadCountsBySender: (Long) -> Map<Long, Int> = { emptyMap() },
    private val onUserDeactivated: (Long) -> Unit = {},
) {
    fun listUsers(actor: AuthenticatedUser): List<UserDto> {
        accessPolicy.requireAdmin(actor)
        return userRepository.findAll().map { it.toUserDto() }
    }

    fun listContacts(actor: AuthenticatedUser): List<Contact> {
        val online = onlineUserIds()
        val unreadBySender = unreadCountsBySender(actor.id)
        return userRepository.findAll()
            .filter { it.isActive && it.id != actor.id }
            .sortedBy { it.fullName.lowercase() }
            .map {
                Contact(
                    id = it.id,
                    fullName = it.fullName,
                    email = it.email,
                    online = it.id in online,
                    unread = unreadBySender[it.id] ?: 0,
                )
            }
    }

    fun createUser(actor: AuthenticatedUser, request: CreateUserRequest): UserDto {
        accessPolicy.requireAdmin(actor)

        val email = validateEmail(request.email)
        val fullName = validateFullName(request.fullName)
        validatePassword(request.password)

        if (userRepository.findByEmail(email) != null) {
            throw ConflictException("Пользователь с таким e-mail уже существует.")
        }

        val created = userRepository.create(
            NewUserData(
                email = email,
                fullName = fullName,
                passwordHash = passwordHasher.hash(request.password),
                role = request.role,
            ),
        )
        return created.toUserDto()
    }

    fun updateUser(actor: AuthenticatedUser, targetUserId: Long, request: UpdateUserRequest): UserDto {
        accessPolicy.requireAdmin(actor)

        if (actor.id == targetUserId && request.isActive == false) {
            throw BadRequestException("Нельзя заблокировать собственную учётную запись.")
        }

        val fullName = request.fullName?.let(::validateFullName)
        val passwordHash = request.password?.let { rawPassword ->
            validatePassword(rawPassword)
            passwordHasher.hash(rawPassword)
        }

        val updated = userRepository.update(
            id = targetUserId,
            data = UpdateUserData(
                fullName = fullName,
                role = request.role,
                isActive = request.isActive,
                passwordHash = passwordHash,
                emailNotify = request.emailNotify,
            ),
        ) ?: throw NotFoundException("Пользователь не найден.")

        if (request.isActive == false) {
            onUserDeactivated(targetUserId)
        }

        return updated.toUserDto()
    }

    private fun validateEmail(rawEmail: String): String {
        val email = rawEmail.trim().lowercase()
        val atIndex = email.indexOf('@')
        val valid = email.isNotEmpty() &&
            email.length <= MAX_EMAIL_LENGTH &&
            atIndex > 0 &&
            atIndex < email.lastIndex &&
            !email.any { it.isWhitespace() }
        if (!valid) {
            throw BadRequestException("Укажите корректный e-mail.")
        }
        return email
    }

    private fun validateFullName(rawFullName: String): String {
        val fullName = rawFullName.trim()
        if (fullName.isEmpty() || fullName.length > MAX_FULL_NAME_LENGTH) {
            throw BadRequestException("Имя пользователя должно содержать от 1 до $MAX_FULL_NAME_LENGTH символов.")
        }
        return fullName
    }

    private fun validatePassword(password: String) {
        if (password.length < MIN_PASSWORD_LENGTH) {
            throw BadRequestException("Пароль должен содержать не менее $MIN_PASSWORD_LENGTH символов.")
        }
    }

    companion object {
        const val MIN_PASSWORD_LENGTH = 6
        const val MAX_EMAIL_LENGTH = 255
        const val MAX_FULL_NAME_LENGTH = 255
    }
}
