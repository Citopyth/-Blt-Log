package com.citopyth.btguard.core

import java.util.Locale

/** Helpers for Bluetooth device addresses ("AA:BB:CC:DD:EE:FF"). */
object MacUtil {
    private val pattern = Regex("^[0-9A-F]{2}(:[0-9A-F]{2}){5}$")

    fun normalize(address: String): String = address.trim().uppercase(Locale.ROOT)

    fun isValid(address: String): Boolean = pattern.matches(normalize(address))

    /**
     * Locally administered address (bit 1 of the first octet): random or
     * private BLE addresses. Those carry no manufacturer and change over time.
     */
    fun isRandom(address: String): Boolean {
        if (!isValid(address)) return false
        val first = normalize(address).substring(0, 2).toInt(16)
        return (first and 0x02) != 0
    }

    fun kindLabel(address: String): String = if (isRandom(address)) "Zufallsadresse" else "Herstelleradresse"

    /** First three octets as a 24-bit number, or null for random/invalid addresses. */
    fun oui(address: String): Int? {
        if (!isValid(address) || isRandom(address)) return null
        return normalize(address).replace(":", "").substring(0, 6).toInt(16)
    }

    /**
     * Many devices use consecutive public addresses for Classic and BLE (or
     * per profile): same first five octets, last octet a few apart.
     */
    fun likelySameDevice(a: String, b: String): Boolean {
        if (!isValid(a) || !isValid(b)) return false
        val x = normalize(a)
        val y = normalize(b)
        if (x == y || isRandom(x) || isRandom(y)) return false
        if (x.substring(0, 14) != y.substring(0, 14)) return false
        val dx = x.substring(15).toInt(16)
        val dy = y.substring(15).toInt(16)
        return kotlin.math.abs(dx - dy) <= 2
    }
}
