package com.meridian11.books.bentobar.items

import com.meridian11.books.bentobar.items.DevicesRules.Device
import com.meridian11.books.bentobar.items.DevicesRules.Ears
import com.meridian11.books.bentobar.items.DevicesRules.Kind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Pure, unit-tested rules for BentoBar's Connected devices bridge to Better Ecosystem Services ([Link]).
 *
 * Replaces Google's Cross-Device SDK with Better Ecosystem Services' end-to-end encrypted protocol
 * (LAN Wi-Fi, Wi-Fi Direct, and Firebase Internet Relay), bridged locally via `BesDevicesProvider`.
 */
object DeviceLinkRules {
    /** The descriptor prefix of every device another paired device told us of. */
    const val PREFIX = "link:"

    const val BES_PACKAGE = "com.deangelis.betterecosystemservices"
    const val BES_PLUGIN_PACKAGE = "com.deangelis.betterecosystemservices.plugin.connecteddevices"
    const val BES_MAIN_ACTIVITY = "com.deangelis.notificationsync.MainActivity"
    const val BES_EXTRA_PAGE = "page"
    const val BES_PAGE_CONNECTED_DEVICES = "connected_devices"
    const val BES_PAGE_PAIRING = "set_general"
    const val BES_PAGE_HOME = "home"
    const val BES_RELEASES_URL = "https://github.com/Nessuno6/BetterEcosystemServices/releases/latest"

    const val BES_AUTHORITY = "com.deangelis.betterecosystemservices.devices"
    const val BES_URI = "content://$BES_AUTHORITY/devices"
    const val ACTION_BES_REFRESH_REQUEST = "com.deangelis.betterecosystemservices.action.DEVICES_REFRESH_REQUEST"

    const val METHOD_PUSH = "push"
    const val METHOD_REFRESH = "refresh"
    const val EXTRA_PAYLOAD = "payload"
    const val EXTRA_OK = "ok"

    const val EXTRA_PLUGIN_INSTALLED = "plugin_installed"
    const val EXTRA_PAIRED = "paired"
    const val EXTRA_PAUSED = "paused"
    const val EXTRA_SHARING_ENABLED = "sharing_enabled"
    const val EXTRA_PEER_COUNT = "peer_count"
    const val EXTRA_ONLINE_COUNT = "online_count"
    const val EXTRA_PEER_NAMES = "peer_names"

    /** Minimum interval between outgoing local-battery pushes to BES unless the payload changed. */
    const val PUSH_EVERY_MS = 20_000L
    /** Safety-net pull cadence alongside the instant ContentObserver on [BES_URI]. */
    const val PULL_EVERY_MS = 60_000L

    /** High-level state of the Better Ecosystem Services Connected devices link. */
    enum class State {
        /** Turned off inside BentoBar by the user. */
        OFF,
        /** Better Ecosystem Services is not installed on this device. */
        BES_MISSING,
        /** Better Ecosystem Services is installed, but its Connected devices plugin is not. */
        PLUGIN_MISSING,
        /** Plugin installed, but Better Ecosystem Services is not paired with another device yet. */
        NOT_PAIRED,
        /** Better Ecosystem Services connections are paused from its Device links tile. */
        PAUSED,
        /** Ready and listening, waiting for a paired device to report its battery. */
        WAITING,
        /** Actively receiving live batteries from one or more paired devices. */
        CONNECTED,
    }

    /** One row read from Better Ecosystem Services' `BesDevicesProvider`. */
    data class RemoteRow(
        val peerId: String,
        val peerName: String,
        val peerVia: String,
        val isSelf: Boolean,
        val kind: String,
        val name: String,
        val percent: Int,
        val charging: Boolean,
        val speed: Int,
        val earLeft: Int = -1,
        val earRight: Int = -1,
        val earLeftCharging: Boolean = false,
        val earRightCharging: Boolean = false,
        val casePercent: Int = -1,
        val caseCharging: Boolean = false,
        val updatedAt: Long = 0L,
    )

    /** Resolves the user-facing link state from local toggle + BES provider extras + received rows. */
    fun resolveState(
        enabled: Boolean,
        besInstalled: Boolean,
        pluginInstalled: Boolean,
        paired: Boolean,
        paused: Boolean,
        hasRemoteDevices: Boolean,
    ): State = when {
        !enabled -> State.OFF
        !besInstalled -> State.BES_MISSING
        !pluginInstalled -> State.PLUGIN_MISSING
        !paired -> State.NOT_PAIRED
        paused -> State.PAUSED
        hasRemoteDevices -> State.CONNECTED
        else -> State.WAITING
    }

    /** Which Better Ecosystem Services screen to open when the user taps the link action. */
    fun besPageFor(state: State): String = when (state) {
        State.PLUGIN_MISSING -> BES_PAGE_HOME
        State.NOT_PAIRED -> BES_PAGE_PAIRING
        else -> BES_PAGE_CONNECTED_DEVICES
    }

    /** Maps a BentoBar [Kind] (+ earbud hint) to BES's wire kind string. */
    fun wireKindOf(kind: Kind, ears: Ears?, name: String): String = when (kind) {
        Kind.PHONE -> "phone"
        Kind.TABLET -> "tablet"
        Kind.WATCH -> "watch"
        Kind.HEADPHONES -> if (ears != null || looksLikeBuds(name)) "earbuds" else "headphones"
        Kind.MOUSE -> "mouse"
        Kind.KEYBOARD -> "keyboard"
        Kind.STYLUS -> "stylus"
        Kind.GAMEPAD -> "controller"
    }

    /** Maps a BES wire kind string back to BentoBar's [Kind]. */
    fun kindFromWire(wire: String): Kind = when (wire.lowercase()) {
        "phone" -> Kind.PHONE
        "tablet", "pc" -> Kind.TABLET
        "watch" -> Kind.WATCH
        "earbuds", "headphones" -> Kind.HEADPHONES
        "mouse" -> Kind.MOUSE
        "keyboard" -> Kind.KEYBOARD
        "stylus" -> Kind.STYLUS
        "controller", "gamepad" -> Kind.GAMEPAD
        else -> Kind.HEADPHONES
    }

    private fun looksLikeBuds(name: String): Boolean {
        val lower = name.lowercase()
        return "buds" in lower || "airpods" in lower || "earbud" in lower || "pods" in lower || "ear (" in lower
    }

    /** Reconstructs which earbuds are reporting from BES's left/right percentages (-1 = absent). */
    fun earsFromPair(left: Int, right: Int): Ears? {
        val l = left in 0..100
        val r = right in 0..100
        return when {
            l && r -> Ears.BOTH
            l -> Ears.LEFT
            r -> Ears.RIGHT
            else -> null
        }
    }

    /** Reconstructs which earbuds are charging from BES's left/right flags. */
    fun chargingEarsFromPair(left: Boolean, right: Boolean): Ears? = when {
        left && right -> Ears.BOTH
        left -> Ears.LEFT
        right -> Ears.RIGHT
        else -> null
    }

    /** Maps BES's numeric charging speed (0 = normal, 1 = fast, 2 = super fast) to [ChargeSpeed]. */
    fun chargeSpeedFromWire(speed: Int, charging: Boolean): ChargeSpeed? {
        if (!charging) return null
        return when {
            speed >= 2 -> ChargeSpeed.SUPER
            speed == 1 -> ChargeSpeed.FAST
            else -> ChargeSpeed.NORMAL
        }
    }

    /** Maps BentoBar's [ChargeSpeed] to BES's numeric wire speed (0..2). */
    fun wireSpeedOf(speed: ChargeSpeed?): Int = when (speed) {
        ChargeSpeed.SUPER, ChargeSpeed.SUPER_2 -> 2
        ChargeSpeed.FAST -> 1
        ChargeSpeed.NORMAL, null -> 0
    }

    /**
     * Encodes this device's own battery and locally discovered peripherals (excluding any `link:`
     * remote entries) into the JSON payload expected by `BesDevicesProvider.METHOD_PUSH`.
     */
    fun encodePushPayload(
        self: Device?,
        own: List<Device>,
        cases: Map<String, Pair<Int, Boolean>> = emptyMap(),
    ): String {
        val localPeripherals = own.filter { !it.descriptor.startsWith(PREFIX) && it.percent != null }
        val normalizedCases = LinkedHashMap<String, Triple<String, Int, Boolean>>()
        for ((rawName, info) in cases) {
            val clean = cleanName(rawName)
            if (clean.isEmpty() || info.first !in 1..100) continue
            normalizedCases.putIfAbsent(clean.lowercase(), Triple(clean, info.first, info.second))
        }
        val emittedCaseKeys = HashSet<String>()
        val payload = buildJsonObject {
            put("v", 1)
            if (self != null && self.percent != null) {
                put("self", encodeEntry(self, isSelf = true, caseInfo = null))
            }
            put("peripherals", buildJsonArray {
                for (d in localPeripherals) {
                    val key = cleanName(d.name).lowercase()
                    val matched = normalizedCases[key]
                    if (matched != null) emittedCaseKeys += key
                    add(encodeEntry(d, isSelf = false, caseInfo = matched?.let { it.second to it.third }))
                }
                // Also share saved earbud cases while the earbuds themselves are resting inside the case (disconnected).
                for ((key, info) in normalizedCases) {
                    if (key in emittedCaseKeys) continue
                    val (name, cp, cc) = info
                    add(buildJsonObject {
                        put("kind", "case")
                        put("name", name)
                        put("pct", cp)
                        if (cc) put("chg", true)
                        put("casePct", cp)
                        if (cc) put("caseChg", true)
                    })
                }
            })
        }
        return payload.toString()
    }

    private fun encodeEntry(d: Device, isSelf: Boolean, caseInfo: Pair<Int, Boolean>?): JsonObject {
        val pct = (d.percent ?: 0).coerceIn(0, 100)
        return buildJsonObject {
            put("kind", wireKindOf(d.kind, d.ears, d.name))
            put("name", cleanName(d.name))
            put("pct", pct)
            if (d.charging) put("chg", true)
            if (isSelf && d.charging) {
                val spd = wireSpeedOf(d.speed)
                if (spd > 0) put("spd", spd)
            }
            d.ears?.let { ears ->
                val l = if (ears == Ears.LEFT || ears == Ears.BOTH) pct else -1
                val r = if (ears == Ears.RIGHT || ears == Ears.BOTH) pct else -1
                put("ears", JsonArray(listOf(JsonPrimitive(l), JsonPrimitive(r))))
            }
            d.chargingEars?.let { ce ->
                val lc = ce == Ears.LEFT || ce == Ears.BOTH
                val rc = ce == Ears.RIGHT || ce == Ears.BOTH
                if (lc || rc) put("cears", JsonArray(listOf(JsonPrimitive(lc), JsonPrimitive(rc))))
            }
            caseInfo?.let { (cp, cc) ->
                if (cp in 0..100) {
                    put("casePct", cp)
                    if (cc) put("caseChg", true)
                }
            }
        }
    }

    /**
     * Converts remote rows from Better Ecosystem Services into BentoBar [Device] entries,
     * keeping every remote device's own battery and deduplicating shared peripherals against [own]
     * (and across multiple remote peers) so local readings always win.
     */
    fun incoming(rows: List<RemoteRow>, own: List<Device>): List<Device> {
        fun same(a: String, b: String) = a.isNotBlank() && b.isNotBlank() &&
            (a.startsWith(b, ignoreCase = true) || b.startsWith(a, ignoreCase = true))

        val out = ArrayList<Device>(rows.size)
        val seenPeripheralNames = ArrayList<String>()
        var idx = 0
        for (r in rows) {
            if (r.kind.equals("case", ignoreCase = true)) continue
            if (r.percent !in 0..100) continue
            val name = cleanName(r.name.ifBlank { r.peerName })
            if (name.isEmpty()) continue
            if (!r.isSelf) {
                if (own.any { same(it.name, name) }) continue
                if (seenPeripheralNames.any { same(it, name) }) continue
                seenPeripheralNames += name
            }
            val kind = kindFromWire(r.kind)
            val ears = if (kind == Kind.HEADPHONES) {
                earsFromPair(r.earLeft, r.earRight)
                    ?: if (r.kind.equals("earbuds", ignoreCase = true) || looksLikeBuds(name)) Ears.BOTH else null
            } else null
            val chargingEars = if (kind == Kind.HEADPHONES) chargingEarsFromPair(r.earLeftCharging, r.earRightCharging) else null
            val speed = if (r.isSelf) chargeSpeedFromWire(r.speed, r.charging) else null
            val descriptor = "$PREFIX${r.peerId}:${idx++}"
            out += Device(
                descriptor = descriptor,
                name = name,
                kind = kind,
                percent = r.percent,
                charging = r.charging,
                ears = ears,
                speed = speed,
                chargingEars = chargingEars,
            )
        }
        return out
    }

    /** Extracts any earbud charging case levels reported by paired devices (`name -> (level, charging)`). */
    fun incomingCases(rows: List<RemoteRow>): List<Triple<String, Int, Boolean>> {
        val seen = HashSet<String>()
        val out = ArrayList<Triple<String, Int, Boolean>>()
        for (r in rows) {
            val isCaseRow = r.kind.equals("case", ignoreCase = true)
            val pct = when {
                r.casePercent in 1..100 -> r.casePercent
                isCaseRow && r.percent in 1..100 -> r.percent
                else -> continue
            }
            val name = cleanName(r.name)
            if (name.isEmpty() || !seen.add(name.lowercase())) continue
            out += Triple(name, pct, r.caseCharging || (isCaseRow && r.charging))
        }
        return out
    }

    /** Joins connected peer names cleanly for menus, widgets, and quick settings tile subtitles. */
    fun peerLabel(peers: List<String>): String? {
        val clean = peers.map { cleanName(it) }.filter { it.isNotEmpty() }.distinct()
        return if (clean.isEmpty()) null else clean.joinToString(", ")
    }

    private fun cleanName(name: String): String = name.replace(Regex("[\\t\\r\\n]+"), " ").trim().take(NAME_MAX)
    private const val NAME_MAX = 60
}
