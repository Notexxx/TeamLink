package ru.teamlink.client

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.awt.AWTException
import java.awt.Color
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.image.BufferedImage

internal class MinimizedWindow(val title: String, val restore: () -> Unit)

internal val localMinimizedWindow = compositionLocalOf<MinimizedWindow?> { null }

@Composable
internal fun desktopAlerts(hub: NoticeState) {
    val window = localMinimizedWindow.current ?: return
    if (!SystemTray.isSupported() || !hub.loaded) return
    val icon = remember(window) {
        TrayIcon(trayImage(), window.title).apply {
            isImageAutoSize = true
            addActionListener { window.restore() }
        }
    }
    val tray = SystemTray.getSystemTray()
    var installed by remember(icon) { mutableStateOf(false) }
    DisposableEffect(icon) {
        try {
            tray.add(icon)
            installed = true
        } catch (_: AWTException) {
            // Встроенные счётчики доступны и без системного трея.
        }
        onDispose { tray.remove(icon) }
    }
    val notices = hub.notices.count { !it.read }
    var previousNotices by remember { mutableStateOf(notices) }
    LaunchedEffect(notices, installed) {
        val message = when {
            notices > previousNotices -> "Новых уведомлений — $notices"
            else -> null
        }
        if (installed && message != null) icon.displayMessage(window.title, message, TrayIcon.MessageType.INFO)
        previousNotices = notices
    }
}

private fun trayImage(): BufferedImage {
    val size = 32
    val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
    val canvas = image.createGraphics()
    try {
        canvas.color = trayColor
        canvas.fillRoundRect(0, 0, size, size, size / ROUNDING, size / ROUNDING)
        canvas.color = Color.WHITE
        canvas.font = canvas.font.deriveFont(java.awt.Font.BOLD, FONT_SIZE)
        canvas.drawString("T", TEXT_LEFT, BASELINE)
    } finally {
        canvas.dispose()
    }
    return image
}

private val trayColor = Color(0x245AD8)
private const val ROUNDING = 4
private const val FONT_SIZE = 24f
private const val TEXT_LEFT = 8
private const val BASELINE = 25
