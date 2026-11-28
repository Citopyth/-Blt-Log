package com.citopyth.btguard.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.citopyth.btguard.bt.Radar
import com.citopyth.btguard.core.RssiMath
import com.citopyth.btguard.data.DeviceStore

@Composable
fun RadarScreen() {
    val ctx = LocalContext.current
    val radar = remember { Radar(ctx.applicationContext) }
    DisposableEffect(radar) {
        radar.start()
        onDispose { radar.stop() }
    }
    val list by radar.list.collectAsStateWithLifecycle()
    val error by radar.error.collectAsStateWithLifecycle()
    val store by DeviceStore.state.collectAsStateWithLifecycle()
    var target by rememberSaveable { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        Text("📡 Radar", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            "Geräte in der Nähe, stärkstes Signal zuerst. Tippe auf ein Gerät und laufe herum: heiß = nah.",
            style = MaterialTheme.typography.bodySmall,
        )
        error?.let { Text("⚠️ $it", color = Red) }

        val t = list.firstOrNull { it.address == target }
        if (target != null) {
            ElevatedCard(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Column(Modifier.padding(16.dp)) {
                    if (t == null) {
                        Text("Ziel gerade nicht in Reichweite …")
                    } else {
                        val heat = RssiMath.heat(t.smoothed)
                        Text(heat.icon, fontSize = 48.sp)
                        Text(heat.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("${t.name.ifBlank { t.address }} · ${t.smoothed.toInt()} dBm")
                        LinearProgressIndicator(progress = { RssiMath.strength(t.smoothed) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    }
                    TextButton(onClick = { target = null }) { Text("Suche beenden") }
                }
            }
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
            items(list, key = { it.address }) { s ->
                val known = store.devices[s.address]
                ElevatedCard(Modifier.fillMaxWidth().clickable { target = s.address }) {
                    Row(Modifier.padding(10.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                (known?.let { trustIcon(it.trust) + " " } ?: "") + s.name.ifBlank { known?.label ?: s.address },
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text("${s.address} · ${if (s.viaLe) "BLE" else "Classic"}", style = MaterialTheme.typography.labelSmall)
                        }
                        Text("${RssiMath.heat(s.smoothed).icon} ${s.smoothed.toInt()} dBm")
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}
