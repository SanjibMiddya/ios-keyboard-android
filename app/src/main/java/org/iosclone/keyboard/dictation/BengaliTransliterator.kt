package org.iosclone.keyboard.dictation

/**
 * Fast, zero-dependency Bengali script -> natural Romanized Benglish transliterator.
 * Used for instant live preview on the suggestion strip while dictating in Benglish mode
 * and as a guaranteed fallback if AI Voice Cleanup is off or offline.
 */
object BengaliTransliterator {

    fun containsBengali(text: String): Boolean = text.any { it in '\u0980'..'\u09FF' }

    private val vowels = mapOf(
        'অ' to "o", 'আ' to "a", 'ই' to "i", 'ঈ' to "i", 'উ' to "u", 'ঊ' to "u",
        'ঋ' to "ri", 'এ' to "e", 'ঐ' to "oi", 'ও' to "o", 'ঔ' to "ou"
    )

    private val consonants = mapOf(
        'ক' to "k", 'খ' to "kh", 'গ' to "g", 'ঘ' to "gh", 'ঙ' to "ng",
        'চ' to "ch", 'ছ' to "ch", 'জ' to "j", 'ঝ' to "jh", 'ঞ' to "n",
        'ট' to "t", 'ঠ' to "th", 'ড' to "d", 'ঢ' to "dh", 'ণ' to "n",
        'ত' to "t", 'থ' to "th", 'দ' to "d", 'ধ' to "dh", 'ন' to "n",
        'প' to "p", 'ফ' to "f", 'ব' to "b", 'ভ' to "bh", 'ম' to "m",
        'য' to "j", 'র' to "r", 'ল' to "l", 'শ' to "sh", 'ষ' to "sh",
        'স' to "s", 'হ' to "h",
        'ৎ' to "t", 'ং' to "ng", 'ঃ' to "h", 'ঁ' to "",
        '\u09DC' to "r", '\u09DD' to "rh", '\u09DF' to "y"
    )

    private val matras = mapOf(
        'া' to "a", 'ি' to "i", 'ী' to "i", 'ু' to "u", 'ূ' to "u",
        'ৃ' to "ri", 'ে' to "e", 'ৈ' to "oi", 'ো' to "o", 'ৌ' to "ou"
    )

    private val digits = mapOf(
        '০' to '0', '১' to '1', '২' to '2', '৩' to '3', '৪' to '4',
        '৫' to '5', '৬' to '6', '৭' to '7', '৮' to '8', '৯' to '9'
    )

    private const val HASANTA = '্'

    fun toBenglish(raw: String): String {
        if (!containsBengali(raw)) return raw
        val text = raw
            .replace("ড\u09BC", "\u09DC")
            .replace("ঢ\u09BC", "\u09DD")
            .replace("য\u09BC", "\u09DF")
        val out = StringBuilder(text.length + 8)
        var i = 0
        val n = text.length
        while (i < n) {
            val ch = text[i]
            val digit = digits[ch]
            if (digit != null) {
                out.append(digit)
                i++
                continue
            }
            if (ch == '।') {
                out.append('.')
                i++
                continue
            }
            val vowel = vowels[ch]
            if (vowel != null) {
                out.append(vowel)
                i++
                continue
            }
            val matra = matras[ch]
            if (matra != null) {
                out.append(matra)
                i++
                continue
            }
            if (ch == HASANTA || ch == '\u09BC') {
                i++
                continue
            }
            val cons = consonants[ch]
            if (cons != null) {
                // Conjunct ক্ষ (k+hasanta+sh) -> kh at word start, kkh mid-word
                if (ch == 'ক' && i + 2 < n && text[i + 1] == HASANTA && text[i + 2] == 'ষ') {
                    val prev = if (i > 0) text[i - 1] else ' '
                    val midWord = prev in consonants || prev in matras || prev in vowels
                    out.append(if (midWord) "kkh" else "kh")
                    i += 3
                    if (i < n) {
                        val nextMatra = matras[text[i]]
                        if (nextMatra != null) {
                            out.append(nextMatra)
                            i++
                        }
                    }
                    continue
                }
                out.append(cons)
                val nxt = if (i + 1 < n) text[i + 1] else '\u0000'
                val nxtMatra = matras[nxt]
                if (nxtMatra != null) {
                    out.append(nxtMatra)
                    i += 2
                } else if (nxt == HASANTA) {
                    if (i + 2 < n && text[i + 2] == 'য') {
                        val nxt3 = if (i + 3 < n) text[i + 3] else '\u0000'
                        if (nxt3 == 'া') {
                            out.append('a')
                            i += 4
                        } else {
                            out.append('y')
                            i += 3
                        }
                    } else {
                        i += 2
                    }
                } else {
                    val prev = if (i > 0) text[i - 1] else ' '
                    val atWordStart = i == 0 || prev.isWhitespace() || prev in ".,!?;:।-()\"'"
                    val isEnd = nxt == '\u0000' || nxt.isWhitespace() || nxt in ".,!?;:।-()\"'"
                    val noInherent = ch == 'ং' || ch == 'ঃ' || ch == 'ঁ' || ch == 'ৎ' || ch == '\u09DF'
                    if (!isEnd && !noInherent && nxt in consonants) {
                        val nxt2 = if (i + 2 < n) text[i + 2] else '\u0000'
                        if (nxt2 != HASANTA && (atWordStart || nxt2 !in matras)) {
                            out.append('o')
                        }
                    }
                    i++
                }
                continue
            }
            out.append(ch)
            i++
        }
        return out.toString()
    }
}
