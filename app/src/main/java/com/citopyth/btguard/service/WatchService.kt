package com.citopyth.btguard.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.citopyth.btguard.bt.Bt
import com.citopyth.btguard.bt.bluetoothDevice
import com.citopyth.btguard.core.EventKind
import com.citopyth.btguard.data.DeviceStore
import com.citopyth.btguard.data.Prefs
import com.citopyth.btguard.guard.Alarm
import com.citopyth.btguard.guard.Guard
import com.citopyth.btguard.trap.TrapManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps the watcher alive: receives the broadcasts
 * that only reach running apps (bonding, pairing requests, Bluetooth on/off),
 * hosts the trap and keeps a heartbeat for the watchdog.
 *
 * Connections themselves (ACL) are also caught by the manifest receiver, so
 * they are logged even if this service was killed.
 */
class WatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var receiverRegistered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val pending = goAsync()
            scope.launch {
                try {
                    handle(intent)
                } catch (e: Exception) {
                    Log.w(TAG, "event failed", e)
                } finally {
                    pending.finish()
                }
            }
        }
    }

    private fun handle(intent: Intent) {
        when (intent.action) {
            BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                val device = intent.bluetoothDevice() ?: return
                Guard.onBondStateChanged(
                    this, device,
                    intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR),
                    intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.ERROR),
                )
            }
            BluetoothDevice.ACTION_PAIRING_REQUEST -> {
                val device = intent.bluetoothDevice() ?: return
                Guard.onPairingRequest(this, device, intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, -1))
            }
            BluetoothAdapter.ACTION_STATE_CHANGED -> when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_ON -> {
                    Guard.checkBonds(this)
                    if (Prefs.trapEnabled(this)) TrapManager.restartIfEnabled(this) else TrapManager.restoreName(this)
                }
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    DeviceStore.markAllDisconnected(this)
                }
            }
        }
        updateNotification()
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        DeviceStore.init(this)
        if (!goForeground()) {
            stopSelf()
            return
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_PAIRING_REQUEST)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        // System broadcasts still arrive with NOT_EXPORTED; other apps can't inject fakes.
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true

        scope.launch {
            Guard.importBondedOnce(this@WatchService)
            Guard.checkBonds(this@WatchService)
            Bt.queryConnected(this@WatchService) { connected -> DeviceStore.markConnected(this@WatchService, connected) }
        }
        scope.launch { TrapManager.state.collectLatest { updateNotification() } }
        Watchdog.schedule(this)
        Alarm.clearWatchStopped(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!running) return START_NOT_STICKY
        Prefs.setHeartbeat(this, System.currentTimeMillis())
        val wantTrap = Prefs.trapEnabled(this)
        scope.launch {
            if (wantTrap) TrapManager.start(this@WatchService) else TrapManager.stop(this@WatchService)
            if (!Prefs.watchEnabled(this@WatchService) && !wantTrap) stopSelf()
        }
        return START_STICKY
    }

    private fun goForeground(): Boolean {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        return try {
            ServiceCompat.startForeground(this, Alarm.WATCH_NOTIFICATION_ID, Alarm.watchNotification(this, statusText()), type)
            true
        } catch (e: Exception) {
            // Android 14+: the connectedDevice type needs a granted Bluetooth permission.
            Log.w(TAG, "startForeground refused", e)
            running = false
            false
        }
    }

    private fun updateNotification() {
        if (!running) return
        Prefs.setHeartbeat(this, System.currentTimeMillis())
        runCatching {
            ServiceCompat.startForeground(
                this, Alarm.WATCH_NOTIFICATION_ID, Alarm.watchNotification(this, statusText()),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0,
            )
        }
    }

    private fun statusText(): String {
        val trap = TrapManager.state.value
        val connected = DeviceStore.state.value.devices.values.count { it.connected }
        return buildString {
            append(if (Bt.isEnabled(this@WatchService)) "Bluetooth an" else "Bluetooth aus")
            append(" · $connected verbunden")
            if (trap.running) append(" · 🪤 Falle scharf (${trap.hitsThisRun} Treffer)")
        }
    }

    override fun onDestroy() {
        running = false
        if (receiverRegistered) runCatching { unregisterReceiver(receiver) }
        TrapManager.stop(this)
        scope.cancel()
        if (Prefs.watchEnabled(this) || Prefs.trapEnabled(this)) {
            DeviceStore.logEvent(this, "", "Wächter", EventKind.WATCH, "Wächter wurde beendet")
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "BtGuardWatch"

        @Volatile var running = false
            private set

        /** Starts the service if the watcher or the trap is switched on. Returns false if Android refused. */
        fun startIfEnabled(ctx: Context): Boolean {
            if (!Prefs.watchEnabled(ctx) && !Prefs.trapEnabled(ctx)) return true
            // Android 14+ refuses a connectedDevice service without a Bluetooth permission, and a
            // service started via startForegroundService() that never reaches startForeground()
            // crashes the whole app. So don't even try without the permission.
            if (!Bt.canConnect(ctx)) return false
            return try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, WatchService::class.java))
                true
            } catch (e: Exception) {
                // ForegroundServiceStartNotAllowedException (Android 12+) when started from the background.
                Log.w(TAG, "start refused", e)
                false
            }
        }

        /** Re-evaluates the switches: starts, reconfigures or stops the service. */
        fun refresh(ctx: Context) {
            if (Prefs.watchEnabled(ctx) || Prefs.trapEnabled(ctx)) {
                startIfEnabled(ctx)
            } else if (running) {
                ctx.stopService(Intent(ctx, WatchService::class.java))
            }
        }
    }
}

/**
 * Every ~15 minutes: if the watcher should run but doesn't, restart it. Android
 * only allows that from the background when battery optimisation is off for
 * the app; otherwise the user gets a "tap to restart" notification.
 */
object Watchdog {
    private const val INTERVAL_MS = AlarmManager.INTERVAL_FIFTEEN_MINUTES

    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        am.setInexactRepeating(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + INTERVAL_MS,
            INTERVAL_MS,
            pending(ctx),
        )
    }

    fun cancel(ctx: Context) {
        ctx.getSystemService(AlarmManager::class.java)?.cancel(pending(ctx))
    }

    private fun pending(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, 0, Intent(ctx, WatchdogReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun check(ctx: Context) {
        val wanted = Prefs.watchEnabled(ctx) || Prefs.trapEnabled(ctx)
        if (!wanted) {
            cancel(ctx)
            return
        }
        if (WatchService.running) return
        if (!WatchService.startIfEnabled(ctx)) Alarm.watchStopped(ctx)
    }
}
