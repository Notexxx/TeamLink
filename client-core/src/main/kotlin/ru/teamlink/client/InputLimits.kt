package ru.teamlink.client

private const val MIN_QUERY_LENGTH = 2
private const val MAX_QUERY_LENGTH = 200
private const val MAX_MESSAGE_LENGTH = 4_000
private const val MAX_LETTER_LENGTH = 50_000

internal fun searchHint(query: String): String? {
    val length = query.trim().length
    if (length < MIN_QUERY_LENGTH) return "Введите хотя бы два символа"
    return lengthError("запрос", length, MAX_QUERY_LENGTH)
}

internal fun messageLengthError(text: String) = lengthError("сообщение", text.trim().length, MAX_MESSAGE_LENGTH)

internal fun letterLengthError(body: String) = lengthError("письмо", body.trim().length, MAX_LETTER_LENGTH)

private fun lengthError(field: String, length: Int, limit: Int): String? =
    if (length > limit) "Сократите $field до $limit символов. Сейчас $length." else null
