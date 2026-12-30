package me.bubblespark.tidilo.data.keywordmodel

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** Shows [cards] and records what a screen asks for. */
internal class FakeKeywordRuns : KeywordRuns {
    val cards = KeywordRunPlace.entries.associateWith { MutableStateFlow<KeywordRunCard?>(null) }
    val calls = mutableListOf<String>()
    override fun card(place: KeywordRunPlace): Flow<KeywordRunCard?> = cards.getValue(place)
    override suspend fun start() { calls += "start" }
    override suspend fun stop() { calls += "stop" }
    override suspend fun close(card: KeywordRunCard) { calls += "close $card" }
}
