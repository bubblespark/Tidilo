package me.bubblespark.tidilo.ui.screens.library

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class DetailSeedTest {
    private fun item(id: String) = BookmarkItem(id, "Title $id", "https://example.com/$id", "", Tag.createEmpty())

    @Test fun takeReturnsTheSeedForItsIdOnce() {
        val seed = DetailSeed()
        val a = item("a")
        seed.put(a)
        assertSame(a, seed.take("a"))
        assertNull(seed.take("a"))
    }

    @Test fun takeForAnotherIdReturnsNothingAndClearsTheSlot() {
        val seed = DetailSeed()
        seed.put(item("a"))
        assertNull(seed.take("b"))
        assertNull(seed.take("a"))
    }

    @Test fun theLastPutWins() {
        val seed = DetailSeed()
        val b = item("b")
        seed.put(item("a"))
        seed.put(b)
        assertSame(b, seed.take("b"))
    }
}
