package me.bubblespark.tidilo.data.keywordmodel

import me.bubblespark.tidilo.data.EntityTagPolicy
import me.bubblespark.tidilo.data.ModelName
import me.bubblespark.tidilo.data.entitySkeletonKey

// The rules were measured, docs/keyword_model.md §1, and corrected afterwards without a change in the measured result.
// Another change needs a new measurement, also one of a word or a sign in a pattern. In the patterns, \s, \d, \w, \b,
// and $ are avoided, because they find other characters on Android than on the JVM. Regex.matchAt is avoided too: on
// Android it throws near characters like "𠮷", which take two UTF-16 units.

/** From this raw score on, a weak word is a name. */
private const val SURE_SCORE = 0.995

private const val LETTER = "[A-Za-z0-9_]"
private const val WORD_END = "(?!$LETTER)"

private val REST_OF_NUMBER = Regex("""^(?:[0-9]+(?:\.[0-9]+)*|(?:\.[0-9]+)+)""")
private val NUMBER_SIGN = Regex("^#[0-9]")
private val UNIT = Regex("^[$WHITE]?(?:事業部|事業本部|本部|部門|開発部|Department|Division|チーム)")

/** Without 本部, unlike [UNIT]: real authorities and headquarters end in it. */
private val UNIT_NAME = Regex("""[$WHITE](?:Department|Division|Dept\.?)\z|(?:部門|事業部|事業本部|開発部|チーム)\z""")

private val QUOTED = Regex("[「『]([^「」『』]+)[」』]")
private val OPEN_BRACKET = Regex("""[(（][^)）]*\z""")
private val REST_OF_BRACKET = Regex("""^[^()（）\n]*[)）]""")
private val OPEN_QUOTE = Regex("""[「『][^」』]*\z""")

/** Without a full stop directly before a Latin letter: ".NET". */
private val SIGNS_IN_FRONT = Regex("""^(?:(?!\.[A-Za-z])[$WHITE,.:;・、。"“”'‘’!?！？\-–—|/&+])+""")
private val SIGNS_AT_END = Regex("""[$WHITE,:;・、。"“”'‘’\-–—|/&]+\z""")
private val SMALL_WORDS_AT_END = Regex("""(?:[$WHITE](?:and|or|for|with|on|in|at|from|to|of|by|is|the|a|&))+\z""", RegexOption.IGNORE_CASE)
private val SMALL_WORD_IN_FRONT = Regex("^(?:and|or|with|for|on|in|from|to|by)[$WHITE]+")
private val OPEN_BRACKET_WITH_SPACE = Regex("""[$WHITE]*[(（][^)）]*\z""")
private val CLOSING_BRACKETS_AT_END = Regex("""[)）]+\z""")

private val COUNTRY_IN_FRONT = Regex("^[米英独仏中韓](?=[A-Zァ-ヶ])")
private val LIST = Regex(""", | ?[、，] ?| vs\.? | \| """)
private val PAIR_WITH_TO = Regex("[^と]*[A-Za-zァ-ヶー0-9]と[A-Zァ-ヶ][^と]*")
private val WORDS_WITH_SLASH = Regex("[A-Za-z]{2,}(?:/[A-Za-z]{2,})+")
private val STAYS_WHOLE = Regex("CI/CD|TCP/IP|HTTP/$LETTER+|UI/UX|AC/DC", RegexOption.IGNORE_CASE)
private val LATIN_WITH_DOT = Regex("[A-Za-z][A-Za-z0-9_.]*(?:・[A-Za-z][A-Za-z0-9_.]*)+")
private val PLUS_OR_SLASH = Regex(" [+/] ")

private val NOT_ENGLISH = Regex("""[^\x00-\x7f’‘“”–—é]""")
private val SHORT_JAPANESE = Regex("[ぁ-ん一-龥]{1,2}")
private val TIER = Regex("""(?:Free|Pro|Max|Ultra|Team|Enterprise|Plus|Mini|Lite|Nano|Air|Standard|Premium)|(?:Beta|Version|Ver\.?|Alpha|RC) ?[0-9.]+""",
    RegexOption.IGNORE_CASE)
private val NUMBER_OR_PRICE = Regex("[0-9.,%$¥€]+")

/** Not where a counter begins another word: 本体, 人気, 日本語. */
private val COUNTER = Regex("""^(?:周年|周(?![辺波囲])|年(?![末始内齢賀])|月(?![額刊曜])|日(?![本常])|時(?![代短計])|""" +
    """分(?![解析割野離類散岐])|秒(?!速)|週(?![末刊])|歳(?!末)|才(?!能)|人(?![気間物材工類生事])|""" +
    """名(?![作前称門言刺])|本(?![体日格当社気編]|大会)|台(?![湾風])|個(?![人別性室])|枚|冊(?!子)|""" +
    """回(?![復転路線避答収])|度|円(?![安高形滑])|万(?![能博全])|億|千(?!葉)|百(?![貨科])|割(?![安高合])|""" +
    """倍(?![率速])|作(?![成業者り曲戦家製])|話(?!題)|巻|章|選(?![手抜択挙考定び])|点(?!検)|社(?![長員内会外名])|""" +
    """件(?!名)|種(?!別)|つ(?![いくなけかき])|コマ(?!ンド)|%|％|""" +
    """(?:years?|months?|weeks?|days?|hours?|minutes?|times|percent|million|billion|ways|tips|things|reasons)$WORD_END)""", RegexOption.IGNORE_CASE)
private val HYPHEN_AND_UNIT = Regex("""^-(?:inch|in|foot|feet|ounce|pound|year|month|week|day|hour|minute|""" +
    """second|piece|pack|page|step|part|way|star|person|player)$WORD_END""", RegexOption.IGNORE_CASE)
private val NUMBER_AT_END = Regex("""[$WHITE]*[0-9]+(?:[.,][0-9]+)*\z""")

private class Span(val start: Int, val end: Int, val score: Double) {
    val length get() = end - start
    fun of(text: String) = text.substring(start, end)
}

/**
 * All names in [text], which is the title and description that the model read, joined by a line break. A name has the
 * percentage of the strongest mark it comes from, also below the lowest limit. Two forms of one name are both in it.
 *
 * The marks are worked through from the highest score down, each time with all marks from that score on, so that a
 * quoted title can become one name. A name that was found stays, and a weaker one that changes it is left out.
 */
internal fun KeywordModel.names(text: String, marks: List<KeywordMark>): List<ModelName> {
    val spans = repaired(text, marks)
    // Only the first one, as measured: a description can hold more line breaks.
    val body = text.replaceFirst("\n", " ")
    val found = LinkedHashMap<String, ModelName>()
    for (level in spans.map { it.score }.distinct().sortedDescending()) {
        val scores = LinkedHashMap<String, Double>()
        for (whole in withQuotedTitles(text, spans.filter { it.score >= level })) {
            val span = withoutHalfQuote(text, withClosedBracket(text, whole))
            if (span.length < 2 || isTorn(text, span)) continue
            val isQuoted = text.getOrNull(span.start - 1).let { it == '「' || it == '『' }
            for (name in if (isQuoted) listOf(span.of(text).trimWhite()) else split(span.of(text))) {
                scores[name] = maxOf(scores[name] ?: 0.0, span.score)
            }
        }
        val now = LinkedHashMap<String, String>()
        for ((name, score) in scores) {
            if (isWeak(name, score) || !isAllowed(name)) continue
            val short = withoutCount(name, body)
            val key = entitySkeletonKey(short)
            // Once more, because "Beta 2" can become "Beta".
            if (key.isNotEmpty() && isAllowed(short)) now.putIfAbsent(key, short)
        }
        val changed = found.keys.filter { it !in now }
        for ((key, name) in now) {
            if (key !in found && changed.none { key in it || it in key }) found[key] = ModelName(name, percentage(level))
        }
    }
    return found.values.toList()
}

/** Repairs marks that were cut and drops those that cannot be repaired. */
private fun repaired(text: String, marks: List<KeywordMark>): List<Span> {
    val joined = mutableListOf<Span>()
    for (mark in marks.sortedBy { it.start }) {
        var start = mark.start
        while (mark.end - start > 2 && text[start] == 'の') start++
        val last = joined.lastOrNull()
        // "みどりの" and "VPS"
        if (last != null && last.end == start && text[start - 1] == 'の') {
            joined[joined.lastIndex] = Span(last.start, mark.end, minOf(last.score, mark.score))
        } else {
            joined += Span(start, mark.end, mark.score)
        }
    }
    val spans = joined.map { span ->
        var end = span.end
        if (text[end - 1] in '0'..'9') end += REST_OF_NUMBER.find(text.substring(end))?.value?.length ?: 0
        while (end - span.start > 2 && text[end - 1] == 'の') end--
        Span(span.start, end, span.score)
    }.filter { !endsInsideWord(text, it.end) && !NUMBER_SIGN.containsMatchIn(text.substring(it.end)) }
    fun isBeforeUnit(span: Span) = UNIT.containsMatchIn(text.substring(span.end))
    return spans.filter { span ->
        !isBeforeUnit(span) || spans.any { it !== span && it.of(text) == span.of(text) && !isBeforeUnit(it) }
    }
}

/** A capital behind a small letter begins a new word: "Acme" in "AcmeCloud". */
private fun endsInsideWord(text: String, end: Int): Boolean {
    val last = text[end - 1]
    val next = text.getOrNull(end) ?: return false
    return isEnglishLetter(last) && isEnglishLetter(next) && !(last in 'a'..'z' && next in 'A'..'Z')
}

private fun isEnglishLetter(char: Char) = char in 'a'..'z' || char in 'A'..'Z'

/** A title in 「」 or 『』 that is mostly marked is one name, with the highest score of its marks. */
private fun withQuotedTitles(text: String, spans: List<Span>): List<Span> {
    var result = spans
    for (match in QUOTED.findAll(text)) {
        val start = match.range.first + 1
        val end = match.range.last
        // Not {2,40} in the pattern, which counts an emoji as one.
        if (end - start !in 2..40) continue
        val inside = result.filter { it.start < end && it.end > start }
        if (inside.isEmpty() || inside.any { it.start < start - 1 || it.end > end + 1 }) continue
        if (inside.sumOf { it.length } >= 0.6 * (end - start) && (inside.size > 1 || inside[0].start <= start + 1)) {
            result = result - inside.toSet() + Span(start, end, inside.maxOf { it.score })
        }
    }
    return result.sortedBy { it.start }
}

/** "Foo（AB" gets its "-1）". */
private fun withClosedBracket(text: String, span: Span): Span {
    if (!OPEN_BRACKET.containsMatchIn(span.of(text))) return span
    val rest = REST_OF_BRACKET.find(text.substring(span.end))?.value?.takeIf { it.length <= 7 } ?: return span
    return Span(span.start, span.end + rest.length, span.score)
}

/** Keeps the side of a single 「 or 」 that belongs to the name. */
private fun withoutHalfQuote(text: String, span: Span): Span {
    val marked = span.of(text)
    OPEN_QUOTE.find(marked)?.let { return Span(span.start + it.range.first + 1, span.end, span.score) }
    val close = marked.indexOfAny(charArrayOf('」', '』'))
    return if (close > 0 && marked.take(close).none { it == '「' || it == '『' }) Span(span.start, span.start + close, span.score) else span
}

/** Starts inside a katakana word, or leaves one or two letters of it outside. */
private fun isTorn(text: String, span: Span): Boolean {
    if (span.start > 0 && isKatakana(text[span.start]) && isKatakana(text[span.start - 1])) return true
    if (!isKatakana(text[span.end - 1])) return false
    return text.drop(span.end).takeWhile(::isKatakana).length in 1..2
}

private fun isKatakana(char: Char) = char in 'ァ'..'ヺ' || char == 'ー'

/** One mark to its names. */
private fun split(marked: String): List<String> = LIST.split(marked.replaceFirst(COUNTRY_IN_FRONT, ""))
    .flatMap { part ->
        when {
            PAIR_WITH_TO.matches(part) -> part.split("と")
            WORDS_WITH_SLASH.matches(part) && !STAYS_WHOLE.matches(part) -> part.split("/")
            else -> listOf(part)
        }
    }
    .map(::withoutSignsAtEnds).filter { it.length > 1 }
    .flatMap { part ->
        val sides = PLUS_OR_SLASH.split(part)
        when {
            LATIN_WITH_DOT.matches(part) -> part.split("・")
            sides.all { it.length > 2 && it[0] in 'A'..'Z' } -> sides
            else -> listOf(part)
        }
    }

/** Takes signs, small words, and brackets without a partner off the ends. A "+" at the end stays. */
private fun withoutSignsAtEnds(part: String): String {
    var name = part.trimWhite().replaceFirst(SIGNS_IN_FRONT, "").replaceFirst(SIGNS_AT_END, "")
        .replaceFirst(SMALL_WORDS_AT_END, "").replaceFirst(SMALL_WORD_IN_FRONT, "")
    val open = name.count { it == '(' || it == '（' }
    val closed = name.count { it == ')' || it == '）' }
    if (open > closed) name = name.replaceFirst(OPEN_BRACKET_WITH_SPACE, "")
    if (closed > open) name = name.replaceFirst(CLOSING_BRACKETS_AT_END, "")
    return name
}

/** English without a capital letter, or one or two kanji or hiragana. Compared by the raw score, not the percentage. */
private fun isWeak(name: String, score: Double) = score < SURE_SCORE &&
    if (NOT_ENGLISH.containsMatchIn(name)) SHORT_JAPANESE.matches(name) else name.none { it in 'A'..'Z' }

private fun isAllowed(name: String) = !EntityTagPolicy.isAutomaticNoise(name) && !UNIT_NAME.containsMatchIn(name) &&
    !TIER.matches(name) && !NUMBER_OR_PRICE.matches(name)

/**
 * "Foo 3" becomes "Foo" when the number counts something wherever the name stands: "Foo 3周年". "ABC-5" and "F1" stay,
 * because a hyphen at the end or a single character would be left.
 */
private fun withoutCount(name: String, body: String): String {
    if (name.isEmpty() || name.last() !in '0'..'9') return name
    val places = generateSequence(body.indexOf(name)) { body.indexOf(name, it + 1) }.takeWhile { it >= 0 }.toList()
    val counts = places.isNotEmpty() && places.all { place ->
        val after = body.substring(place + name.length)
        COUNTER.containsMatchIn(after.trimWhiteStart()) || HYPHEN_AND_UNIT.containsMatchIn(after)
    }
    return if (counts) name.replaceFirst(NUMBER_AT_END, "").takeUnless { it.length < 2 || it.endsWith("-") } ?: name else name
}
