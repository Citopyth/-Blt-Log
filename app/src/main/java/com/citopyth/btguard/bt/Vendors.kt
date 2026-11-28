package com.citopyth.btguard.bt

import android.content.Context
import com.citopyth.btguard.core.MacUtil
import com.citopyth.btguard.core.OuiTable

/** Offline manufacturer lookup from the bundled IEEE registry (assets/oui.tsv). */
object Vendors {
    @Volatile private var table: OuiTable? = null

    private fun table(ctx: Context): OuiTable? {
        table?.let { return it }
        return synchronized(this) {
            table ?: runCatching {
                ctx.applicationContext.assets.open("oui.tsv").bufferedReader().use(OuiTable::parse)
            }.getOrNull()?.also { table = it }
        }
    }

    /** Human-readable manufacturer or a short explanation why there is none. */
    fun describe(ctx: Context, address: String): String = when {
        !MacUtil.isValid(address) -> "Ungültige Adresse"
        MacUtil.isRandom(address) -> "Zufallsadresse – kein Hersteller ablesbar"
        else -> table(ctx)?.lookup(address) ?: "Hersteller nicht registriert"
    }
}
