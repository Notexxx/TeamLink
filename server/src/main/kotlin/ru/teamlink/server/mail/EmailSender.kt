package ru.teamlink.server.mail

import jakarta.mail.Authenticator
import jakarta.mail.PasswordAuthentication
import jakarta.mail.Session
import jakarta.mail.Transport
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import ru.teamlink.server.config.SmtpConfig
import java.nio.charset.StandardCharsets
import java.util.Properties
import jakarta.mail.Message as JakartaMessage

fun interface EmailSender {
    fun send(message: OutgoingEmail)
}

object NoOpEmailSender : EmailSender {
    override fun send(message: OutgoingEmail) = Unit
}

/**
 * Отправитель e-mail уведомлений через SMTP (Jakarta Mail / Angus Mail) с поддержкой UTF-8, AUTH и STARTTLS.
 */
class SmtpEmailSender(
    private val config: SmtpConfig,
) : EmailSender {
    override fun send(message: OutgoingEmail) {
        if (!config.enabled) return

        val hasCredentials = !config.username.isNullOrBlank() && !config.password.isNullOrBlank()
        val properties = buildSmtpProperties(config, hasCredentials)
        val authenticator = if (hasCredentials) {
            object : Authenticator() {
                override fun getPasswordAuthentication(): PasswordAuthentication =
                    PasswordAuthentication(config.username, config.password)
            }
        } else {
            null
        }

        val session = Session.getInstance(properties, authenticator)
        val mimeMessage = MimeMessage(session).apply {
            setFrom(InternetAddress(config.fromAddress, SENDER_DISPLAY_NAME, StandardCharsets.UTF_8.name()))
            setRecipient(JakartaMessage.RecipientType.TO, InternetAddress(sanitizeHeader(message.to)))
            setSubject(sanitizeHeader(message.subject), StandardCharsets.UTF_8.name())
            setText(message.body, StandardCharsets.UTF_8.name())
        }
        Transport.send(mimeMessage)
    }

    private companion object {
        const val SENDER_DISPLAY_NAME = "TeamLink"
    }
}

/**
 * Фоновая обёртка над [EmailSender]: не блокирует HTTP-ответ и логирует недоступность SMTP без потери письма.
 */
class AsyncEmailSender(
    private val delegate: EmailSender,
    private val scope: CoroutineScope,
) : EmailSender {
    private val logger = LoggerFactory.getLogger(AsyncEmailSender::class.java)

    override fun send(message: OutgoingEmail) {
        scope.launch {
            val result = runCatching { delegate.send(message) }
            if (result.isFailure) {
                currentCoroutineContext().ensureActive()
                logger.warn(
                    "Не удалось отправить e-mail уведомление для {}: {}",
                    message.to,
                    result.exceptionOrNull()?.message,
                )
            }
        }
    }
}

private fun buildSmtpProperties(config: SmtpConfig, hasCredentials: Boolean): Properties {
    val localDomain = config.fromAddress.substringAfter('@', missingDelimiterValue = "teamlink.local")
        .ifBlank { "teamlink.local" }
    return Properties().apply {
        put("mail.smtp.host", config.host)
        put("mail.smtp.port", config.port.toString())
        put("mail.smtp.localhost", localDomain)
        put("mail.host", localDomain)
        put("mail.smtp.connectiontimeout", config.timeoutMs.toString())
        put("mail.smtp.timeout", config.timeoutMs.toString())
        put("mail.smtp.writetimeout", config.timeoutMs.toString())
        put("mail.smtp.starttls.enable", config.startTls.toString())
        put("mail.smtp.auth", hasCredentials.toString())
    }
}

private fun sanitizeHeader(value: String): String =
    value.replace("\r", " ").replace("\n", " ").trim()
