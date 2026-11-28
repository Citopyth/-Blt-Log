package com.citopyth.btguard.service

import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.citopyth.btguard.bt.bluetoothDevice
import com.citopyth.btguard.core.MacUtil
import com.citopyth.btguard.core.Trust
import com.citopyth.btguard.data.DeviceStore
import com.citopyth.btguard.guard.Alarm
import com.citopyth.btguard.guard.Guard
import com.citopyth.btguard.trap.TrapManager
import java.util.concurrent.Executors

/** Shared single thread: keeps event order and never blocks the main thread. */
private val worker = Executors.newSingleThreadExecutor { Thread(it, "btguard-events").apply { isDaemon = true } }

private fun BroadcastReceiver.async(tag: String, block: () -> Unit) {
    val pending = goAsync()
    worker.execute {
        try {
            block()
        } catch (e: Exception) {
            Log.w(tag, "receiver failed", e)
        } finally {
            pending.finish()
        }
    }
}

/**
 * ACL connect/disconnect. Declared in the manifest (these broadcasts are
 * exempt from Android's implicit-broadcast limits), so connections are
 * recorded even when the watcher service is not running.
 */
class AclReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != BluetoothDevice.ACTION_ACL_CONNECTED && action != BluetoothDevice.ACTION_ACL_DISCONNECTED) return
        val device = intent.bluetoothDevice() ?: return
        async("AclReceiver") {
            DeviceStore.init(ctx)
            if (action == BluetoothDevice.ACTION_ACL_CONNECTED) Guard.onAclConnected(ctx, device)
            else Guard.onAclDisconnected(ctx, device)
        }
    }
}

/** Boot and app update: restore a leftover bait name, restart the watcher. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        async("BootReceiver") {
            DeviceStore.init(ctx)
            DeviceStore.markAllDisconnected(ctx)
            TrapManager.restoreName(ctx)
            WatchService.startIfEnabled(ctx)
        }
    }
}

class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        async("WatchdogReceiver") { Watchdog.check(ctx) }
    }
}

/** "Vertrauen" / "Blockieren" buttons in alerts. Not exported: only our own PendingIntents reach it. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val address = intent.getStringExtra(EXTRA_ADDRESS)?.takeIf(MacUtil::isValid) ?: return
        val trust = when (intent.action) {
            ACTION_TRUST -> Trust.TRUSTED
            ACTION_BLOCK -> Trust.BLOCKED
            else -> return
        }
        async("ActionReceiver") {
            DeviceStore.setTrust(ctx, address, trust)
            listOf("conn", "bond", "trap").forEach { Alarm.cancel(ctx, address, it) }
        }
    }

    companion object {
        const val ACTION_TRUST = "com.citopyth.btguard.TRUST"
        const val ACTION_BLOCK = "com.citopyth.btguard.BLOCK"
        private const val EXTRA_ADDRESS = "address"

        fun pending(ctx: Context, action: String, address: String): PendingIntent = PendingIntent.getBroadcast(
            ctx,
            (action + address).hashCode(),
            Intent(ctx, ActionReceiver::class.java).setAction(action).putExtra(EXTRA_ADDRESS, address),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
