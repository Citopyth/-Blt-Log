package com.citopyth.btguard.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.citopyth.btguard.data.DeviceStore
import kotlin.concurrent.thread

@Composable
fun LogScreen() {
    val ctx = LocalContext.current
    val store by DeviceStore.state.collectAsStateWithLifecycle()
    var onlySuspicious by rememberSaveable { mutableStateOf(false) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val events = if (onlySuspicious) store.events.filter { it.suspicious } else store.events

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = onlySuspicious, onClick = { onlySuspicious = !onlySuspicious }, label = { Text("Nur verdächtig") })
            TextButton(onClick = {
                val text = events.joinToString("\n") { e ->
                    "${fmt(e.time)}  ${if (e.suspicious) "⚠ " else ""}${e.name.ifBlank { e.address }} (${e.address}): ${e.kind.label}" +
                        (if (e.note.isNotBlank()) " – ${e.note}" else "")
                }
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "BT-Wächter Log")
                    .putExtra(Intent.EXTRA_TEXT, text.ifEmpty { "Log ist leer." })
                runCatching { ctx.startActivity(Intent.createChooser(send, "Log teilen")) }
            }) { Text("Teilen") }
            TextButton(onClick = { confirmClear = true }) { Text("Leeren") }
        }
        if (events.isEmpty()) Text("Keine Einträge.", Modifier.padding(top = 16.dp))
        LazyColumn {
            itemsIndexed(events, key = { i, e -> "${e.time}-$i" }) { _, e ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(
                        "${if (e.suspicious) "⚠️" else "•"} ${e.name.ifBlank { e.address.ifBlank { "System" } }}",
                        fontWeight = FontWeight.SemiBold,
                        color = if (e.suspicious) Red else MaterialTheme.colorScheme.onSurface,
                    )
                    Text("${e.kind.label} · ${fmt(e.time)}", style = MaterialTheme.typography.labelSmall)
                    if (e.note.isNotBlank()) Text(e.note, style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Log leeren?") },
            text = { Text("Alle ${store.events.size} Einträge werden gelöscht. Geräte und ihre Einstufung bleiben erhalten.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    thread { DeviceStore.clearLog(ctx) }
                }) { Text("Leeren") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Abbrechen") } },
        )
    }
}
