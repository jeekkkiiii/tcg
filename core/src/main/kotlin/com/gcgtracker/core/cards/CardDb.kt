package com.gcgtracker.core.cards

import java.text.Normalizer
import kotlinx.serialization.json.Json

class CardDb(cards: List<CardDef>) {
    private class Entry(val card: CardDef) {
        val name = normalize(card.name)
        val id = normalize(card.id)
    }

    private val entries = cards.map { Entry(it) }
    private val byId = cards.associateBy { it.id }

    fun byId(id: String): CardDef? = byId[id]

    /**
     * Finds cards whose name or id contains every query word. Results with identical
     * (name, kind, ap, hp, pilotName) are collapsed to the lowest id before [limit] applies.
     */
    fun search(query: String, kinds: Set<CardKind>, limit: Int = 20): List<CardDef> {
        if (limit <= 0) return emptyList()
        val q = normalize(query)
        if (q.none { it.isLetterOrDigit() }) return emptyList()
        val words = q.split(' ')
        val scored = entries.asSequence()
            .filter { it.card.kind in kinds }
            .mapNotNull { e ->
                val card = e.card
                val name = e.name
                val id = e.id
                if (words.any { !name.contains(it) && !id.contains(it) }) return@mapNotNull null
                val rank = when {
                    name.startsWith(q) || id.startsWith(q) -> 0
                    name.split(' ').any { it.startsWith(words.first()) } -> 1
                    else -> 2
                }
                card to rank
            }
            .toList()
        val order = compareBy<Pair<CardDef, Int>>({ it.second }, { it.first.name.length }, { it.first.id })
        val collapsed = scored
            .sortedBy { it.first.id }
            .distinctBy { with(it.first) { listOf(name, kind, ap, hp, pilotName) } }
        return collapsed.sortedWith(order).take(limit).map { it.first }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun fromJson(json: String): CardDb =
            CardDb(this.json.decodeFromString<List<CardDef>>(json))

        fun loadBundled(): CardDb {
            val stream = CardDb::class.java.getResourceAsStream("/cards_en.json")
                ?: error("cards_en.json not found on classpath")
            return fromJson(stream.use { it.readBytes().toString(Charsets.UTF_8) })
        }

        private val APOSTROPHES = Regex("['\u2018\u2019`]")
        private val COMBINING_MARKS = Regex("\\p{M}+")
        private val NON_KEPT = Regex("[^a-z0-9 -]")
        private val SPACES = Regex(" +")

        /** NFKD folds Roman numeral glyphs (U+2160 series) to ASCII and splits off accents. */
        private fun normalize(s: String): String =
            Normalizer.normalize(s, Normalizer.Form.NFKD).lowercase()
                .replace(APOSTROPHES, "")
                .replace(COMBINING_MARKS, "")
                .replace(NON_KEPT, " ")
                .replace(SPACES, " ")
                .trim()
    }
}
