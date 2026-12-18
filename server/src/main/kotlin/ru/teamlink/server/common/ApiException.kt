package ru.teamlink.server.common

import io.ktor.http.HttpStatusCode

sealed class ApiException(
    val status: HttpStatusCode,
    val code: String,
    override val message: String,
) : RuntimeException(message)

class BadRequestException(
    message: String,
    code: String = "BAD_REQUEST",
) : ApiException(HttpStatusCode.BadRequest, code, message)

class UnauthorizedException(
    message: String = "Неверный e-mail или пароль.",
    code: String = "UNAUTHORIZED",
) : ApiException(HttpStatusCode.Unauthorized, code, message)

class ForbiddenException(
    message: String = "Недостаточно прав для выполнения операции.",
    code: String = "FORBIDDEN",
) : ApiException(HttpStatusCode.Forbidden, code, message)

class NotFoundException(
    message: String = "Запрошенный ресурс не найден.",
    code: String = "NOT_FOUND",
) : ApiException(HttpStatusCode.NotFound, code, message)

class ConflictException(
    message: String,
    code: String = "CONFLICT",
) : ApiException(HttpStatusCode.Conflict, code, message)

class AccountLockedException(
    message: String = "Слишком много неудачных попыток входа. Повторите через 15 минут.",
    code: String = "ACCOUNT_LOCKED",
) : ApiException(HttpStatusCode.Locked, code, message)
