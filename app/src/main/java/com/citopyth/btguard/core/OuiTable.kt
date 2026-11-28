package com.citopyth.btguard.core

import java.io.BufferedReader

/**
 * Offline manufacturer lookup (IEEE MA-L registry). Stored as sorted parallel
 * arrays and searched binarily: ~55k entries without a HashMap's overhead.
 * Replaces the online lookup of the old version, which sent every address
 * to a third-party server.
 */
class OuiTable private constructor(private val keys: IntArray, private val names: Array<String>) {

    val size: Int get() = keys.size

    fun lookup(address: String): String? {
        val oui = MacUtil.oui(address) ?: return null
        val index = keys.binarySearch(oui)
        return if (index >= 0) names[index] else null
    }

    companion object {
        /** Parses lines of "AABBCC<TAB>Name"; malformed lines are skipped. */
        fun parse(reader: BufferedReader): OuiTable {
            val pairs = ArrayList<Pair<Int, String>>(60_000)
            reader.forEachLine { line ->
                val tab = line.indexOf('\t')
                if (tab != 6) return@forEachLine
                val key = line.substring(0, 6).toIntOrNull(16) ?: return@forEachLine
                val name = line.substring(7).trim()
                if (name.isNotEmpty()) pairs += key to name
            }
            pairs.sortBy { it.first }
            val keys = IntArray(pairs.size) { pairs[it].first }
            val names = Array(pairs.size) { pairs[it].second }
            return OuiTable(keys, names)
        }
    }
}
