package com.meridian11.books.bentobar.items

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Pure-Kotlin fallback parser for Samsung One UI devices running Shizuku as `shell` (`uid=2000`),
 * where `BatteryManager.semGetDeviceBatteryInfos()` throws `SecurityException` because
 * `com.samsung.android.permission.SEM_BATTERY_INFO` is `signature|privileged`.
 *
 * Uses only data readable with `shell`'s granted `READ_LOGS` and `DUMP` permissions:
 * 1. `BatteryWidget/GalaxyBudsTypeConverter` JSON (full MAC, Buds L/R/Cradle levels & charging)
 * 2. `BatteryWidget/DeviceInfoManager` `loadConnectedDevices after` (latest snapshot of all connected Samsung companions)
 * 3. `DeviceBatteryInfoService` `Name : ... / BatteryLevel : ... / Status : ...` (works even without Samsung's Battery Widget)
 * 4. `dumpsys bluetooth_manager` `SemMetadata:` TLV hex (Buds L/R/Cradle fallback without Samsung's Battery Widget)
 *
 * Emits the same tab-separated `device\t...` format as [RootTool.readBatteries]. Never logs device names or addresses.
 */
object CompanionFallbackRules {
    private data class Record(
        var address: String = "",
        var suffix: String = "",
        var deviceType: Int = -1,
        var level: Int = -1,
        var status: Int = 1,
        var left: Int = -1,
        var right: Int = -1,
        var cradle: Int = -1,
        var leftStatus: Int = 1,
        var rightStatus: Int = 1,
        var cradleStatus: Int = 1,
        var name: String = "",
        var live: Boolean = false,
    )

    private val DEVICE_INFO_LINE = Regex(
        """DeviceInfo\{mID='([^']*)',\s*mDeviceName='(.*?)',\s*mDeviceType\s*=\s*(-?\d+),\s*mBatteryLevel\s*=\s*(-?\d+),\s*mIsCharging\s*=\s*(true|false)""",
    )
    private val DBIS_LINE = Regex(
        """DeviceBatteryInfoService:\s*Name\s*:\s*(.*?)\s*/\s*BatteryLevel\s*:\s*(-?\d+)\s*/\s*Status\s*:\s*(-?\d+)""",
    )
    private val BDBM_ALIAS_LINE = Regex(
        """BluetoothDeviceBatteryManager:\s*#\s*Alias\((.*?)\)\s*/\s*Address\(([^)]*)\)""",
    )
    private val BDBM_LEVEL_LINE = Regex(
        """BluetoothDeviceBatteryManager:\s*#\s*(Left|Right|Cradle)\s+Level:\s*(-?\d+)""",
    )
    private val TIMESTAMP_PREFIX = Regex("""^(\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d{3})""")
    private val MASKED_MAC = Regex("""^(?:[0-9A-Fa-fXx]{2}:){5}[0-9A-Fa-f]{2}""")
    private val SEM_META_LINE = Regex("""^\s*([0-9A-Fa-fXx:]{17})\s+\{.*Data\(([0-9A-Fa-f]+)\)""")

    /**
     * Parses combined Samsung logcat + `SemMetadata` output into [RootTool]-compatible lines.
     * [selfName] is this phone/tablet's own display name so it is never emitted as a companion peripheral.
     */
    fun parse(logcat: String, semMetadata: String = "", selfName: String = ""): String {
        val selfNorm = normalizeName(selfName)
        val byKey = LinkedHashMap<String, Record>()

        fun keyFor(addr: String, suffix: String, name: String): String {
            val cleanAddr = addr.uppercase().takeIf { isFullMac(it) }.orEmpty()
            val cleanSuf = suffix.uppercase().ifEmpty { macSuffix(cleanAddr) }
            val normName = normalizeName(name)
            // Match existing record by full MAC, 5-char MAC suffix, or normalized name.
            if (cleanAddr.isNotEmpty()) {
                byKey.entries.firstOrNull { it.value.address == cleanAddr }?.let { return it.key }
            }
            if (cleanSuf.isNotEmpty()) {
                byKey.entries.firstOrNull { it.value.suffix == cleanSuf }?.let { return it.key }
            }
            if (normName.isNotEmpty()) {
                byKey.entries.firstOrNull { normalizeName(it.value.name) == normName }?.let { return it.key }
            }
            return cleanAddr.ifEmpty { if (cleanSuf.isNotEmpty()) "XX:XX:XX:XX:$cleanSuf" else "NAME:$normName" }
        }

        fun getOrCreate(addr: String, suffix: String, name: String): Record {
            val k = keyFor(addr, suffix, name)
            val rec = byKey.getOrPut(k) { Record() }
            if (isFullMac(addr)) {
                rec.address = addr.uppercase()
                rec.suffix = macSuffix(rec.address)
            } else if (suffix.isNotEmpty() && rec.suffix.isEmpty()) {
                rec.suffix = suffix.uppercase()
                if (rec.address.isEmpty()) rec.address = "XX:XX:XX:XX:${rec.suffix}"
            }
            val cleanedName = cleanName(name)
            if (cleanedName.isNotEmpty()) rec.name = cleanedName
            return rec
        }

        // 1. Parse BatteryWidget/GalaxyBudsTypeConverter JSON chronologically.
        // Preserves the latest valid cradle level (1..100) even if a later reading dropped back to -1 after closing the lid.
        for (line in logcat.lineSequence()) {
            val idx = line.indexOf("buildGalaxyBudsInfoGroup()")
            if (idx < 0) continue
            val jsonStart = line.indexOf('{', idx)
            if (jsonStart < 0) continue
            val obj = runCatching { Json.parseToJsonElement(line.substring(jsonStart)).jsonObject }.getOrNull() ?: continue
            fun str(k: String): String = obj[k]?.jsonPrimitive?.contentOrNull.orEmpty()
            fun num(k: String): Int = obj[k]?.jsonPrimitive?.intOrNull ?: -1
            fun bool(k: String): Boolean = obj[k]?.jsonPrimitive?.booleanOrNull == true
            val addr = str("mAddress").trim().uppercase()
            val name = cleanName(str("mDeviceName"))
            if (addr.isEmpty() && name.isEmpty()) continue
            val rec = getOrCreate(addr, macSuffix(addr), name)
            rec.deviceType = 3 // Earbuds
            val level = num("mBatteryLevel")
            if (level in 0..100) rec.level = level
            rec.status = if (bool("mIsCharging")) 2 else 3
            val left = num("mExtraBatteryLevelLeft")
            val right = num("mExtraBatteryLevelRight")
            val cradle = num("mExtraBatteryLevelCradle")
            rec.left = left
            rec.right = right
            rec.leftStatus = if (bool("mIsChargingLeft")) 2 else if (left in 1..100) 3 else 1
            rec.rightStatus = if (bool("mIsChargingRight")) 2 else if (right in 1..100) 3 else 1
            if (cradle in 1..100) {
                rec.cradle = cradle
                rec.cradleStatus = if (bool("mIsChargingCradle")) 2 else 3
            } else {
                // Keep last seen cradle level in this log buffer, but clear active charging flag once cradle isn't reporting.
                rec.cradleStatus = 3
            }
        }

        // 2. Parse BatteryWidget/DeviceInfoManager: keep only the LATEST snapshot pass so disconnected devices drop cleanly.
        val dimLines = logcat.lineSequence()
            .filter { "loadConnectedDevices after" in it && "DeviceInfo{" in it }
            .toList()
        val hasDimSnapshot = dimLines.isNotEmpty()
        val dimFullTs = if (hasDimSnapshot) TIMESTAMP_PREFIX.find(dimLines.last())?.groupValues?.get(1) else null
        if (hasDimSnapshot) {
            // Group trailing lines from the latest pass (same second or within the last DeviceInfoManager pass).
            val lastTs = dimFullTs?.substringBefore('.')
            val latestBatch = if (lastTs != null) {
                dimLines.takeLastWhile { line ->
                    TIMESTAMP_PREFIX.find(line)?.groupValues?.get(1)?.substringBefore('.') == lastTs
                }
            } else {
                dimLines.takeLast(8)
            }
            for (line in latestBatch) {
                val m = DEVICE_INFO_LINE.find(line) ?: continue
                val rawId = m.groupValues[1].trim()
                val name = cleanName(m.groupValues[2])
                val widgetType = m.groupValues[3].toIntOrNull() ?: -1
                val level = m.groupValues[4].toIntOrNull() ?: -1
                val charging = m.groupValues[5] == "true"
                // widgetType 0 (or 00:00) is the phone/tablet itself.
                if (widgetType == 0 || rawId.endsWith("00:00")) continue
                if (selfNorm.isNotEmpty() && normalizeName(name) == selfNorm) continue
                if (level !in 0..100) continue
                val suffix = extractMaskedSuffix(rawId)
                val mappedType = when (widgetType) {
                    1 -> 4 // Watch
                    2, 3, 10001 -> 3 // Earbuds / Audio
                    else -> -1
                }
                val rec = getOrCreate("", suffix, name)
                if (mappedType > 0 && rec.deviceType <= 0) rec.deviceType = mappedType
                rec.level = level
                rec.status = if (charging) 2 else 3
                rec.live = true
            }
        } else {
            // No DeviceInfoManager snapshot in logcat: GalaxyBudsTypeConverter entries remain live.
            byKey.values.forEach { it.live = true }
        }

        // 3. Parse DeviceBatteryInfoService lines (works even without Samsung's Battery Widget on the home screen).
        for (line in logcat.lineSequence()) {
            val m = DBIS_LINE.find(line) ?: continue
            val name = cleanName(m.groupValues[1])
            val level = m.groupValues[2].toIntOrNull() ?: continue
            val status = m.groupValues[3].toIntOrNull() ?: 1
            if (name.isEmpty() || level !in 0..100) continue
            val norm = normalizeName(name)
            if (selfNorm.isNotEmpty() && norm == selfNorm) continue
            val lineTs = TIMESTAMP_PREFIX.find(line)?.groupValues?.get(1)
            val existing = byKey.values.firstOrNull { normalizeName(it.name) == norm }
            if (existing != null) {
                // Only overwrite DeviceInfoManager's reading if this log line is at least as recent.
                if (dimFullTs == null || lineTs == null || lineTs >= dimFullTs) {
                    existing.level = level
                    existing.status = status
                }
            } else if (!hasDimSnapshot) {
                // Only add unknown devices when DeviceInfoManager isn't providing the authoritative connected set,
                // and only if their name clearly identifies a watch, buds, or stylus.
                val inferredType = when {
                    DevicesRules.looksLikeWatch(name) -> 4
                    DevicesRules.looksLikeEarbuds(name) -> 3
                    name.contains("s pen", ignoreCase = true) || name.contains("stylus", ignoreCase = true) -> 6
                    else -> -1
                }
                if (inferredType > 0) {
                    val rec = getOrCreate("", "", name)
                    rec.deviceType = inferredType
                    rec.level = level
                    rec.status = status
                    rec.live = true
                }
            }
        }

        // 3b. Parse system_server BluetoothDeviceBatteryManager lines (Buds Left/Right/Cradle even without Samsung Battery Widget).
        // Never marks disconnected devices live; preserves the latest valid cradle level (1..100) seen in the log buffer.
        var bdbmAlias = ""
        for (line in logcat.lineSequence()) {
            if ("BluetoothDeviceBatteryManager:" !in line) continue
            BDBM_ALIAS_LINE.find(line)?.let { m ->
                bdbmAlias = cleanName(m.groupValues[1])
                continue
            }
            if (bdbmAlias.isEmpty()) continue
            val lm = BDBM_LEVEL_LINE.find(line) ?: continue
            val field = lm.groupValues[1]
            val value = lm.groupValues[2].toIntOrNull() ?: continue
            val rec = getOrCreate("", "", bdbmAlias)
            if (rec.deviceType <= 0) rec.deviceType = 3
            when (field) {
                "Left" -> if (value in 1..100) {
                    rec.left = value
                    if (rec.leftStatus == 1) rec.leftStatus = 3
                }
                "Right" -> if (value in 1..100) {
                    rec.right = value
                    if (rec.rightStatus == 1) rec.rightStatus = 3
                }
                "Cradle" -> if (value in 1..100) {
                    rec.cradle = value
                    if (rec.cradleStatus == 1) rec.cradleStatus = 3
                }
            }
        }

        // 4. Parse dumpsys bluetooth_manager SemMetadata TLV hex for Buds L/R/Cradle when GalaxyBudsTypeConverter wasn't present.
        // Never marks a disconnected cached device as live (emitted as `meta` so only already-connected BT devices use it).
        for (line in semMetadata.lineSequence()) {
            val m = SEM_META_LINE.find(line) ?: continue
            val maskedAddr = m.groupValues[1].trim().uppercase()
            val hex = m.groupValues[2]
            val parsed = parseSemMetadataHex(hex) ?: continue
            val fullAddr = parsed.fullMac.ifEmpty { maskedAddr }
            val suffix = macSuffix(fullAddr).ifEmpty { extractMaskedSuffix(maskedAddr) }
            val rec = getOrCreate(fullAddr, suffix, parsed.name)
            if (rec.deviceType <= 0 && (parsed.left in 1..100 || parsed.right in 1..100 || parsed.cradle in 1..100 || DevicesRules.looksLikeEarbuds(rec.name))) {
                rec.deviceType = 3
            }
            if (rec.left !in 1..100 && parsed.left in 1..100) {
                rec.left = parsed.left
                if (rec.leftStatus == 1) rec.leftStatus = 3
            }
            if (rec.right !in 1..100 && parsed.right in 1..100) {
                rec.right = parsed.right
                if (rec.rightStatus == 1) rec.rightStatus = 3
            }
            if (rec.cradle !in 1..100 && parsed.cradle in 1..100) {
                rec.cradle = parsed.cradle
                if (rec.cradleStatus == 1) rec.cradleStatus = 3
            }
            if (rec.level !in 0..100) {
                val minEar = listOf(rec.left, rec.right).filter { it in 1..100 }.minOrNull()
                if (minEar != null) rec.level = minEar
            }
        }

        return buildString {
            for (rec in byKey.values) {
                val level = rec.level.takeIf { it in 0..100 }
                    ?: listOf(rec.left, rec.right).filter { it in 1..100 }.minOrNull()
                    ?: continue
                val addr = rec.address.ifEmpty {
                    if (rec.suffix.isNotEmpty()) "XX:XX:XX:XX:${rec.suffix}"
                    else syntheticAddress(rec.name)
                }
                val tag = if (rec.live) "device" else "meta"
                append(
                    listOf(
                        tag,
                        addr,
                        rec.deviceType,
                        level,
                        rec.status,
                        rec.left,
                        rec.right,
                        rec.cradle,
                        rec.leftStatus,
                        rec.rightStatus,
                        rec.cradleStatus,
                        cleanName(rec.name),
                    ).joinToString("\t"),
                )
                append('\n')
            }
        }
    }

    internal data class SemMeta(
        val fullMac: String = "",
        val name: String = "",
        val left: Int = -1,
        val right: Int = -1,
        val cradle: Int = -1,
    )

    /**
     * Parses Samsung `SemMetadata` `Data(...)` TLV payload:
     * Each entry is `[id:1][kind:1][len:1][value:len]` after the 2-byte `00 02` header.
     * - `08 02 01 <v>`: Left earbud battery (0..100, 0xFF = unknown)
     * - `09 02 01 <v>`: Right earbud battery (0..100, 0xFF = unknown)
     * - `0A 02 01 <v>`: Cradle/case battery (0..100, 0xFF = unknown)
     * - `1E 02 06 <6 bytes>`: Full Bluetooth MAC address
     * - `26 02 <len> <utf8>`: User-assigned device name
     * - `23 02 <len> <utf8>`: Model name fallback (e.g. "Galaxy Buds4 Pro")
     */
    internal fun parseSemMetadataHex(hex: String): SemMeta? {
        if (hex.length < 10 || hex.length % 2 != 0) return null
        val bytes = ByteArray(hex.length / 2) { i ->
            hex.substring(i * 2, i * 2 + 2).toIntOrNull(16)?.toByte() ?: return null
        }
        var pos = 0
        // Skip leading 00 02 version/header if present.
        if (bytes.size >= 2 && bytes[0].toInt() == 0x00 && bytes[1].toInt() == 0x02) pos = 2
        var fullMac = ""
        var customName = ""
        var modelName = ""
        var left = -1
        var right = -1
        var cradle = -1
        while (pos + 3 <= bytes.size) {
            val id = bytes[pos].toInt() and 0xFF
            val kind = bytes[pos + 1].toInt() and 0xFF
            val len = bytes[pos + 2].toInt() and 0xFF
            pos += 3
            if (pos + len > bytes.size) break
            if (kind == 0x02) {
                when (id) {
                    0x08 -> if (len == 1) {
                        val v = bytes[pos].toInt() and 0xFF
                        if (v in 1..100) left = v
                    }
                    0x09 -> if (len == 1) {
                        val v = bytes[pos].toInt() and 0xFF
                        if (v in 1..100) right = v
                    }
                    0x0A -> if (len == 1) {
                        val v = bytes[pos].toInt() and 0xFF
                        if (v in 1..100) cradle = v
                    }
                    0x1E -> if (len == 6) {
                        fullMac = (0 until 6).joinToString(":") { i ->
                            "%02X".format(bytes[pos + i].toInt() and 0xFF)
                        }
                    }
                    0x23 -> if (len in 1..64) {
                        modelName = cleanName(String(bytes, pos, len, Charsets.UTF_8))
                    }
                    0x26 -> if (len in 1..64) {
                        customName = cleanName(String(bytes, pos, len, Charsets.UTF_8))
                    }
                }
            }
            pos += len
        }
        val name = customName.ifEmpty { modelName }
        if (fullMac.isEmpty() && name.isEmpty() && left < 0 && right < 0 && cradle < 0) return null
        return SemMeta(fullMac = fullMac, name = name, left = left, right = right, cradle = cradle)
    }

    private fun isFullMac(s: String): Boolean =
        s.length == 17 && s.count { it == ':' } == 5 && !s.startsWith("XX:", ignoreCase = true)

    internal fun macSuffix(addr: String): String {
        val m = MASKED_MAC.find(addr.trim())?.value ?: return ""
        return m.takeLast(5).uppercase()
    }

    /** Extracts `HH:HH` suffix from Samsung BatteryWidget IDs like `XX:XX:XX:XX:B9:56` or `XX:XX:XX:XX:63:502`. */
    internal fun extractMaskedSuffix(id: String): String {
        val m = MASKED_MAC.find(id.trim())?.value ?: return ""
        return m.takeLast(5).uppercase()
    }

    private fun syntheticAddress(name: String): String {
        val h = normalizeName(name).hashCode()
        val b2 = (h ushr 24) and 0xFF
        val b3 = (h ushr 16) and 0xFF
        val b4 = (h ushr 8) and 0xFF
        val b5 = h and 0xFF
        return "02:00:%02X:%02X:%02X:%02X".format(b2, b3, b4, b5)
    }

    private fun cleanName(raw: String): String = raw.replace(Regex("[\\t\\r\\n]+"), " ").trim()
    private fun normalizeName(raw: String): String = cleanName(raw).lowercase()
}
