package com.citopyth.btguard.data

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private const val FILE = "btguard_prefs"
    const val DEFAULT_BAIT_NAME = "SmartLock S2"

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun watchEnabled(ctx: Context) = prefs(ctx).getBoolean("watch", false)
    fun setWatchEnabled(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("watch", on).apply()

    fun sirenEnabled(ctx: Context) = prefs(ctx).getBoolean("siren", true)
    fun setSirenEnabled(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("siren", on).apply()

    fun trapEnabled(ctx: Context) = prefs(ctx).getBoolean("trap", false)
    fun setTrapEnabled(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("trap", on).apply()

    fun baitName(ctx: Context): String = prefs(ctx).getString("bait_name", null) ?: DEFAULT_BAIT_NAME
    fun setBaitName(ctx: Context, name: String) = prefs(ctx).edit().putString("bait_name", name).apply()

    /** Rename the phone's Bluetooth name to the bait name while the trap runs. */
    fun renameForTrap(ctx: Context) = prefs(ctx).getBoolean("rename_for_trap", true)
    fun setRenameForTrap(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("rename_for_trap", on).apply()

    /** The phone's real Bluetooth name while a bait name is applied; null otherwise. */
    fun originalName(ctx: Context): String? = prefs(ctx).getString("original_name", null)
    fun setOriginalName(ctx: Context, name: String?) =
        prefs(ctx).edit().apply { if (name == null) remove("original_name") else putString("original_name", name) }.commit()

    fun bondedImported(ctx: Context) = prefs(ctx).getBoolean("bonded_imported", false)
    fun setBondedImported(ctx: Context) = prefs(ctx).edit().putBoolean("bonded_imported", true).apply()

    /** Last time the service proved it was alive; the watchdog uses it. */
    fun heartbeat(ctx: Context) = prefs(ctx).getLong("heartbeat", 0)
    fun setHeartbeat(ctx: Context, time: Long) = prefs(ctx).edit().putLong("heartbeat", time).apply()
}
