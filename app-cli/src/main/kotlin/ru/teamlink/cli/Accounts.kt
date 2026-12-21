package ru.teamlink.cli

import ru.teamlink.client.AdminApi
import ru.teamlink.shared.dto.CreateUserRequest
import ru.teamlink.shared.dto.PasswordChange
import ru.teamlink.shared.dto.ProfileChange
import ru.teamlink.shared.dto.UpdateUserRequest
import ru.teamlink.shared.dto.UserDto
import ru.teamlink.shared.model.Role
import kotlin.time.Clock

private val UserDto.locked: Boolean
    get() = lockedUntil?.let { it > Clock.System.now() } == true

private fun UserDto.summary(): String {
    val status = when {
        !isActive -> "заблокирован"
        locked -> "вход временно заблокирован"
        else -> "активен"
    }
    return "$fullName · $email · ${role.label} · $status"
}

internal suspend fun Workspace.admin() {
    val accounts = api.admin(session)
    menu("Администрирование") {
        val users = accounts.users()
        users.forEach { say(it.summary()) }
        val others = users.filterNot { it.id == user.id }
        option("Создать учётную запись") { createAccount(accounts) }
        option("Заблокировать или разблокировать") {
            val target = choose("Сотрудник", others, UserDto::summary)
            val unblock = !target.isActive || target.locked
            val verb = if (unblock) "Разблокировать" else "Заблокировать"
            if (confirm("$verb ${target.email}?")) {
                val change = UpdateUserRequest(isActive = unblock, unlock = unblock)
                say(accounts.change(target.id, change).summary())
            }
        }
        option("Изменить роль") {
            val target = choose("Сотрудник", others, UserDto::summary)
            val role = choose("Новая роль", Role.entries.filterNot { it == target.role }) { it.label }
            if (confirm("Назначить ${target.email} роль «${role.label}»?")) {
                say(accounts.change(target.id, UpdateUserRequest(role = role)).summary())
            }
        }
        option("Передать проект") { transferProject(accounts, users) }
    }
}

private suspend fun Workspace.createAccount(accounts: AdminApi) {
    val email = value("E-mail")
    val name = value("ФИО")
    val role = choose("Роль", Role.entries) { it.label }
    val password = secret("Временный пароль (от 6 символов)")
    if (confirm("Создать запись $name · $email · ${role.label}?")) {
        val created = accounts.create(CreateUserRequest(email, name, password, role))
        say("Создана запись ${created.email}. При первом входе потребуется сменить пароль.")
    }
}

private suspend fun Workspace.transferProject(accounts: AdminApi, users: List<UserDto>) {
    val names = users.associate { it.id to it.fullName }
    val project = choose("Проект", accounts.projects()) { "${it.name} · ${names[it.ownerId] ?: it.ownerId}" }
    val candidates = users.filter {
        val allowed = it.role == Role.MANAGER || (!demo && it.role == Role.ADMIN)
        allowed && it.isActive && it.id != project.ownerId
    }
    val owner = choose("Новый владелец", candidates, UserDto::summary)
    if (confirm("Передать «${project.name}» сотруднику ${owner.email}?")) {
        accounts.transfer(project.id, owner.id)
        say("Проект передан.")
    }
}

internal suspend fun Workspace.profile() {
    menu("Профиль") {
        say("${user.fullName} · ${user.role.label} · ${user.position.ifBlank { "должность не указана" }}")
        say(if (user.emailNotify) "Уведомления по почте включены" else "Уведомления по почте выключены")
        option("Изменить профиль") {
            val name = ask("ФИО (Enter — оставить)").ifBlank { user.fullName }
            val position = ask("Должность (Enter — оставить, - — очистить)").ifBlank { user.position }
            val notify = confirm("Получать уведомления по почте?")
            if (confirm("Сохранить изменения и выйти?")) {
                api.profile.update(session, ProfileChange(name, position.takeUnless { it == "-" }.orEmpty(), notify))
                say("Профиль изменён. Войдите заново.")
                logout()
            }
        }
        option("Сменить пароль") { changePassword() }
    }
}

internal suspend fun Workspace.changePassword() {
    val previous = secret("Текущий пароль")
    val replacement = secret("Новый пароль (от 6 символов)")
    if (confirm("Сменить пароль и выйти?")) {
        api.profile.password(session, PasswordChange(previous, replacement))
        say("Пароль изменён. Войдите заново.")
        logout()
    }
}
