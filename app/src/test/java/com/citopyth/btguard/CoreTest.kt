package com.citopyth.btguard

import com.citopyth.btguard.core.AlertLevel
import com.citopyth.btguard.core.ConnectionFacts
import com.citopyth.btguard.core.DeviceRecord
import com.citopyth.btguard.core.EventKind
import com.citopyth.btguard.core.GuardRules
import com.citopyth.btguard.core.LogEvent
import com.citopyth.btguard.core.MacUtil
import com.citopyth.btguard.core.OuiTable
import com.citopyth.btguard.core.RssiMath
import com.citopyth.btguard.core.StoreCodec
import com.citopyth.btguard.core.StoreState
import com.citopyth.btguard.core.Trust
import com.citopyth.btguard.trap.preview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GuardRulesTest {
    private fun facts(
        trust: Trust = Trust.UNKNOWN,
        input: Boolean = false,
        bonded: Boolean = false,
        known: Boolean = false,
        recent: Int = 1,
        locked: Boolean = false,
        similar: String? = null,
    ) = ConnectionFacts(trust, input, bonded, known, recent, locked, similar)

    @Test fun trustedIsSilent() = assertEquals(AlertLevel.NONE, GuardRules.assess(facts(Trust.TRUSTED, input = true)).level)

    @Test fun blockedIsSiren() = assertEquals(AlertLevel.SIREN, GuardRules.assess(facts(Trust.BLOCKED, known = true)).level)

    @Test fun unknownInputDeviceIsSiren() = assertEquals(AlertLevel.SIREN, GuardRules.assess(facts(input = true, known = true)).level)

    @Test fun unknownStrangerWarns() {
        val v = GuardRules.assess(facts())
        assertEquals(AlertLevel.WARN, v.level)
        assertTrue(v.suspicious)
    }

    @Test fun knownBondedUntrustedOnlyInfo() = assertEquals(AlertLevel.INFO, GuardRules.assess(facts(known = true, bonded = true)).level)

    @Test fun lockedPhoneRaisesStrangerToSiren() = assertEquals(AlertLevel.SIREN, GuardRules.assess(facts(locked = true)).level)

    @Test fun burstRaisesLevel() {
        assertEquals(AlertLevel.WARN, GuardRules.assess(facts(known = true, recent = 3)).level)
        assertEquals(AlertLevel.SIREN, GuardRules.assess(facts(recent = 3)).level)
    }

    @Test fun secondAddressOfTrustedDeviceIsCalm() =
        assertEquals(AlertLevel.INFO, GuardRules.assess(facts(similar = "Kopfhörer")).level)

    @Test fun shortContact() {
        assertTrue(GuardRules.shortContactNote(1200)!!.startsWith("Kurzkontakt"))
        assertNull(GuardRules.shortContactNote(60_000))
    }
}

class MacUtilTest {
    @Test fun validation() {
        assertTrue(MacUtil.isValid("aa:bb:cc:dd:ee:ff"))
        assertFalse(MacUtil.isValid("AA:BB:CC:DD:EE"))
        assertFalse(MacUtil.isValid("garbage"))
    }

    @Test fun randomBit() {
        assertTrue(MacUtil.isRandom("7A:11:22:33:44:55")) // 0x7A has bit 1 set
        assertFalse(MacUtil.isRandom("F4:F5:D8:00:00:01"))
        assertNull(MacUtil.oui("7A:11:22:33:44:55"))
        assertEquals(0xF4F5D8, MacUtil.oui("f4:f5:d8:00:00:01"))
    }

    @Test fun sameDeviceHeuristic() {
        assertTrue(MacUtil.likelySameDevice("00:1A:7D:DA:71:10", "00:1A:7D:DA:71:11"))
        assertFalse(MacUtil.likelySameDevice("00:1A:7D:DA:71:10", "00:1A:7D:DA:71:10"))
        assertFalse(MacUtil.likelySameDevice("00:1A:7D:DA:71:10", "00:1A:7D:DA:72:10"))
        assertFalse(MacUtil.likelySameDevice("7A:1A:7D:DA:71:10", "7A:1A:7D:DA:71:11"))
    }
}

class RssiTest {
    @Test fun smoothing() {
        assertEquals(-70.0, RssiMath.smooth(null, -70), 0.001)
        assertEquals(-67.0, RssiMath.smooth(-70.0, -60), 0.001)
    }

    @Test fun heatBands() {
        assertEquals(RssiMath.Heat.HOT, RssiMath.heat(-45.0))
        assertEquals(RssiMath.Heat.WARM, RssiMath.heat(-60.0))
        assertEquals(RssiMath.Heat.LUKEWARM, RssiMath.heat(-75.0))
        assertEquals(RssiMath.Heat.COLD, RssiMath.heat(-95.0))
        assertEquals(0f, RssiMath.strength(-120.0))
        assertEquals(1f, RssiMath.strength(-30.0))
    }
}

class OuiTableTest {
    @Test fun parseAndLookup() {
        val table = OuiTable.parse("F4F5D8\tGoogle, Inc.\nbroken line\n001A7D\tcyber-blue(HK)Ltd\n".reader().buffered())
        assertEquals(2, table.size)
        assertEquals("Google, Inc.", table.lookup("F4:F5:D8:12:34:56"))
        assertNull(table.lookup("7A:11:22:33:44:55"))
        assertNull(table.lookup("00:00:01:00:00:00"))
    }

    @Test fun bundledAssetLoads() {
        val table = File("src/main/assets/oui.tsv").bufferedReader().use(OuiTable::parse)
        assertTrue("table too small: ${table.size}", table.size > 30_000)
        assertEquals("Google, Inc.", table.lookup("3C:5A:B4:00:00:00"))
    }
}

class StoreCodecTest {
    @Test fun roundTrip() {
        val device = DeviceRecord(
            address = "00:1A:7D:DA:71:10", name = "Tastatur", kind = "Tastatur", input = true,
            firstSeen = 1, lastSeen = 2, connectCount = 3, connected = true, connectedSince = 2,
            trust = Trust.BLOCKED, vendor = "cyber-blue", trapHits = 4,
        )
        val event = LogEvent(5, device.address, "Tastatur", EventKind.TRAP_RFCOMM, "„AT\"", true, 4000)
        val state = StoreState(mapOf(device.address to device), listOf(event), setOf(device.address))
        assertEquals(state, StoreCodec.decode(StoreCodec.encode(state)))
    }

    @Test fun garbageIsEmptyNotFatal() {
        assertEquals(StoreState(), StoreCodec.decode("{not json"))
        val partial = StoreCodec.decode("""{"devices":[{"address":"bad"},{"address":"00:1A:7D:DA:71:10","trust":"???"}],"events":[{"kind":"NOPE"}]}""")
        assertEquals(1, partial.devices.size)
        assertEquals(Trust.UNKNOWN, partial.devices.values.first().trust)
        assertTrue(partial.events.isEmpty())
        assertNull(partial.bonds)
    }
}

class PreviewTest {
    @Test fun textAndHex() {
        assertEquals("„AT+GMR⏎\"", preview("AT+GMR\r\n".toByteArray()))
        assertEquals("01 FF", preview(byteArrayOf(1, -1)))
        assertEquals("(keine Daten)", preview(ByteArray(0)))
        assertTrue(preview(ByteArray(100) { 0x41 }, max = 10).endsWith("(100 Bytes)"))
    }
}
