package com.citopyth.btguard.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.citopyth.btguard.bt.Bt
import com.citopyth.btguard.data.DeviceStore
import com.citopyth.btguard.data.Prefs
import com.citopyth.btguard.guard.Alarm
import com.citopyth.btguard.guard.Defense
import com.citopyth.btguard.service.WatchService
import com.citopyth.btguard.trap.TrapManager

@Composable
fun StatusScreen(refreshKey: Int, onRequestPermissions: () -> Unit) {
    val ctx = LocalContext.current
    val store by DeviceStore.state.collectAsStateWithLifecycle()
    val trap by TrapManager.state.collectAsStateWithLifecycle()
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumes++ }
    var watch by remember { mutableStateOf(Prefs.watchEnabled(ctx)) }
    var siren by remember { mutableStateOf(Prefs.sirenEnabled(ctx)) }
    var tick by remember { mutableIntStateOf(0) }

    val checks = remember(store, trap, refreshKey, resumes, watch, tick) { Defense.run(ctx, store) }
    val problems = checks.count { !it.ok }
    val connected = store.devices.values.filter { it.connected }
    val suspicious24h = store.events.count { it.suspicious && System.currentTimeMillis() - it.time < 86_400_000 }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Spacer(Modifier.height(12.dp))
            val (headline, color) = when {
                suspicious24h > 0 -> "⚠️ $suspicious24h verdächtige Ereignisse in 24 h" to Red
                problems > 0 -> "🛡️ $problems Punkte verbesserungswürdig" to Amber
                else -> "✅ Alles im grünen Bereich" to Green
            }
            Text(headline, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = color)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusPill(if (WatchService.running) "Wächter läuft" else "Wächter aus", if (WatchService.running) Green else Amber)
                StatusPill("${connected.size} verbunden", MaterialTheme.colorScheme.primary)
                if (trap.running) StatusPill("🪤 Falle scharf", Red)
            }
        }
        item {
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    SwitchRow(
                        "Wächter dauerhaft aktiv",
                        "Überwacht Kopplungen und Verbindungen im Hintergrund, auch nach Neustart",
                        watch,
                    ) {
                        watch = it
                        Prefs.setWatchEnabled(ctx, it)
                        WatchService.refresh(ctx)
                        if (it && !Bt.canConnect(ctx)) onRequestPermissions()
                    }
                    SwitchRow("Sirene", "Lauter Alarm bei blockierten Geräten, fremden Tastaturen und Fallen-Treffern", siren) {
                        siren = it
                        Prefs.setSirenEnabled(ctx, it)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { Alarm.test(ctx) }) { Text("Testalarm") }
                        if (Bt.missingPermissions(ctx).isNotEmpty()) {
                            Button(onClick = onRequestPermissions) { Text("Berechtigungen erteilen") }
                        }
                    }
                }
            }
        }
        if (connected.isNotEmpty()) {
            item { SectionTitle("Gerade verbunden") }
            items(connected, key = { "c" + it.address }) { d ->
                Text("${trustIcon(d.trust)} ${d.label} · ${d.kind.ifBlank { d.address }}", style = MaterialTheme.typography.bodyMedium)
            }
        }
        item { SectionTitle("Schutz-Check") }
        items(checks, key = { it.title }) { check ->
            ElevatedCard(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
                    Text(if (check.ok) "✅" else "⚠️")
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(check.title, fontWeight = FontWeight.SemiBold)
                        Text(check.detail, style = MaterialTheme.typography.bodySmall)
                        val fix = check.fix
                        if (check.fixLabel != null && fix != null) {
                            TextButton(onClick = { fix(ctx); tick++ }) { Text(check.fixLabel) }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}
