package me.bubblespark.tidilo.data.keywordmodel

/** Off until [prepare] was called, like the real one before the state of the model was read. */
internal class FakeKeywordTagging(isOn: Boolean = true) : KeywordTagging {
    private var prepared = false
    override var isOn: Boolean = isOn
        get() = field && prepared
    override suspend fun prepare() { prepared = true }
}
