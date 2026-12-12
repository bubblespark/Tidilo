package me.bubblespark.tidilo.data

import java.text.Normalizer
import me.bubblespark.tidilo.data.db.bookmarkSearchKey

/** Produces entity identity while preserving meaningful punctuation such as '+' and '#'. */
fun entitySkeletonKey(value: String): String =
    bookmarkSearchKey(Normalizer.normalize(value, Normalizer.Form.NFKC))
        .filterNot(::isSkeletonIgnored)

/** Characters that never distinguish two entities. */
internal fun isSkeletonIgnored(char: Char): Boolean = char.isWhitespace() || char == '.' || char == '_' || char == '-'
