package com.meridian11.books.bentobar.data

import com.meridian11.books.bentobar.items.Items
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** Pure unit tests for on-device Gemini Nano prompt building, JSON extraction, and defensive validation. */
class NanoRulesTest {
    private val sampleCatalog = listOf(
        NanoCatalogEntry("caffeine", "Keep awake", "Keep the screen from sleeping", canBeActive = true, iconOnly = false),
        NanoCatalogEntry("countdown", "Countdown", "Time left until a date", canBeActive = true, iconOnly = false),
        NanoCatalogEntry("clock", "Clock", "The time in another city", canBeActive = true, iconOnly = false),
        NanoCatalogEntry("text", "Text", "A short label or link", canBeActive = false, iconOnly = false),
        NanoCatalogEntry("spacer", "Spacer", "A gap or divider", canBeActive = false, iconOnly = true),
        NanoCatalogEntry("breaks", "Break reminder", "Reminds you to take a break", canBeActive = true, iconOnly = false),
    )

    @Test fun promptIncludesCatalogTimeAndQuery() {
        val now = LocalDateTime.of(2026, 11, 28, 21, 30)
        val p = NanoRules.prompt("add a countdown to Christmas on the left", sampleCatalog, now)
        assertTrue(p.contains("2026-11-28 21:30"))
        assertTrue(p.contains("caffeine(Keep awake)"))
        assertTrue(p.contains("User: add a countdown to Christmas on the left"))
    }

    @Test fun parsesNaturalLanguageSearchMatches() {
        val raw = """{"matches":["caffeine","displays","unknown_type","caffeine"],"create":[]}"""
        val res = NanoRules.parse(raw)
        assertEquals(listOf("caffeine", "displays"), res.matches)
        assertTrue(res.create.isEmpty())
    }

    @Test fun parsesMarkdownFencedJsonWithProse() {
        val raw = """
            Sure, here is the JSON:
            ```json
            {
              "matches": ["countdown"],
              "create": [
                {
                  "type": "countdown",
                  "area": "left",
                  "display": "icon_and_text",
                  "whenActive": false,
                  "options": { "label": "Christmas", "at": "2026-12-25 00:00" }
                }
              ]
            }
            ```
        """.trimIndent()
        val res = NanoRules.parse(raw)
        assertEquals(listOf("countdown"), res.matches)
        assertEquals(1, res.create.size)
        val spec = res.create.single()
        assertEquals("countdown", spec.type)
        assertEquals(Position.LEFT, spec.area)
        assertEquals(Section.SHOWN, spec.section)
        assertFalse(spec.whenActive)
        assertEquals("Christmas", spec.options["label"])
        assertEquals("2026-12-25 00:00", spec.options["at"])
    }

    @Test fun normalizesDateOnlyCountdownAndRejectsInvalidDates() {
        val ok = NanoRules.parse("""{"create":[{"type":"countdown","options":{"label":"New Year","at":"2027-01-01"}}]}""")
        assertEquals("2027-01-01 00:00", ok.create.single().options["at"])

        val bad = NanoRules.parse("""{"create":[{"type":"countdown","options":{"label":"Bad","at":"2026-02-30 12:00"}}]}""")
        assertNull(bad.create.single().options["at"])
        assertEquals("Bad", bad.create.single().options["label"])
    }

    @Test fun validatesClockZonesAndMultipleItems() {
        val raw = """
            {
              "matches": [],
              "create": [
                {"type":"clock","area":"middle","options":{"zone":"Asia/Tokyo"}},
                {"type":"clock","area":"middle","options":{"zone":"Mars/Olympus"}},
                {"type":"clock","area":"right","display":"text","options":{"zone":"America/New_York"}}
              ]
            }
        """.trimIndent()
        val res = NanoRules.parse(raw)
        assertEquals(listOf("clock"), res.matches)
        assertEquals(3, res.create.size)
        assertEquals("Asia/Tokyo", res.create[0].options["zone"])
        assertEquals(Position.CENTER, res.create[0].area)
        assertNull("invalid IANA zone is dropped", res.create[1].options["zone"])
        assertEquals("America/New_York", res.create[2].options["zone"])
        assertEquals(Display.TEXT, res.create[2].display)
    }

    @Test fun enforcesWhenActiveOnlyForTypesThatSupportIt() {
        // calendar cannot be active; battery can be active
        val raw = """
            {
              "create": [
                {"type":"calendar","whenActive":true},
                {"type":"battery","whenActive":true}
              ]
            }
        """.trimIndent()
        val res = NanoRules.parse(raw)
        assertEquals(2, res.create.size)
        assertFalse(res.create[0].whenActive)
        assertEquals(Section.SHOWN, res.create[0].section)
        assertTrue(res.create[1].whenActive)
        assertEquals(Section.HIDDEN, res.create[1].section)
    }

    @Test fun clampsSpacerWidthAndBreaksIntervalsAndValidatesTextIcon() {
        val raw = """
            {
              "create": [
                {"type":"spacer","display":"text","options":{"width":"999","line":"true"}},
                {"type":"breaks","options":{"every":"5","rest":"99"}},
                {"type":"text","options":{"text":"Focus","icon":"rocket","link":"javascript:alert(1)"}}
              ]
            }
        """.trimIndent()
        val res = NanoRules.parse(raw)
        assertEquals(3, res.create.size)
        // Spacer is iconOnly -> display forced to ICON_AND_TEXT, width clamped to SPACER_DP.last
        assertEquals(Display.ICON_AND_TEXT, res.create[0].display)
        assertEquals(SPACER_DP.last.toString(), res.create[0].options["width"])
        assertEquals("true", res.create[0].options["line"])
        // Breaks clamped to 20..120 and 1..15
        assertEquals("20", res.create[1].options["every"])
        assertEquals("15", res.create[1].options["rest"])
        // Text keeps safe icon and drops non-http(s) link
        assertEquals("Focus", res.create[2].options["text"])
        assertEquals("rocket", res.create[2].options["icon"])
        assertNull(res.create[2].options["link"])
    }

    @Test fun invalidJsonReturnsEmptyResultWithoutThrowing() {
        assertTrue(NanoRules.parse("not json at all").isEmpty)
        assertTrue(NanoRules.parse("{broken").isEmpty)
        assertTrue(NanoRules.parse("").isEmpty)
    }

    @Test fun extractsFirstBalancedObjectWhenModelAppendsExtraExamples() {
        val raw = """{"matches":["countdown"],"create":[{"type":"countdown","options":{"label":"Christmas","at":"2026-12-25 00:00"}}]}
Example 4: User: weather -> {"matches":["weather"],"create":[]}"""
        val res = NanoRules.parse(raw)
        assertEquals(listOf("countdown"), res.matches)
        assertEquals(1, res.create.size)
        assertEquals("Christmas", res.create.single().options["label"])
    }

    @Test fun repairsMissingClosingArrayBracketFromOnDeviceModel() {
        // Real output observed from on-device Gemini Nano: omitted `]` before final `}`.
        val raw = """{"matches":["countdown"],"create":[{"type":"countdown","area":"center","options":{"label":"Christmas"}}}"""
        val res = NanoRules.parse(raw)
        assertEquals(listOf("countdown"), res.matches)
        assertEquals(1, res.create.size)
        assertEquals("countdown", res.create.single().type)
        assertEquals(Position.CENTER, res.create.single().area)
        assertEquals("Christmas", res.create.single().options["label"])
    }

    @Test fun toItemConfigMergesDefaultsAndResolvesArea() {
        val spec = NanoItemSpec(
            type = "countdown",
            area = Position.LEFT,
            section = Section.SHOWN,
            whenActive = false,
            display = Display.ICON_AND_TEXT,
            options = mapOf("label" to "Trip", "at" to "2026-12-20 09:00"),
        )
        val cfg = spec.toItemConfig("id1", Position.LEFT)
        assertEquals("id1", cfg.id)
        assertEquals("countdown", cfg.type)
        assertEquals(Position.LEFT, cfg.area)
        assertEquals("Trip", cfg.options["label"])
        assertEquals("2026-12-20 09:00", cfg.options["at"])
        assertTrue(Items.of(cfg.type) != null)
    }
}
