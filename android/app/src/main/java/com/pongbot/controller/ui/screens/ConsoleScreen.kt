package com.pongbot.controller.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pongbot.controller.ui.LogEntry
import com.pongbot.controller.ui.LogKind
import com.pongbot.controller.ui.PongbotActions
import com.pongbot.controller.ui.UiState
import com.pongbot.controller.ui.theme.Pong

@Composable
fun ConsoleScreen(state: UiState, actions: PongbotActions, padding: PaddingValues) {
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(state.log.lastOrNull()?.id) {
        if (state.log.isNotEmpty()) listState.animateScrollToItem(state.log.lastIndex)
    }
    Column(
        Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(QUICK_COMMANDS) { (command, label) ->
                AssistChip(onClick = { actions.sendRaw(command) }, enabled = state.connected, label = { Text("$command  $label") })
            }
        }
        Surface(Modifier.weight(1f).fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = Pong.Card) {
            Column {
                Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Serial log", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    IconButton(onClick = actions::clearLog) {
                        Icon(Icons.Default.Delete, contentDescription = "Clear the log", tint = Pong.TextMuted)
                    }
                }
                if (state.log.isEmpty()) {
                    Text(
                        "Commands you send and what the robot answers show up here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Pong.TextMuted,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                LazyColumn(state = listState, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
                    items(state.log, key = { it.id }) { entry -> LogLine(entry) }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val send = {
                actions.sendRaw(input)
                input = ""
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.take(16) },
                placeholder = { Text("Type a command, e.g. p353-2") },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                modifier = Modifier.weight(1f),
                enabled = state.connected,
            )
            Spacer(Modifier.width(8.dp))
            FilledIconButton(
                onClick = send,
                enabled = state.connected && input.isNotBlank(),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Pong.Orange),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
            }
        }
    }
}

@Composable
private fun LogLine(entry: LogEntry) {
    val (prefix, color) = when (entry.kind) {
        LogKind.SENT -> "› " to Pong.OrangeSoft
        LogKind.RECEIVED -> "  " to Pong.Text
        LogKind.INFO -> "• " to Pong.Green
        LogKind.ERROR -> "! " to Pong.Red
    }
    Row {
        Text(prefix, color = color, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp)
        Text(entry.text, color = color, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
    }
}

private val QUICK_COMMANDS = listOf(
    "R" to "status",
    "p0" to "stop drill",
    "x0" to "stop feeding",
    "B0" to "top wheel off",
    "b0" to "bottom wheel off",
    "U" to "save",
)
