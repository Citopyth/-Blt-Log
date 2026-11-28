package com.citopyth.btguard.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.citopyth.btguard.bt.Bt
import com.citopyth.btguard.bt.Vendors
import com.citopyth.btguard.core.DeviceRecord
import com.citopyth.btguard.core.MacUtil
import com.citopyth.btguard.core.Trust
import com.citopyth.btguard.data.DeviceStore
import kotlin.concurrent.thread

private enum class Filter(val label: String) { ALL("Alle"), UNKNOWN("Unbekannt"), TRUSTED("Vertraut"), BLOCKED("Blockiert"), TRAP("Falle") }

@Composable
fun DevicesScreen() {
    val ctx = LocalContext.current
    val store by DeviceStore.state.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }

    val devices = store.devices.values
        .filter {
            when (filter) {
                Filter.ALL -> true
                Filter.UNKNOWN -> it.trust == Trust.UNKNOWN
                Filter.TRUSTED -> it.trust == Trust.TRUSTED
                Filter.BLOCKED -> it.trust == Trust.BLOCKED
                Filter.TRAP -> it.trapHits > 0
            }
        }
        .sortedWith(compareByDescending<DeviceRecord> { it.connected }.thenByDescending { it.lastSeen })

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Filter.entries.forEach { f ->
                FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
            }
        }
        if (devices.isEmpty()) {
            Text(
                "Noch keine Geräte. Sobald sich etwas mit deinem Handy verbindet, koppelt oder die Falle berührt, erscheint es hier.",
                Modifier.padding(top = 24.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            items(devices, key = { it.address }) { d ->
                ElevatedCard(Modifier.fillMaxWidth().clickable { selected = d.address }) {
                    Column(Modifier.padding(12.dp)) {
                        Row {
                            Text("${trustIcon(d.trust)} ${d.label}", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            if (d.connected) StatusPill("verbunden", Green)
                        }
                        Text(
                            listOfNotNull(d.kind.ifBlank { null }, d.vendor, d.address).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "Zuletzt ${fmt(d.lastSeen)} · ${d.connectCount}× verbunden" +
                                (if (d.trapHits > 0) " · 🪤 ${d.trapHits}× in der Falle" else "") +
                                (if (d.input) " · ⌨️ Eingabegerät" else ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    val record = selected?.let { store.devices[it] }
    if (record != null) {
        // Devices imported from the bond list have no manufacturer yet; the offline lookup is cheap.
        LaunchedEffect(record.address) {
            if (record.vendor == null) thread { DeviceStore.setVendor(ctx, record.address, Vendors.describe(ctx, record.address)) }
        }
        val bonded = Bt.isBonded(ctx, record.address)
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(record.label) },
            text = {
                Column {
                    Text("Adresse: ${record.address} (${MacUtil.kindLabel(record.address)})")
                    Text("Hersteller: ${record.vendor ?: "–"}")
                    Text("Typ: ${record.kind.ifBlank { "–" }}")
                    Text("Zuerst gesehen: ${fmt(record.firstSeen)}")
                    Text("Status: ${record.trust.label}" + if (bonded) " · gekoppelt" else "")
                    if (MacUtil.isRandom(record.address)) {
                        Text(
                            "Zufallsadressen ändern sich regelmäßig. Dasselbe Gerät kann später mit neuer Adresse auftauchen.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Trust.entries.forEach { t ->
                            FilterChip(
                                selected = record.trust == t,
                                onClick = { thread { DeviceStore.setTrust(ctx, record.address, t) } },
                                label = { Text(t.label) },
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Schließen") } },
            dismissButton = {
                Row {
                    if (bonded) {
                        // Apps may no longer unpair devices themselves (system API since Android 12).
                        TextButton(onClick = { Bt.openBluetoothSettings(ctx) }) { Text("Entkoppeln …") }
                    }
                    TextButton(onClick = {
                        val address = record.address
                        selected = null
                        thread { DeviceStore.remove(ctx, address) }
                    }) { Text("Entfernen") }
                }
            },
        )
    }
}
