package com.meridian11.books.bentobar.items

import com.meridian11.books.bentobar.items.DeviceLinkRules.RemoteRow
import com.meridian11.books.bentobar.items.DeviceLinkRules.State
import com.meridian11.books.bentobar.items.DevicesRules.Device
import com.meridian11.books.bentobar.items.DevicesRules.Ears
import com.meridian11.books.bentobar.items.DevicesRules.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceLinkRulesTest {

    @Test
    fun resolveStateCoversAllBesLifecycleStates() {
        assertEquals(State.OFF, DeviceLinkRules.resolveState(enabled = false, besInstalled = true, pluginInstalled = true, paired = true, paused = false, hasRemoteDevices = true))
        assertEquals(State.BES_MISSING, DeviceLinkRules.resolveState(enabled = true, besInstalled = false, pluginInstalled = false, paired = false, paused = false, hasRemoteDevices = false))
        assertEquals(State.PLUGIN_MISSING, DeviceLinkRules.resolveState(enabled = true, besInstalled = true, pluginInstalled = false, paired = true, paused = false, hasRemoteDevices = false))
        assertEquals(State.NOT_PAIRED, DeviceLinkRules.resolveState(enabled = true, besInstalled = true, pluginInstalled = true, paired = false, paused = false, hasRemoteDevices = false))
        assertEquals(State.PAUSED, DeviceLinkRules.resolveState(enabled = true, besInstalled = true, pluginInstalled = true, paired = true, paused = true, hasRemoteDevices = false))
        assertEquals(State.WAITING, DeviceLinkRules.resolveState(enabled = true, besInstalled = true, pluginInstalled = true, paired = true, paused = false, hasRemoteDevices = false))
        assertEquals(State.CONNECTED, DeviceLinkRules.resolveState(enabled = true, besInstalled = true, pluginInstalled = true, paired = true, paused = false, hasRemoteDevices = true))
    }

    @Test
    fun besPageDeepLinksMatchSetupState() {
        assertEquals(DeviceLinkRules.BES_PAGE_HOME, DeviceLinkRules.besPageFor(State.PLUGIN_MISSING))
        assertEquals(DeviceLinkRules.BES_PAGE_PAIRING, DeviceLinkRules.besPageFor(State.NOT_PAIRED))
        assertEquals(DeviceLinkRules.BES_PAGE_CONNECTED_DEVICES, DeviceLinkRules.besPageFor(State.CONNECTED))
        assertEquals(DeviceLinkRules.BES_PAGE_CONNECTED_DEVICES, DeviceLinkRules.besPageFor(State.WAITING))
    }

    @Test
    fun encodePushPayloadExcludesRemoteDevicesAndIncludesLocalCasesAndSpeed() {
        val self = Device("self", "Galaxy S25 Ultra", Kind.PHONE, 64, charging = true, speed = ChargeSpeed.SUPER)
        val buds = Device("bt:buds", "Francesco's Buds4 Pro", Kind.HEADPHONES, 72, charging = false, ears = Ears.BOTH)
        val watch = Device("bt:watch", "Galaxy Watch7", Kind.WATCH, 89, charging = false)
        val remote = Device("${DeviceLinkRules.PREFIX}peer1:0", "Tab S11", Kind.TABLET, 51, charging = false)

        val json = DeviceLinkRules.encodePushPayload(
            self = self,
            own = listOf(buds, watch, remote),
            cases = mapOf("Francesco's Buds4 Pro" to (84 to true)),
        )

        assertTrue(json.contains("\"kind\":\"phone\""))
        assertTrue(json.contains("\"spd\":2"))
        assertTrue(json.contains("\"kind\":\"earbuds\""))
        assertTrue(json.contains("\"casePct\":84"))
        assertTrue(json.contains("\"caseChg\":true"))
        assertTrue(json.contains("\"kind\":\"watch\""))
        assertFalse("remote link: device must never be echoed back to BES", json.contains("Tab S11"))
    }

    @Test
    fun incomingConvertsMultiPeerRowsAndDeduplicatesSharedPeripherals() {
        val own = listOf(
            Device("bt:buds", "Francesco's Buds4 Pro", Kind.HEADPHONES, 72, charging = false, ears = Ears.BOTH),
        )
        val rows = listOf(
            RemoteRow("p1", "Galaxy S25 Ultra", "lan", isSelf = true, kind = "phone", name = "Galaxy S25 Ultra", percent = 81, charging = true, speed = 2),
            RemoteRow("p1", "Galaxy S25 Ultra", "lan", isSelf = false, kind = "earbuds", name = "Francesco's Buds4 Pro", percent = 70, charging = false, speed = 0, earLeft = 70, earRight = 72, casePercent = 84, caseCharging = false),
            RemoteRow("p1", "Galaxy S25 Ultra", "lan", isSelf = false, kind = "watch", name = "Galaxy Watch7", percent = 92, charging = false, speed = 0),
            RemoteRow("p2", "Tab S11", "internet", isSelf = true, kind = "tablet", name = "Tab S11", percent = 54, charging = false, speed = 0),
            RemoteRow("p2", "Tab S11", "internet", isSelf = false, kind = "watch", name = "Galaxy Watch7", percent = 90, charging = false, speed = 0),
        )

        val out = DeviceLinkRules.incoming(rows, own)
        assertEquals(3, out.size)
        assertEquals("Galaxy S25 Ultra", out[0].name)
        assertEquals(Kind.PHONE, out[0].kind)
        assertEquals(ChargeSpeed.SUPER, out[0].speed)
        assertTrue(out[0].descriptor.startsWith(DeviceLinkRules.PREFIX))

        assertEquals("Galaxy Watch7", out[1].name)
        assertEquals(Kind.WATCH, out[1].kind)
        assertEquals(92, out[1].percent)

        assertEquals("Tab S11", out[2].name)
        assertEquals(Kind.TABLET, out[2].kind)
        assertNull(out[2].speed)

        val cases = DeviceLinkRules.incomingCases(rows)
        assertEquals(listOf(Triple("Francesco's Buds4 Pro", 84, false)), cases)
    }

    @Test
    fun encodePushPayloadHandlesTrailingSpacesAndStandaloneCasesWhenEarbudsAreDisconnected() {
        val self = Device("self", "Galaxy S25 Ultra", Kind.PHONE, 90, charging = false)
        val buds = Device("bt:buds", "Francesco's Buds4 Pro", Kind.HEADPHONES, 56, charging = false, ears = Ears.BOTH)

        // Trailing space in saved case key still attaches to Buds4 Pro, while disconnected Other Buds emits kind="case".
        val json = DeviceLinkRules.encodePushPayload(
            self = self,
            own = listOf(buds),
            cases = mapOf(
                "Francesco's Buds4 Pro " to (84 to false),
                "Other Buds " to (72 to true),
            ),
        )
        assertTrue(json.contains("\"casePct\":84"))
        assertTrue(json.contains("\"kind\":\"case\""))
        assertTrue(json.contains("\"name\":\"Other Buds\""))
        assertTrue(json.contains("\"casePct\":72"))
        assertTrue(json.contains("\"caseChg\":true"))

        // Standalone remote case row is excluded from incoming() devices and extracted by incomingCases().
        val caseRow = RemoteRow("p1", "Phone", "lan", isSelf = false, kind = "case", name = "Other Buds", percent = 72, charging = true, speed = 0, casePercent = 72, caseCharging = true)
        assertTrue(DeviceLinkRules.incoming(listOf(caseRow), emptyList()).isEmpty())
        assertEquals(listOf(Triple("Other Buds", 72, true)), DeviceLinkRules.incomingCases(listOf(caseRow)))
    }

    @Test
    fun peerLabelFormatsSingleAndMultiplePeersCleanly() {
        assertNull(DeviceLinkRules.peerLabel(emptyList()))
        assertEquals("Galaxy S25 Ultra", DeviceLinkRules.peerLabel(listOf("Galaxy S25 Ultra")))
        assertEquals("Galaxy S25 Ultra, Tab S11", DeviceLinkRules.peerLabel(listOf("Galaxy S25 Ultra", "Tab S11", "Galaxy S25 Ultra")))
    }

    @Test
    fun earsAndChargingEarsDecodeFromWirePairs() {
        assertEquals(Ears.BOTH, DeviceLinkRules.earsFromPair(70, 75))
        assertEquals(Ears.LEFT, DeviceLinkRules.earsFromPair(70, -1))
        assertEquals(Ears.RIGHT, DeviceLinkRules.earsFromPair(-1, 75))
        assertNull(DeviceLinkRules.earsFromPair(-1, -1))

        assertEquals(Ears.LEFT, DeviceLinkRules.chargingEarsFromPair(true, false))
        assertEquals(Ears.RIGHT, DeviceLinkRules.chargingEarsFromPair(false, true))
        assertEquals(Ears.BOTH, DeviceLinkRules.chargingEarsFromPair(true, true))
        assertNull(DeviceLinkRules.chargingEarsFromPair(false, false))
    }
}
