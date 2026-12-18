package ru.teamlink.client

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ru.teamlink.shared.dto.Notice
import ru.teamlink.shared.dto.ResultKind

internal enum class NoticeGroup(val label: String) {
    ALL("Все"),
    DISCUSSIONS("Обсуждения"),
    MAIL("Письма"),
    CHAT("Чаты"),
}

internal class NotificationFilters {
    val list = LazyListState()
    var group by mutableStateOf(NoticeGroup.ALL)
        private set
    var unreadOnly by mutableStateOf(false)
        private set

    fun change(category: NoticeGroup = group, unread: Boolean = unreadOnly) {
        group = category
        unreadOnly = unread
        list.requestScrollToItem(0)
    }

    fun visible(rows: List<Notice>) = rows.filter { item ->
        (!unreadOnly || !item.read) && when (group) {
            NoticeGroup.ALL -> true
            NoticeGroup.DISCUSSIONS -> item.target.projectId != null
            NoticeGroup.MAIL -> item.target.kind == ResultKind.MAIL
            NoticeGroup.CHAT -> item.target.kind == ResultKind.MESSAGE
        }
    }
}

@Composable
internal fun noticePage(hub: NoticeState) {
    val filters = hub.notifications
    val rows = filters.visible(hub.notices)
    val ids = rows.filterNot { it.read }.map { it.id }.toSet()
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Уведомления", style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = hub::reload, enabled = !hub.busy) { Text("Обновить") }
            if (ids.isNotEmpty()) {
                TextButton(onClick = { hub.run { hub.mark(ids) } }, enabled = !hub.busy) {
                    Text(if (filters.group == NoticeGroup.ALL) "Прочитать все" else "Прочитать в разделе · ${ids.size}")
                }
            }
        }
        hub.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        noticeFilters(filters)
        when {
            hub.notices.isEmpty() -> Text("Уведомлений пока нет")
            rows.isEmpty() -> Text("По выбранным условиям уведомлений нет")
            else -> notificationList(hub, rows)
        }
    }
}

@Composable
private fun noticeFilters(filters: NotificationFilters) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NoticeGroup.entries.forEach { group ->
            FilterChip(
                selected = filters.group == group,
                onClick = { filters.change(group) },
                label = { Text(group.label) },
            )
        }
        FilterChip(
            selected = filters.unreadOnly,
            onClick = { filters.change(unread = !filters.unreadOnly) },
            label = { Text("Только непрочитанные") },
        )
    }
}

@Composable
private fun notificationList(hub: NoticeState, rows: List<Notice>) {
    val list = hub.notifications.list
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().padding(end = 14.dp), state = list) {
            items(rows, key = { it.id }) { row ->
                Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        val label = if (row.read) "Прочитано" else "Новое"
                        mailEntry(row.text, "$label · ${timeLabel(row.time)}", !row.read) {
                            if (!hub.busy) hub.open(row)
                        }
                    }
                    if (!row.read) {
                        TextButton(onClick = { hub.run { hub.mark(setOf(row.id)) } }, enabled = !hub.busy) {
                            Text("Прочитано", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                HorizontalDivider()
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd))
    }
}
