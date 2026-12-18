package ru.teamlink.server.mail

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.teamlink.server.config.SmtpConfig
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class SmtpEmailSenderTest {
    @Test
    fun `SmtpEmailSender transmits UTF-8 message over SMTP and strips CRLF in headers`() {
        val transcript = AtomicReference("")
        val done = CountDownLatch(1)

        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val worker = thread(isDaemon = true) {
                server.accept().use { socket ->
                    transcript.set(handleSmtpSession(socket))
                    done.countDown()
                }
            }

            val sender = SmtpEmailSender(
                SmtpConfig(
                    enabled = true,
                    host = "127.0.0.1",
                    port = server.localPort,
                    fromAddress = "noreply@teamlink.local",
                    timeoutMs = SMTP_TIMEOUT_MS,
                ),
            )

            sender.send(
                OutgoingEmail(
                    to = "executor@teamlink.test",
                    subject = "[TeamLink] Новое письмо:\r\nX-Injected: evil",
                    body = "Привет! Открой TeamLink.",
                ),
            )

            assertTrue(done.await(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS))
            worker.join(JOIN_TIMEOUT_MS)
        }

        val raw = transcript.get()
        assertTrue(raw.contains("MAIL FROM:<noreply@teamlink.local>"))
        assertTrue(raw.contains("RCPT TO:<executor@teamlink.test>"))
        assertTrue(raw.contains("Subject: =?UTF-8?"))
        assertTrue(raw.lines().none { it.startsWith("X-Injected:") })
    }

    @Test
    fun `SmtpEmailSender does nothing when disabled`() {
        val sender = SmtpEmailSender(
            SmtpConfig(enabled = false, host = "127.0.0.1", port = 1),
        )
        sender.send(OutgoingEmail("user@teamlink.test", "Тема", "Тело"))
    }

    @Test
    fun `AsyncEmailSender executes in background and absorbs delegate errors`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val invoked = AtomicBoolean(false)
        try {
            val async = AsyncEmailSender(
                delegate = EmailSender {
                    invoked.set(true)
                    error("SMTP unreachable")
                },
                scope = scope,
            )

            async.send(OutgoingEmail("user@teamlink.test", "Тема", "Тело"))
            withTimeout(ASYNC_TIMEOUT_MS) {
                while (!invoked.get()) {
                    delay(POLL_DELAY_MS)
                }
            }
            assertTrue(invoked.get())
        } finally {
            scope.cancel()
        }
    }

    private companion object {
        const val SMTP_TIMEOUT_MS = 3_000
        const val LATCH_TIMEOUT_SECONDS = 5L
        const val JOIN_TIMEOUT_MS = 2_000L
        const val ASYNC_TIMEOUT_MS = 3_000L
        const val POLL_DELAY_MS = 15L
    }
}

private enum class SmtpAction {
    CONTINUE,
    ENTER_DATA,
    CLOSE,
}

private fun handleSmtpSession(socket: java.net.Socket): String {
    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
    val writer = PrintWriter(OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true)
    val log = StringBuilder()

    writer.println("220 localhost ESMTP Mock")
    var inData = false
    var active = true
    while (active) {
        val line = reader.readLine()
        if (line == null) {
            active = false
        } else {
            log.appendLine(line)
            if (inData) {
                if (line == ".") {
                    inData = false
                    writer.println("250 OK")
                }
            } else {
                when (respondSmtpCommand(line, writer)) {
                    SmtpAction.CONTINUE -> Unit
                    SmtpAction.ENTER_DATA -> inData = true
                    SmtpAction.CLOSE -> active = false
                }
            }
        }
    }
    return log.toString()
}

private fun respondSmtpCommand(line: String, writer: PrintWriter): SmtpAction {
    val upper = line.uppercase()
    return when {
        upper.startsWith("EHLO") || upper.startsWith("HELO") -> {
            writer.println("250 localhost")
            SmtpAction.CONTINUE
        }

        upper == "DATA" -> {
            writer.println("354 End data with <CR><LF>.<CR><LF>")
            SmtpAction.ENTER_DATA
        }

        upper == "QUIT" -> {
            writer.println("221 Bye")
            SmtpAction.CLOSE
        }

        else -> {
            writer.println("250 OK")
            SmtpAction.CONTINUE
        }
    }
}
