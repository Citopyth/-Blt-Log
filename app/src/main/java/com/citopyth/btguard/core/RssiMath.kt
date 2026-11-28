package com.citopyth.btguard.core

/** Signal-strength helpers for the radar ("hot/cold" search). */
object RssiMath {
    /** Exponential smoothing; RSSI jumps by ±10 dB between single readings. */
    fun smooth(previous: Double?, rssi: Int, alpha: Double = 0.3): Double =
        if (previous == null) rssi.toDouble() else previous + alpha * (rssi - previous)

    enum class Heat(val icon: String, val label: String) {
        HOT("🔥", "Heiß! Direkt neben dir"),
        WARM("♨️", "Warm, ganz in der Nähe"),
        LUKEWARM("🌤️", "Lauwarm, im selben Raum oder nebenan"),
        COLD("❄️", "Kalt, weiter weg"),
    }

    fun heat(smoothedRssi: Double): Heat = when {
        smoothedRssi >= -50 -> Heat.HOT
        smoothedRssi >= -65 -> Heat.WARM
        smoothedRssi >= -80 -> Heat.LUKEWARM
        else -> Heat.COLD
    }

    /** 0..1 for progress bars: -100 dBm → 0, -40 dBm → 1. */
    fun strength(smoothedRssi: Double): Float = ((smoothedRssi + 100) / 60).coerceIn(0.0, 1.0).toFloat()
}
