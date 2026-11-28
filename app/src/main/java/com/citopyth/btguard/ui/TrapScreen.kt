package com.citopyth.btguard.ui

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.citopyth.btguard.bt.Bt
import com.citopyth.btguard.core.EventKind
import com.citopyth.btguard.data.DeviceStore
import com.citopyth.btguard.data.Prefs
import com.citopyth.btguard.service.WatchService
import com.citopyth.btguard.trap.TrapManager

private val TRAP_KINDS = setOf(EventKind.TRAP_CONNECT, EventKind.TRAP_PROBE, EventKind.TRAP_WRITE, EventKind.TRAP_RFCOMM)

@Composable
fun TrapScreen() {
    val ctx = LocalContext.current
    val trap by TrapManager.state.collectAsStateWithLifecycle()
    val store by DeviceStore.state.collectAsStateWithLifecycle()
    var armed by remember { mutableStateOf(Prefs.trapEnabled(ctx)) }
    var bait by remember { mutableStateOf(Prefs.baitName(ctx)) }
    var rename by remember { mutableStateOf(Prefs.renameForTrap(ctx)) }
    val discoverable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        toast(ctx, if (result.resultCode > 0) "Für ${result.resultCode / 60} Minuten sichtbar" else "Sichtbarkeit abgelehnt")
    }
    val hits = store.events.filter { it.kind in TRAP_KINDS }.take(50)

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Spacer(Modifier.height(12.dp))
            Text("🪤 Bluetooth-Falle", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                "Dein Handy gibt sich als verwundbares Gerät aus. Normale Geräte ignorieren es; wer sich verbindet, " +
                    "es ausliest oder Daten sendet, sucht gezielt nach Opfern — und wird protokolliert.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        item {
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    SwitchRow(
                        "Falle scharf",
                        if (trap.running) "Läuft im Hintergrund (${trap.hitsThisRun} Treffer seit Start)" else "Aus",
                        armed,
                        enabled = Bt.canConnect(ctx) && Bt.canAdvertise(ctx),
                    ) {
                        armed = it
                        Prefs.setTrapEnabled(ctx, it)
                        WatchService.refresh(ctx)
                    }
                    if (!Bt.canConnect(ctx) || !Bt.canAdvertise(ctx)) {
                        Text("Benötigt die Berechtigung „Geräte in der Nähe“ (Schutz-Tab).", color = Amber, style = MaterialTheme.typography.bodySmall)
                    }
                    if (trap.running) {
                        Text(
                            (if (trap.gattActive) "✅ BLE-Köder (UART, Akku, Geräteinfo)" else "❌ BLE-Köder") + "\n" +
                                (if (trap.rfcommActive) "✅ Classic-Köder (serieller Port)" else "❌ Classic-Köder") +
                                (trap.baitName?.let { "\n🏷️ Sichtbar als „$it“" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    trap.errors.forEach { Text("⚠️ $it", color = Red, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        item {
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Köder", fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = bait,
                        onValueChange = { bait = it.take(26) },
                        label = { Text("Ködername") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(onClick = {
                        Prefs.setBaitName(ctx, bait.trim().ifEmpty { Prefs.DEFAULT_BAIT_NAME })
                        if (trap.running) TrapManager.restartIfEnabled(ctx)
                        toast(ctx, "Ködername gespeichert")
                    }) { Text("Übernehmen") }
                    SwitchRow(
                        "Handy-Namen tauschen",
                        "Solange die Falle scharf ist, heißt dein Handy wie der Köder. Danach wird der echte Name zurückgesetzt, auch nach Absturz oder Neustart.",
                        rename,
                    ) {
                        rename = it
                        Prefs.setRenameForTrap(ctx, it)
                        if (trap.running) TrapManager.restartIfEnabled(ctx)
                    }
                    OutlinedButton(
                        enabled = trap.rfcommActive,
                        onClick = {
                            discoverable.launch(
                                Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                                    .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300),
                            )
                        },
                    ) { Text("5 Minuten sichtbar machen") }
                    Text(
                        "Der Classic-Köder ist nur für Geräte erreichbar, die dein Handy finden. Sichtbarkeit lockt " +
                            "Scanner in der Nähe an (z. B. in Zug oder Café).",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        item { SectionTitle("Treffer") }
        if (hits.isEmpty()) {
            item { Text("Noch niemand in die Falle getappt.", style = MaterialTheme.typography.bodyMedium) }
        }
        items(hits, key = { "${it.time}-${it.address}-${it.kind}" }) { e ->
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("${if (e.suspicious) "🚨" else "ℹ️"} ${e.name.ifBlank { e.address }}", fontWeight = FontWeight.SemiBold)
                    Text("${e.kind.label} · ${fmt(e.time)}", style = MaterialTheme.typography.labelSmall)
                    if (e.note.isNotBlank()) Text(e.note, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Text(
                "Grenzen: Angreifer nutzen oft wechselnde Zufallsadressen, eine Adresse identifiziert also nicht " +
                    "zuverlässig eine Person. Die Falle sammelt Hinweise, sie wehrt nichts aktiv ab.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}
