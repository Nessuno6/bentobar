package com.meridian11.books.bentobar.items

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionFallbackRulesTest {

    @Test
    fun parsesLiveS25UltraLogcatForWatch7AndBuds4ProWithCradleHistory() {
        val logcat = """
            12-19 12:15:00.100  8979  8979 I BatteryWidget/GalaxyBudsTypeConverter: buildGalaxyBudsInfoGroup() {"mAddress":"B0:64:E0:A4:63:50","mBatteryLevel":62,"mDeviceName":"Francesco\u0027s Buds4 Pro ","mDeviceType":10001,"mExtraBatteryLevelCradle":84,"mExtraBatteryLevelLeft":62,"mExtraBatteryLevelRight":63,"mIsCharging":false,"mIsChargingCradle":true,"mIsChargingLeft":false,"mIsChargingRight":false,"mParingTime":1797679334116}
            12-19 12:31:00.571  8979  8979 I BatteryWidget/GalaxyBudsTypeConverter: buildGalaxyBudsInfoGroup() {"mAddress":"B0:64:E0:A4:63:50","mBatteryLevel":56,"mDeviceName":"Francesco\u0027s Buds4 Pro ","mDeviceType":10001,"mExtraBatteryLevelCradle":-1,"mExtraBatteryLevelLeft":-1,"mExtraBatteryLevelRight":-1,"mIsCharging":false,"mIsChargingCradle":false,"mIsChargingLeft":false,"mIsChargingRight":false,"mParingTime":1797679334116}
            12-19 12:31:00.571  8979  8979 I BatteryWidget/DeviceInfoManager: [81] loadConnectedDevices after :  DeviceInfo{mID='XX:XX:XX:XX:00:00', mDeviceName='Francesco's S25 Ultra', mDeviceType =0, mBatteryLevel=99, mIsCharging=true, mOrder=1, mIsDimChart=false, mParingTime =1792390580958}
            12-19 12:31:00.571  8979  8979 I BatteryWidget/DeviceInfoManager: [81] loadConnectedDevices after :  DeviceInfo{mID='XX:XX:XX:XX:B9:56', mDeviceName='Francesco's Watch7', mDeviceType =1, mBatteryLevel=97, mIsCharging=false, mOrder=2, mIsDimChart=false, mParingTime =1797677261535}
            12-19 12:31:00.571  8979  8979 I BatteryWidget/DeviceInfoManager: [81] loadConnectedDevices after :  DeviceInfo{mID='XX:XX:XX:XX:63:502', mDeviceName='Francesco's Buds4 Pro ', mDeviceType =2, mBatteryLevel=56, mIsCharging=false, mOrder=3, mIsDimChart=false, mParingTime =1797679334116}
            12-19 12:31:36.119  2913  8505 I DeviceBatteryInfoService: Name : Francesco's S25 Ultra / BatteryLevel : 99 / Status : 2
            12-19 12:31:36.119  2913  8505 I DeviceBatteryInfoService: Name : Francesco's Buds4 Pro  / BatteryLevel : 55 / Status : 1
            12-19 12:31:36.119  2913  8505 I DeviceBatteryInfoService: Name : Francesco's Watch7 / BatteryLevel : 96 / Status : 2
        """.trimIndent()

        val raw = CompanionFallbackRules.parse(logcat, selfName = "Francesco's S25 Ultra")
        val companions = DevicesRules.companions(raw)

        // Buds matched by exact full MAC, trimmed name, latest DBIS level (55), and preserved cradle (84, no longer charging).
        val buds = DevicesRules.matchCompanion(companions, "B0:64:E0:A4:63:50", "Francesco's Buds4 Pro")
        assertNotNull(buds)
        assertEquals(55, buds!!.level)
        assertEquals(84, buds.case)
        assertEquals(false, buds.caseCharging)
        assertEquals("Francesco's Buds4 Pro", buds.name)
        assertTrue(buds.earbuds)

        // Watch7 matched by 5-char suffix (B9:56) against real bonded MAC E8:C9:13:76:B9:56!
        val watch = DevicesRules.matchCompanion(companions, "E8:C9:13:76:B9:56", "Galaxy Watch7 (DC8N)")
        assertNotNull(watch)
        assertEquals(96, watch!!.level)
        assertEquals(true, watch.charging)
        assertEquals("Francesco's Watch7", watch.name)

        // Phone itself is never emitted as a companion.
        assertNull(DevicesRules.matchCompanion(companions, "00:00:00:00:00:00", "Francesco's S25 Ultra"))

        // companionExtras must not duplicate Watch7 once bondedAudio already surfaced it.
        val bondedWatch = DevicesRules.Audio("E8:C9:13:76:B9:56", "Francesco's Watch7", 96, deviceClass = DevicesRules.WEARABLE)
        val bondedBuds = DevicesRules.Audio("B0:64:E0:A4:63:50", "Francesco's Buds4 Pro", 55, deviceClass = DevicesRules.AUDIO_VIDEO)
        val extras = DevicesRules.companionExtras(raw, listOf(bondedWatch, bondedBuds))
        assertTrue("expected no duplicate extras, got $extras", extras.isEmpty())
    }

    @Test
    fun worksWithoutSamsungBatteryWidgetUsingDeviceBatteryInfoServiceAndSemMetadata() {
        val logcat = """
            12-19 12:31:36.119  2913  8505 I DeviceBatteryInfoService: Name : Francesco's S25 Ultra / BatteryLevel : 99 / Status : 2
            12-19 12:31:36.119  2913  8505 I DeviceBatteryInfoService: Name : Francesco's Watch7 / BatteryLevel : 97 / Status : 3
        """.trimIndent()
        // SemMetadata TLV: 00 02 header, 08 02 01 3C (L=60), 09 02 01 3D (R=61), 0A 02 01 54 (Cradle=84),
        // 1E 02 06 B064E0A46350 (MAC), 26 02 0A 42756473342050726F20 ("Buds4 Pro ")
        val semMeta = "    XX:XX:XX:XX:63:50 {ASM(1),Feat(),Data(00020802013C0902013D0A0201541E0206B064E0A4635026020A42756473342050726F20),ADT(2)}"

        val raw = CompanionFallbackRules.parse(logcat, semMeta, selfName = "Francesco's S25 Ultra")
        val companions = DevicesRules.companions(raw)

        // Watch7 matched by watch model token even without masked MAC!
        val watch = DevicesRules.matchCompanion(companions, "E8:C9:13:76:B9:56", "Galaxy Watch7 (DC8N)")
        assertNotNull(watch)
        assertEquals(97, watch!!.level)

        // SemMetadata provides L=60, R=61, Cradle=84 for connected Buds4 Pro, without surfacing as a live extra when disconnected.
        val buds = DevicesRules.matchCompanion(companions, "B0:64:E0:A4:63:50", "Buds4 Pro")
        assertNotNull(buds)
        assertEquals(60, buds!!.left)
        assertEquals(61, buds.right)
        assertEquals(84, buds.case)

        val extras = DevicesRules.companionExtras(raw, emptyList())
        assertEquals(listOf("Francesco's Watch7"), extras.map { it.name })
    }

    @Test
    fun disconnectedBudsDroppedFromLatestDeviceInfoManagerBatchAreNotSurfacedAsLive() {
        val logcat = """
            12-19 12:15:00.100  8979  8979 I BatteryWidget/GalaxyBudsTypeConverter: buildGalaxyBudsInfoGroup() {"mAddress":"B0:64:E0:A4:63:50","mBatteryLevel":62,"mDeviceName":"Francesco\u0027s Buds4 Pro ","mDeviceType":10001,"mExtraBatteryLevelCradle":84,"mExtraBatteryLevelLeft":62,"mExtraBatteryLevelRight":63,"mIsCharging":false,"mIsChargingCradle":false,"mIsChargingLeft":false,"mIsChargingRight":false}
            12-19 12:31:00.571  8979  8979 I BatteryWidget/DeviceInfoManager: [81] loadConnectedDevices after :  DeviceInfo{mID='XX:XX:XX:XX:00:00', mDeviceName='Francesco's S25 Ultra', mDeviceType =0, mBatteryLevel=99, mIsCharging=true}
            12-19 12:31:00.571  8979  8979 I BatteryWidget/DeviceInfoManager: [81] loadConnectedDevices after :  DeviceInfo{mID='XX:XX:XX:XX:B9:56', mDeviceName='Francesco's Watch7', mDeviceType =1, mBatteryLevel=97, mIsCharging=false}
        """.trimIndent()

        val raw = CompanionFallbackRules.parse(logcat, selfName = "Francesco's S25 Ultra")
        val extras = DevicesRules.companionExtras(raw, emptyList())
        assertEquals(listOf("Francesco's Watch7"), extras.map { it.name })

        // Yet the harvested cradle reading (84%) is still available in companions() for Cases.saw()!
        val budsMeta = DevicesRules.companions(raw)["B0:64:E0:A4:63:50"]
        assertNotNull(budsMeta)
        assertEquals(84, budsMeta!!.case)
    }

    @Test
    fun parsesBluetoothDeviceBatteryManagerCradleAndPreservesAfterLidCloses() {
        val logcat = """
            12-19 12:48:10.100  2913  4759 I BluetoothDeviceBatteryManager: # Alias(Francesco's Buds4 Pro ) / Address(B064E0_0)
            12-19 12:48:10.101  2913  4759 I BluetoothDeviceBatteryManager: # Left Level: 55
            12-19 12:48:10.102  2913  4759 I BluetoothDeviceBatteryManager: # Right Level: 56
            12-19 12:48:10.103  2913  4759 I BluetoothDeviceBatteryManager: # Cradle Level: 84
            12-19 12:49:44.294  2913  4759 I BluetoothDeviceBatteryManager: # Alias(Francesco's Buds4 Pro ) / Address(B064E0_0)
            12-19 12:49:44.296  2913  4759 I BluetoothDeviceBatteryManager: # Left Level: 52
            12-19 12:49:44.296  2913  4759 I BluetoothDeviceBatteryManager: # Right Level: 52
            12-19 12:49:44.296  2913  4759 I BluetoothDeviceBatteryManager: # Cradle Level: -1
        """.trimIndent()

        val raw = CompanionFallbackRules.parse(logcat, selfName = "Francesco's S25 Ultra")
        val parsed = DevicesRules.companions(raw)
        val buds = DevicesRules.matchCompanion(parsed, "B0:64:E0:A4:63:50", "Francesco's Buds4 Pro")
        assertNotNull(buds)
        assertEquals(52, buds!!.left)
        assertEquals(52, buds.right)
        assertEquals(84, buds.case)
        // Must not be emitted as live when no DeviceInfoManager/DBIS marked it live.
        assertEquals(emptyList<DevicesRules.Audio>(), DevicesRules.companionExtras(raw, emptyList()))
    }
}
