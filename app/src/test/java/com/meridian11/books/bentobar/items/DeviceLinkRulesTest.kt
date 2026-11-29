package com.meridian11.books.bentobar.items

import com.meridian11.books.bentobar.items.DevicesRules.Device
import com.meridian11.books.bentobar.items.DevicesRules.Ears
import com.meridian11.books.bentobar.items.DevicesRules.Kind
import com.meridian11.books.bentobar.items.DeviceLinkRules.Battery
import com.meridian11.books.bentobar.items.DeviceLinkRules.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceLinkRulesTest {
    private val phone = Status(Battery(Kind.PHONE, "My Phone", 74, charging = true, speed = ChargeSpeed.FAST), listOf(
        Battery(Kind.WATCH, "Watch7", 50, charging = false),
        Battery(Kind.HEADPHONES, "Buds4 Pro", 13, charging = false, ears = Ears.BOTH),
        Battery(Kind.STYLUS, "Pen", null, charging = false),
    ))

    @Test fun aStatusComesBackAsItWasSent() {
        assertEquals(phone, DeviceLinkRules.decode(DeviceLinkRules.encode(phone)))
    }

    @Test fun theChargersSpeedTravelsWithIt() {
        val fast = Status(Battery(Kind.TABLET, "Tab", 50, charging = true, speed = ChargeSpeed.SUPER), emptyList())
        val back = DeviceLinkRules.decode(DeviceLinkRules.encode(fast))!!.self
        assertEquals(ChargeSpeed.SUPER, back.speed)
        assertEquals(ChargeSpeed.SUPER, DeviceLinkRules.incoming(DeviceLinkRules.Status(back, emptyList()), emptyList())[0].speed)
        // From a side that doesn't say the speed: charging, at a speed not known.
        val old = DeviceLinkRules.decode(DeviceLinkRules.HEADER + "\nself\tPHONE\t80\t1\t-\tPhone")!!.self
        assertEquals(true, old.charging)
        assertEquals(ChargeSpeed.NORMAL, old.speed)
        assertEquals("0", DeviceLinkRules.encode(Status(Battery(Kind.PHONE, "P", 5, charging = false, speed = ChargeSpeed.SUPER), emptyList()))
            .lines()[1].split('\t')[3])
    }

    @Test fun aNameCantBreakTheLines() {
        val sent = Status(Battery(Kind.TABLET, "Tab\twith\nbreaks", 5, charging = false), emptyList())
        assertEquals("Tab with breaks", DeviceLinkRules.decode(DeviceLinkRules.encode(sent))!!.self.name)
    }

    @Test fun whatCantBeReadIsLeftOut() {
        assertNull(DeviceLinkRules.decode("hello from a phone"))
        assertNull(DeviceLinkRules.decode(DeviceLinkRules.HEADER + "\ndev\tWATCH\t50\t0\t-\tWatch"))
        val odd = DeviceLinkRules.HEADER + "\nself\tPHONE\t80\t0\t-\tPhone\ndev\tTOASTER\t50\t0\t-\tToaster\ndev\tWATCH\t500\t0\t-\tWatch\ndev\tMOUSE\t9\t0\t-\tMouse"
        assertEquals(listOf("Mouse"), DeviceLinkRules.decode(odd)!!.devices.map { it.name })
    }

    @Test fun theOtherSidesDevicesFollowItsOwnAndOnesSeenHereCountOnce() {
        val here = listOf(Device("bt:1", "Watch7", Kind.WATCH, 49, charging = false))
        val rows = DeviceLinkRules.incoming(phone, here)
        assertEquals(listOf("My Phone", "Buds4 Pro", "Pen"), rows.map { it.name })
        assertEquals(Kind.PHONE, rows[0].kind)
        assertEquals(Ears.BOTH, rows[1].ears)
        assertEquals(null, rows[2].percent)
    }

    @Test fun onlyDevicesFoundHereAreSentOn() {
        val shown = listOf(Device("bt:1", "Mouse", Kind.MOUSE, 40, charging = false),
            Device(DeviceLinkRules.PREFIX + "0", "My Phone", Kind.PHONE, 74, charging = true))
        assertEquals(listOf(Battery(Kind.MOUSE, "Mouse", 40, charging = false)), DeviceLinkRules.outgoing(shown))
    }

    @Test fun awdlIsAppleWifiOnlyNotWifiAwareOrDirect() {
        org.junit.Assert.assertTrue(DeviceLinkRules.awdl(listOf("lo", "wlan0", "awdl0")))
        org.junit.Assert.assertTrue(DeviceLinkRules.awdl(listOf("wlan0", "llw0")))
        // Quick Share between Android devices uses Wi-Fi Aware and Wi-Fi Direct: the link stays for those.
        org.junit.Assert.assertFalse(DeviceLinkRules.awdl(listOf("lo", "wlan0", "wifi-aware0", "aware_data0", "p2p0", "rmnet_data0")))
        org.junit.Assert.assertFalse(DeviceLinkRules.awdl(emptyList()))
    }

    @Test fun quickShareInFrontOrAwdlTakesTheRadio() {
        org.junit.Assert.assertTrue(DeviceLinkRules.givesWay(awdl = false, quickShare = true))
        org.junit.Assert.assertTrue(DeviceLinkRules.givesWay(awdl = true, quickShare = null))
        org.junit.Assert.assertFalse(DeviceLinkRules.givesWay(awdl = false, quickShare = false))
        // Without Usage access only AWDL can tell.
        org.junit.Assert.assertFalse(DeviceLinkRules.givesWay(awdl = false, quickShare = null))
    }

    @Test fun theLinkComesBackAMinuteAfterQuickShare() {
        org.junit.Assert.assertFalse(DeviceLinkRules.relinks(busy = true, sinceBusyMs = 0))
        org.junit.Assert.assertFalse(DeviceLinkRules.relinks(busy = false, sinceBusyMs = 30_000))
        org.junit.Assert.assertTrue(DeviceLinkRules.relinks(busy = false, sinceBusyMs = DeviceLinkRules.LINGER_MS))
    }

    @Test fun aLinkThatHearsNothingIsQuiet() {
        val stale = DeviceLinkRules.STALE_MS
        // Just linked, nothing heard yet: not quiet until a stale time has passed since the link came up.
        org.junit.Assert.assertFalse(DeviceLinkRules.quiet(now = 1_000 + stale, linkedAt = 1_000, heardAt = 0))
        org.junit.Assert.assertTrue(DeviceLinkRules.quiet(now = 1_001 + stale, linkedAt = 1_000, heardAt = 0))
        // Heard lately: not quiet, however old the link.
        org.junit.Assert.assertFalse(DeviceLinkRules.quiet(now = 10 * stale, linkedAt = 0, heardAt = 10 * stale - 30_000))
        // Heard last on an earlier link: counts from the new one.
        org.junit.Assert.assertFalse(DeviceLinkRules.quiet(now = 5 * stale, linkedAt = 5 * stale - 1, heardAt = 0))
    }

    @Test fun relistenBacksOffAndStopsAfterRepeatedCloses() {
        // First close after a quiet stretch relistens immediately.
        assertEquals(0L, DeviceLinkRules.relistenDelayMs(consecutiveCloses = 1, sinceLastMs = DeviceLinkRules.RELISTEN_GAP_MS))
        // Rapid first close waits RELISTEN_WAIT_MS, then doubles on each consecutive close.
        assertEquals(DeviceLinkRules.RELISTEN_WAIT_MS, DeviceLinkRules.relistenDelayMs(consecutiveCloses = 1, sinceLastMs = 1_000))
        assertEquals(DeviceLinkRules.RELISTEN_WAIT_MS * 2, DeviceLinkRules.relistenDelayMs(consecutiveCloses = 2, sinceLastMs = 0))
        assertEquals(DeviceLinkRules.RELISTEN_WAIT_MS * 4, DeviceLinkRules.relistenDelayMs(consecutiveCloses = 3, sinceLastMs = 0))
        assertEquals(DeviceLinkRules.RELISTEN_WAIT_MS * 8, DeviceLinkRules.relistenDelayMs(consecutiveCloses = 4, sinceLastMs = 0))
        // Past the retry cap, gives up until the user or a fresh scan starts again.
        assertNull(DeviceLinkRules.relistenDelayMs(consecutiveCloses = DeviceLinkRules.RELISTEN_MAX_ATTEMPTS + 1, sinceLastMs = 0))
    }

    @Test fun bluetoothAudioThrottlesSendsAndDefersQuietScans() {
        assertEquals(DeviceLinkRules.EVERY_MS, DeviceLinkRules.sendEveryMs(btAudioActive = false))
        assertEquals(DeviceLinkRules.AUDIO_EVERY_MS, DeviceLinkRules.sendEveryMs(btAudioActive = true))
        org.junit.Assert.assertTrue(DeviceLinkRules.canQuietScan(btAudioActive = false))
        org.junit.Assert.assertFalse(DeviceLinkRules.canQuietScan(btAudioActive = true))
        assertEquals(DeviceLinkRules.FOLLOW_MS, DeviceLinkRules.scanBackoffMs(0))
        assertEquals(DeviceLinkRules.FOLLOW_MS * 2, DeviceLinkRules.scanBackoffMs(1))
        assertEquals(DeviceLinkRules.FOLLOW_MS * 4, DeviceLinkRules.scanBackoffMs(2))
        assertEquals(DeviceLinkRules.FOLLOW_MAX_MS, DeviceLinkRules.scanBackoffMs(3))
        assertEquals(DeviceLinkRules.FOLLOW_MAX_MS, DeviceLinkRules.scanBackoffMs(10))
    }
}
