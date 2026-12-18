package ru.teamlink.client

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import ru.teamlink.shared.dto.ResultKind
import ru.teamlink.shared.dto.SearchHit

internal class SearchState {
    var focusRequest by mutableIntStateOf(0)
    var query by mutableStateOf("")
        private set
    var kind by mutableStateOf<ResultKind?>(null)
        private set
    val list = LazyListState()

    fun change(value: String) {
        query = value
        filter(null)
    }

    fun filter(value: ResultKind?) {
        kind = value
        list.requestScrollToItem(0)
    }
}

@Composable
internal fun searchPage(hub: SearchHub) {
    val search = hub.search
    val text = search.query.trim()
    var results by remember(text) { mutableStateOf<List<SearchHit>?>(null) }
    LaunchedEffect(text) {
        if (text.length >= 2) {
            delay(SEARCH_DELAY)
            hub.load {
                val rows = hub.client.search.find(hub.session, text)
                if (search.kind != null && rows.none { it.target.kind == search.kind }) search.filter(null)
                results = rows
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        searchInput(hub)
        val matches = results
        when {
            text.length < 2 -> Text("Введите хотя бы два символа")
            hub.error != null -> Text(hub.error.orEmpty(), color = MaterialTheme.colorScheme.error)
            matches == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            matches.isEmpty() -> Text("Ничего не найдено")
            else -> searchResults(hub, matches)
        }
    }
}

@Composable
private fun searchInput(hub: SearchHub) {
    val search = hub.search
    val focus = remember { FocusRequester() }
    LaunchedEffect(search.focusRequest) { focus.requestFocus() }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Поиск", style = MaterialTheme.typography.titleLarge)
        if (search.query.isNotEmpty()) {
            TextButton(onClick = {
                search.change("")
                hub.error = null
                focus.requestFocus()
            }) { Text("Очистить") }
        }
    }
    OutlinedTextField(
        search.query,
        {
            hub.error = null
            search.change(it)
        },
        Modifier.fillMaxWidth().focusRequester(focus),
        singleLine = true,
        label = { Text("Темы, комментарии, переписка и имена файлов") },
    )
}

private fun ResultKind.title() = when (this) {
    ResultKind.TOPIC -> "Темы"
    ResultKind.COMMENT -> "Комментарии"
    ResultKind.MAIL -> "Письма"
    ResultKind.MESSAGE -> "Сообщения"
    ResultKind.PROJECT -> "Проекты"
}

@Composable
private fun searchResults(hub: SearchHub, results: List<SearchHit>) {
    val state = hub.search
    val groups = remember(results) { results.groupBy { it.target.kind } }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = state.kind == null,
            onClick = { state.filter(null) },
            label = { Text("Все · ${results.size}") },
        )
        groups.forEach { (kind, rows) ->
            FilterChip(
                selected = state.kind == kind,
                onClick = { state.filter(kind) },
                label = { Text("${kind.title()} · ${rows.size}") },
            )
        }
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().padding(end = 14.dp), state = state.list) {
            groups.forEach { (kind, rows) ->
                if (state.kind == null || state.kind == kind) {
                    item { Text(kind.title(), style = MaterialTheme.typography.titleMedium) }
                    items(rows) { row ->
                        resultRow(row, state.query.trim()) { hub.open(row.target) }
                        HorizontalDivider()
                    }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(state.list), Modifier.align(Alignment.CenterEnd))
    }
}

@Composable
private fun resultRow(row: SearchHit, query: String, open: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = open).padding(vertical = 12.dp, horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (row.context.isNotBlank()) {
            Text(row.context, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Text(searchFragment(row.title, query), fontWeight = FontWeight.SemiBold)
        if (row.preview.isNotBlank()) Text(searchFragment(row.preview, query))
    }
}

internal fun searchFragment(value: String, query: String): AnnotatedString {
    val position = value.indexOf(query, ignoreCase = true)
    val start = (position - BEFORE_MATCH).coerceAtLeast(0)
    val end = (start + FRAGMENT_LENGTH + query.length).coerceAtMost(value.length)
    val fragment = value.substring(start, end).replace(Regex("\\s"), " ")
    return buildAnnotatedString {
        if (start > 0) append("…")
        val prefix = length
        append(fragment)
        if (end < value.length) append("…")
        if (query.isNotEmpty() && position >= 0) {
            val first = prefix + position - start
            addStyle(SpanStyle(background = matchColor), first, first + query.length)
        }
    }
}

private const val BEFORE_MATCH = 50
private const val FRAGMENT_LENGTH = 160
internal val matchColor = Color(0xFFFFEDB0)

private const val SEARCH_DELAY = 250L
