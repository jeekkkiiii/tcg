package com.gcgtracker.core.cards

import kotlinx.serialization.json.Json

class CardDb(cards: List<CardDef>) {
    private val all = cards
    private val byId = cards.associateBy { it.id }

    fun byId(id: String): CardDef? = byId[id]

    /**
     * Finds cards whose name or id contains every query word. Results with identical
     * (name, kind, ap, hp, pilotName) are collapsed to the lowest id before [limit] applies.
     */
    fun search(query: String, kinds: Set<CardKind>, limit: Int = 20): List<CardDef> {
        val q = normalize(query)
        if (q.isEmpty()) return emptyList()
        val words = q.split(' ')
        val scored = all.asSequence()
            .filter { it.kind in kinds }
            .mapNotNull { card ->
                val name = normalize(card.name)
                val id = normalize(card.id)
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

        private fun normalize(s: String): String =
            s.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == ' ' || it == '-' }
                .replace(Regex(" +"), " ").trim()
    }
}
