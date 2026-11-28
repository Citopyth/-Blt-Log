package com.citopyth.btguard.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.citopyth.btguard.bt.Bt
import com.citopyth.btguard.data.DeviceStore
import com.citopyth.btguard.data.Prefs
import com.citopyth.btguard.guard.Guard
import com.citopyth.btguard.service.WatchService
import com.citopyth.btguard.trap.TrapManager
import kotlin.concurrent.thread

enum class Tab(val icon: String, val label: String) {
    STATUS("🛡️", "Schutz"),
    DEVICES("📱", "Geräte"),
    TRAP("🪤", "Falle"),
    RADAR("📡", "Radar"),
    LOG("📜", "Log"),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Tapjacking guard: ignore touches while another app's overlay covers us.
        window.decorView.filterTouchesWhenObscured = true
        DeviceStore.init(this)
        setContent { GuardTheme { App() } }
    }

    override fun onResume() {
        super.onResume()
        // Starting a foreground service is always allowed from the visible app:
        // revives a watcher that Android killed in the background.
        WatchService.startIfEnabled(this)
        // A bait name left over (e.g. Bluetooth was off at boot) is restored as soon as possible.
        if (!Prefs.trapEnabled(this)) thread { TrapManager.restoreName(this) }
    }
}

@Composable
private fun App() {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var refresh by rememberSaveable { mutableIntStateOf(0) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh++
        thread { Guard.importBondedOnce(ctx); Guard.checkBonds(ctx) }
        WatchService.refresh(ctx)
    }
    LaunchedEffect(Unit) {
        val missing = Bt.missingPermissions(ctx)
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
        else thread { Guard.importBondedOnce(ctx) }
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEachIndexed { index, t ->
                    NavigationBarItem(
                        selected = tab == index,
                        onClick = { tab = index },
                        icon = { Text(t.icon) },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (Tab.entries[tab]) {
                Tab.STATUS -> StatusScreen(refreshKey = refresh, onRequestPermissions = {
                    permissionLauncher.launch(Bt.runtimePermissions())
                })
                Tab.DEVICES -> DevicesScreen()
                Tab.TRAP -> TrapScreen()
                Tab.RADAR -> RadarScreen()
                Tab.LOG -> LogScreen()
            }
        }
    }
}
