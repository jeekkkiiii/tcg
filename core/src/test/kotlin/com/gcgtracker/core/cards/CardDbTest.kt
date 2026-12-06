package com.gcgtracker.core.cards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CardDbTest {
    private val db = CardDb(
        listOf(
            CardDef("GD01-020", "Char's Zaku II", CardKind.UNIT, 3, 3, "GD01"),
            CardDef("GD01-010", "Zaku II", CardKind.UNIT, 2, 2, "GD01"),
            CardDef("GD01-001", "Gundam", CardKind.UNIT, 3, 4, "GD01"),
            CardDef("GD01-100", "Amuro Ray", CardKind.PILOT, 1, 2, "GD01"),
            CardDef("EXB-001", "EX Base", CardKind.EX_BASE, 0, 3, "EXB"),
        ),
    )

    @Test fun nameSubstringCaseInsensitive() =
        assertEquals(listOf("Zaku II", "Char's Zaku II"), db.search("zaku", CardKinds.TABLE).map { it.name })

    @Test fun punctuationIgnored() =
        assertEquals("Char's Zaku II", db.search("chars zaku", CardKinds.TABLE).first().name)

    @Test fun idPrefix() = assertEquals("GD01-001", db.search("gd01-001", CardKinds.TABLE).single().id)

    @Test fun kindFilter() = assertTrue(db.search("amuro", CardKinds.TABLE).isEmpty())

    @Test fun emptyQueryReturnsNothing() = assertTrue(db.search("  ", CardKinds.TABLE).isEmpty())

    @Test fun bundledLoads() {
        val b = CardDb.loadBundled()
        assertEquals(3, b.search("ex base", setOf(CardKind.EX_BASE)).first().hp)
    }

    @Test fun duplicatesCollapsed() {
        val b = CardDb.loadBundled()
        assertEquals(1, b.search("ex base", setOf(CardKind.EX_BASE)).size)
    }

    private val extra = CardDb(
        listOf(
            CardDef("GD01-011", "Zaku \u2161", CardKind.UNIT, 2, 2, "GD01"),
            CardDef("ST01-005", "Red Gundam(0085)", CardKind.UNIT, 2, 2, "ST01"),
            CardDef("ST01-006", "Z/Gundam", CardKind.UNIT, 2, 2, "ST01"),
            CardDef("ST01-007", "Gundam Mk-\u2162", CardKind.UNIT, 2, 2, "ST01"),
        ),
    )

    @Test fun romanNumeralGlyphsMatchAscii() {
        assertEquals("Zaku \u2161", extra.search("zaku ii", CardKinds.TABLE).single().name)
        assertEquals("ST01-007", extra.search("mk-iii", CardKinds.TABLE).single().id)
    }

    @Test fun bundledRomanNumeralSearch() {
        val r = CardDb.loadBundled().search("zaku ii", CardKinds.TABLE)
        assertTrue(r.any { "Zaku" in it.name && "\u2161" in it.name })
    }

    @Test fun nonAlphanumericQueryReturnsNothing() = assertTrue(extra.search("-", CardKinds.TABLE).isEmpty())

    @Test fun nonPositiveLimitReturnsNothing() {
        assertTrue(db.search("zaku", CardKinds.TABLE, 0).isEmpty())
        assertTrue(db.search("zaku", CardKinds.TABLE, -1).isEmpty())
    }

    @Test fun punctuationBecomesSpace() {
        assertEquals("ST01-005", extra.search("red gundam 0085", CardKinds.TABLE).single().id)
        assertEquals("ST01-006", extra.search("z gundam", CardKinds.TABLE).first().id)
    }
}
