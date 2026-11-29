package com.meridian11.books.bentobar.data

import com.meridian11.books.bentobar.items.CountdownItem
import com.meridian11.books.bentobar.items.ItemType
import com.meridian11.books.bentobar.items.Items
import com.meridian11.books.bentobar.items.TextItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * One catalog entry handed to Gemini Nano: its [type] id, localized [name] and [blurb], and whether it supports
 * "Only when active" ([canBeActive]) or is icon-only ([iconOnly]).
 */
data class NanoCatalogEntry(
    val type: String,
    val name: String,
    val blurb: String,
    val canBeActive: Boolean,
    val iconOnly: Boolean,
)

/**
 * A validated, ready-to-add bar element produced from natural language by Gemini Nano.
 * Every field has already been checked against [Items] and the item type's allowed option ranges.
 */
data class NanoItemSpec(
    val type: String,
    val area: Position? = null,
    val section: Section = Section.SHOWN,
    val whenActive: Boolean = false,
    val display: Display = Display.ICON_AND_TEXT,
    val options: Map<String, String> = emptyMap(),
) {
    /** Builds an [ItemConfig] with [id] and resolved [targetArea], merging [options] onto the type's defaults. */
    fun toItemConfig(id: String, targetArea: Position): ItemConfig {
        val itemType = Items.of(type)
        val merged = (itemType?.defaultOptions().orEmpty()) + options
        val resolvedDisplay = if (itemType?.iconOnly == true) Display.ICON_AND_TEXT else display
        return ItemConfig(
            id = id,
            type = type,
            section = section,
            whenActive = whenActive,
            display = resolvedDisplay,
            options = merged,
            area = targetArea,
        )
    }

    /** Short human-readable tags describing the non-default configuration (for preview cards). */
    fun detailChips(areaLabel: (Position) -> String): List<String> = buildList {
        options["label"]?.takeIf { it.isNotBlank() }?.let { add(it) }
        options["text"]?.takeIf { it.isNotBlank() }?.let { add(it) }
        options["zone"]?.takeIf { it.isNotBlank() }?.let { add(it.substringAfter('/').replace('_', ' ')) }
        options["at"]?.takeIf { it.isNotBlank() }?.let { add(it) }
        options["every"]?.let { add("${it} min") }
        options["minutes"]?.let { add(if (it == "0") "Until off" else "${it} min") }
        options["unit"]?.let { if (it == "c") add("°C") else if (it == "f") add("°F") }
        options["where"]?.let { if (it == "here") add("My location") }
        options["slider"]?.let { if (it == "true") add("Slider") }
        options["line"]?.let { if (it == "true") add("Divider") }
        area?.let { add(areaLabel(it)) }
        if (whenActive) add("When active") else if (section == Section.HIDDEN) add("Hidden")
        when (display) {
            Display.ICON -> add("Icon only")
            Display.TEXT -> add("Text only")
            Display.ICON_AND_TEXT -> Unit
        }
    }
}

/**
 * The validated output of an on-device Gemini Nano query:
 * - [matches]: ordered list of matching [ItemType.type] ids for natural-language search.
 * - [create]: 0 or more configured items to offer for one-tap creation.
 */
data class NanoResult(
    val matches: List<String> = emptyList(),
    val create: List<NanoItemSpec> = emptyList(),
) {
    val isEmpty: Boolean get() = matches.isEmpty() && create.isEmpty()
}

/**
 * Pure prompt builder and defensive JSON parser/validator for on-device Gemini Nano.
 * Keeps all model output strictly inside BentoBar's known item types and safe option bounds.
 */
object NanoRules {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val dateTimeFmt = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
    private val validZones: Set<String> by lazy { ZoneId.getAvailableZoneIds() }
    private val validTextIcons: Set<String> by lazy { TextItem.iconChoices.map { it.first }.filter { it != "none" }.toSet() }
    private val allowedCaffeineMinutes = setOf("30", "60", "120")

    /** Maximum number of items created from a single natural-language request. */
    const val MAX_CREATE = 5

    /** Maximum number of search matches returned. */
    const val MAX_MATCHES = 8

    /**
     * Builds a compact prompt for Gemini Nano containing the item catalog, current local time,
     * and the exact JSON schema to return.
     */
    fun prompt(
        query: String,
        catalog: List<NanoCatalogEntry>,
        now: LocalDateTime = LocalDateTime.now(),
    ): String = buildString {
        appendLine("BentoBar status bar assistant. Now: ${now.format(dateTimeFmt)}.")
        append("Types: ")
        appendLine(catalog.joinToString(", ") { "${it.type}(${it.name})" })
        appendLine("Options: countdown{label,at:YYYY-MM-DD HH:mm}, clock{zone:IANA}, text{text,icon,link}, timer{label}, caffeine{minutes:30|60|120}, spacer{width:4..48,line}, weather{unit:c|f,label,where:here}, sound{slider:true}, focus{minutes}, breaks{every,rest}.")
        appendLine("Return ONLY valid JSON: {\"matches\":[type_ids],\"create\":[{\"type\":id,\"area\":\"left|middle|right\",\"display\":\"icon_and_text|icon|text\",\"whenActive\":bool,\"options\":{}}]}.")
        appendLine("Example 1: User: keep screen awake -> {\"matches\":[\"caffeine\",\"displays\"],\"create\":[]}")
        appendLine("Example 2: User: add countdown to Christmas on left -> {\"matches\":[\"countdown\"],\"create\":[{\"type\":\"countdown\",\"area\":\"left\",\"options\":{\"label\":\"Christmas\",\"at\":\"${now.year}-12-25 00:00\"}}]}")
        appendLine("Example 3: User: put Tokyo clock in middle -> {\"matches\":[\"clock\"],\"create\":[{\"type\":\"clock\",\"area\":\"middle\",\"options\":{\"zone\":\"Asia/Tokyo\"}}]}")
        append("User: ")
        append(query.trim())
        append(" -> ")
    }

    /** Ultra-compact fallback prompt used if AICore reports REQUEST_TOO_LARGE on a device with a smaller context window. */
    fun minimalPrompt(
        query: String,
        catalog: List<NanoCatalogEntry>,
        now: LocalDateTime = LocalDateTime.now(),
    ): String = buildString {
        appendLine("Now: ${now.format(dateTimeFmt)}.")
        append("Types: ")
        appendLine(catalog.joinToString(",") { it.type })
        appendLine("Return ONLY JSON: {\"matches\":[ids],\"create\":[{\"type\":id,\"area\":\"left|middle|right\",\"options\":{}}]}.")
        append("User: ")
        append(query.trim())
        append(" -> ")
    }

    /** Multi-word local keyword matcher so natural-language sentences still match relevant items while typing. */
    fun quickMatchTypes(query: String, catalog: List<NanoCatalogEntry>, limit: Int = 6): List<String> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val stop = setOf("a", "an", "the", "to", "in", "on", "of", "for", "my", "me", "and", "or", "add", "put", "show", "create", "set", "make", "bar", "item", "with")
        val tokens = q.split(Regex("[^a-z0-9]+")).filter { it.length >= 2 && it !in stop }
        return catalog.mapNotNull { entry ->
            val hay = "${entry.type} ${entry.name} ${entry.blurb}".lowercase()
            val score = when {
                entry.name.lowercase().contains(q) || entry.type == q -> 100
                hay.contains(q) -> 60
                tokens.isNotEmpty() -> tokens.count { hay.contains(it) } * 20
                else -> 0
            }
            if (score > 0) entry.type to score else null
        }.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    /**
     * Parses raw model text into a validated [NanoResult].
     * Never throws; invalid JSON, unknown types, or out-of-range options are safely ignored.
     */
    fun parse(
        raw: String,
        lookup: (String) -> ItemType? = Items::of,
    ): NanoResult {
        val jsonText = extractJsonObject(raw) ?: return NanoResult()
        val root = runCatching { json.parseToJsonElement(jsonText) as? JsonObject }.getOrNull()
            ?: runCatching { json.parseToJsonElement(repairBrackets(jsonText)) as? JsonObject }.getOrNull()
            ?: return NanoResult()

        val matches = (root["matches"] as? JsonArray)
            .orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() }
            .filter { lookup(it) != null }
            .distinct()
            .take(MAX_MATCHES)

        val create = (root["create"] as? JsonArray)
            .orEmpty()
            .mapNotNull { parseItemSpec(it as? JsonObject, lookup) }
            .take(MAX_CREATE)

        // Ensure every created item's type is also reflected in matches if matches was empty.
        val finalMatches = if (matches.isNotEmpty()) matches else create.map { it.type }.distinct()
        return NanoResult(matches = finalMatches, create = create)
    }

    /** Extracts the first balanced JSON object from [raw], tolerating markdown fences, prose, or trailing examples. */
    internal fun extractJsonObject(raw: String): String? {
        val stripped = raw.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .trim()
        val start = stripped.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until stripped.length) {
            val ch = stripped[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return stripped.substring(start, i + 1)
                    }
                }
            }
        }
        return null
    }

    /**
     * Repairs minor bracket-matching slips from small on-device models (e.g. `}}}` instead of `}}]}`
     * where a closing `]` for `"create":[...]` was omitted before the outer `}`).
     */
    internal fun repairBrackets(s: String): String {
        val out = StringBuilder(s.length + 4)
        val stack = ArrayList<Char>()
        var inString = false
        var escaped = false
        for (ch in s) {
            if (inString) {
                out.append(ch)
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
                continue
            }
            when (ch) {
                '"' -> { inString = true; out.append(ch) }
                '{' -> { stack.add('}'); out.append(ch) }
                '[' -> { stack.add(']'); out.append(ch) }
                '}', ']' -> {
                    while (stack.isNotEmpty() && stack.last() != ch) {
                        out.append(stack.removeAt(stack.lastIndex))
                    }
                    if (stack.isNotEmpty()) {
                        stack.removeAt(stack.lastIndex)
                        out.append(ch)
                    }
                }
                else -> out.append(ch)
            }
        }
        while (stack.isNotEmpty()) out.append(stack.removeAt(stack.lastIndex))
        return out.toString()
    }

    private fun parseItemSpec(obj: JsonObject?, lookup: (String) -> ItemType?): NanoItemSpec? {
        obj ?: return null
        val typeId = (obj["type"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() ?: return null
        val itemType = lookup(typeId) ?: return null

        val area = parseArea((obj["area"] as? JsonPrimitive)?.contentOrNull)
        val display = if (itemType.iconOnly) Display.ICON_AND_TEXT else parseDisplay((obj["display"] as? JsonPrimitive)?.contentOrNull)

        val requestedWhenActive = (obj["whenActive"] as? JsonPrimitive)?.booleanOrNull == true
        val requestedHidden = (obj["hidden"] as? JsonPrimitive)?.booleanOrNull == true
        val whenActive = when {
            requestedWhenActive && itemType.canBeActive -> true
            !requestedWhenActive && !requestedHidden && itemType.addsWhenActive -> true
            else -> false
        }
        val section = if (whenActive || requestedHidden) Section.HIDDEN else Section.SHOWN

        val rawOptions = (obj["options"] as? JsonObject)?.mapValues { (_, v) ->
            when (v) {
                is JsonPrimitive -> v.contentOrNull.orEmpty()
                else -> ""
            }
        }.orEmpty()
        val options = sanitizeOptions(typeId, rawOptions)

        return NanoItemSpec(
            type = typeId,
            area = area,
            section = section,
            whenActive = whenActive,
            display = display,
            options = options,
        )
    }

    internal fun parseArea(raw: String?): Position? = when (raw?.trim()?.lowercase()) {
        "left", "l" -> Position.LEFT
        "middle", "center", "centre", "m", "c" -> Position.CENTER
        "right", "r" -> Position.RIGHT
        else -> null
    }

    internal fun parseDisplay(raw: String?): Display = when (raw?.trim()?.lowercase()) {
        "icon", "icon_only", "icononly" -> Display.ICON
        "text", "text_only", "textonly" -> Display.TEXT
        else -> Display.ICON_AND_TEXT
    }

    internal fun sanitizeOptions(type: String, raw: Map<String, String>): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        fun clean(key: String, maxLen: Int): String? =
            raw[key]?.replace('\n', ' ')?.replace('\r', ' ')?.trim()?.take(maxLen)?.ifEmpty { null }
        fun boolStr(key: String): String? = when (raw[key]?.trim()?.lowercase()) {
            "true", "1", "yes" -> "true"
            "false", "0", "no" -> "false"
            else -> null
        }

        when (type) {
            "countdown" -> {
                clean("label", 16)?.let { out["label"] = it }
                raw["at"]?.trim()?.let { at ->
                    val normalized = if (at.length == 10 && at[4] == '-' && at[7] == '-') "$at 00:00" else at
                    if (CountdownItem.parse(normalized) != null) out["at"] = normalized
                }
            }
            "clock" -> {
                raw["zone"]?.trim()?.let { z ->
                    if (z in validZones) out["zone"] = z
                }
            }
            "text" -> {
                clean("text", 40)?.let { out["text"] = it }
                raw["icon"]?.trim()?.lowercase()?.let { if (it in validTextIcons) out["icon"] = it }
                raw["link"]?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let { out["link"] = it }
            }
            "timer" -> {
                clean("label", 30)?.let { out["label"] = it }
            }
            "caffeine" -> {
                raw["minutes"]?.trim()?.let { if (it in allowedCaffeineMinutes) out["minutes"] = it }
            }
            "spacer" -> {
                raw["width"]?.trim()?.toIntOrNull()?.let { out["width"] = it.coerceIn(SPACER_DP).toString() }
                boolStr("line")?.let { out["line"] = it }
            }
            "calendar" -> {
                boolStr("weeks")?.let { out["weeks"] = it }
            }
            "weather" -> {
                raw["unit"]?.trim()?.lowercase()?.let { if (it in setOf("c", "f", "system")) out["unit"] = it }
                clean("label", 16)?.let { out["label"] = it }
                if (raw["where"]?.trim()?.lowercase() == "here") out["where"] = "here"
            }
            "air" -> {
                raw["scale"]?.trim()?.lowercase()?.let { if (it in setOf("us", "eu")) out["scale"] = it }
                raw["show"]?.trim()?.lowercase()?.let { if (it in setOf("aqi", "uv", "both")) out["show"] = it }
            }
            "heat" -> {
                raw["show"]?.trim()?.lowercase()?.let { if (it in setOf("state", "temp")) out["show"] = it }
                raw["unit"]?.trim()?.lowercase()?.let { if (it in setOf("c", "f", "system")) out["unit"] = it }
            }
            "sound" -> {
                boolStr("slider")?.let { out["slider"] = it }
            }
            "displays" -> {
                raw["show"]?.trim()?.lowercase()?.let { if (it in setOf("res_hz", "res", "hz")) out["show"] = it }
                boolStr("awake")?.let { out["awake"] = it }
            }
            "focus" -> {
                raw["minutes"]?.trim()?.toIntOrNull()?.takeIf { it in 0..480 }?.let { out["minutes"] = it.toString() }
            }
            "breaks" -> {
                raw["every"]?.trim()?.toIntOrNull()?.let { out["every"] = it.coerceIn(20, 120).toString() }
                raw["rest"]?.trim()?.toIntOrNull()?.let { out["rest"] = it.coerceIn(1, 15).toString() }
            }
            "tools" -> {
                boolStr("system")?.let { out["system"] = it }
                boolStr("settings")?.let { out["settings"] = it }
            }
        }
        return out
    }
}
