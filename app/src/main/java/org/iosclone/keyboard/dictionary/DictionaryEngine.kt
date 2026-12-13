package org.iosclone.keyboard.dictionary

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.iosclone.keyboard.layout.LanguageLayout
import kotlin.math.ln

/**
 * Predictions and autocorrection.
 *
 *  - Spelling correction: SymSpell (Wolf Garbe, MIT) over real word frequencies
 *    (Google Books Ngram ∩ SCOWL for English; SymSpell's FR/ES lists; DE list from
 *    the Coopsec161 fork), with keyboard-distance and sentence-context ranking.
 *  - Next word: SymSpell's English bigram counts plus what the user types.
 *  - Autocorrect only fires for words that are not in the dictionary and only when
 *    one fix clearly wins, so real words are left alone (iOS behaviour). Backspace
 *    right after a correction undoes it.
 *
 * Only the active language is in memory (~10 MB for English). Everything loads
 * off the main thread; until it is ready the bar just shows nothing.
 */
class DictionaryEngine(private val context: Context) {

    internal val appContext: Context = context.applicationContext

    // IO pool: loads read big asset files; the small Default pool (one thread per core) could
    // queue them behind other work for a long time.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val userDb = UserDictionaryDb.getInstance(context)

    val languageModel = QuantizedLanguageModel(context)
    val textReplacementManager = TextReplacementManager(context)
    val undoManager = AutocorrectUndoManager(userDb)

    private class LangData(
        val lexicon: SymSpellLexicon, val nextWords: NextWordModel, val trie: Trie,
        private val glideList: Pair<Array<String>, LongArray>?, val userWords: Map<String, Long>
    ) {
        /**
         * Language-model counts for autocorrect, by lexicon rank: the curated real-word
         * list where there is one (book-scan noise like "bery" or "wat" gets 0 there, so
         * it can't block a correction), else the lexicon's own counts.
         */
        val cleanCount: LongArray = if (glideList == null) lexicon.counts else LongArray(lexicon.size).also { arr ->
            for (i in glideList.first.indices) {
                val r = lexicon.rankOf(glideList.first[i])
                if (r >= 0) arr[r] = maxOf(arr[r], glideList.second[i])
            }
            for ((w, c) in userWords) { val r = lexicon.rankOf(w); if (r >= 0) arr[r] = maxOf(arr[r], c) }
        }
        val lnTotal: Double = kotlin.math.ln(cleanCount.sumOf { it.toDouble() }.coerceAtLeast(1.0))

        /**
         * Glide decoder, built on first swipe: the curated glide list (en_glide.txt, 90k
         * real words) where there is one, else the 40k most common lexicon words; plus
         * the words the user has taught the keyboard.
         */
        @Volatile var glideBuilt = false
        val glide by lazy {
            val d = if (glideList != null) org.iosclone.keyboard.gesture.GlideTypingDecoder(glideList.first, glideList.second, curated = true)
            else {
                val n = minOf(40_000, lexicon.size)
                org.iosclone.keyboard.gesture.GlideTypingDecoder(lexicon.words.copyOf(n) as Array<String>, lexicon.counts.copyOf(n))
            }
            for ((w, c) in userWords) d.addWord(w, c)
            glideBuilt = true
            d
        }
    }

    private val lock = Any()
    @Volatile private var data: LangData? = null
    private var dataLanguage: LanguageLayout? = null
    private val loading = mutableSetOf<LanguageLayout>()
    /** Words learned this session (word → count) on top of the lexicon. */
    private val learned = HashMap<String, Long>()

    /**
     * New words typed fewer than [LEARN_AFTER] times (word → times). Like iOS, a word is
     * only learned (and then never "corrected") once you have typed it a few times or
     * undone its correction, so a typo that slips through once ("helo") isn't learned.
     */
    private val pending = HashMap<String, Int>()

    @Volatile
    var currentLanguage: LanguageLayout = LanguageLayout.QWERTY
        private set

    /** True once the active language's dictionary has loaded. */
    val isReady: Boolean get() = data != null && dataLanguage == currentLanguage

    fun setLanguage(language: LanguageLayout) {
        currentLanguage = language
        synchronized(lock) {
            if (dataLanguage == language || !loading.add(language)) return
            data = null
            dataLanguage = null
            learned.clear()
            pending.clear()
        }
        scope.launch { load(language) }
    }

    /**
     * A word list: bundled (English) or a downloaded pack. Missing packs are fetched in
     * the background and the language reloads once they arrive (1.6.0, tiny APK).
     */
    private fun openDict(file: String, reloadFor: LanguageLayout? = null): java.io.InputStream? {
        val path = "dictionaries/$file"
        org.iosclone.keyboard.settings.Packs.open(context, path)?.let { return it }
        // Only the language being typed downloads (the keyboard shows "Downloading…"
        // meanwhile); other languages wait until the user switches to them.
        if (reloadFor != null && reloadFor == currentLanguage && org.iosclone.keyboard.settings.Packs.isPack(context, path)) {
            org.iosclone.keyboard.settings.Packs.download(context, path) { ok -> if (ok && reloadFor == currentLanguage) reloadLanguage(reloadFor) }
        }
        return null
    }

    /** Loads [language] again (its downloaded data just arrived). */
    /** Called (on a background thread) when a language's dictionary has finished loading. */
    @Volatile var onLanguageLoaded: ((LanguageLayout) -> Unit)? = null

    /** Incognito: nothing typed is learned or remembered (words, word pairs, fixes). */
    @Volatile var incognito: Boolean = false

    fun reloadLanguage(language: LanguageLayout) {
        synchronized(lock) { if (dataLanguage == language) dataLanguage = null }
        if (language == currentLanguage) setLanguage(language)
    }

    /** Word list for a language; null = no dictionary (scripts without one get no autocorrect). */
    private fun fileFor(language: LanguageLayout): String? = wordListFor(language)


    // ------------------------------------------------------------------ multilingual typing

    /**
     * Other keyboards the user has (iOS multilingual typing): their words are never
     * "corrected" and are offered as completions, without switching keyboards. Kept
     * light: word lists only (no correction index), 60k words each.
     */
    private val secondary = java.util.concurrent.ConcurrentHashMap<LanguageLayout, SymSpellLexicon>()

    fun setSecondaryLanguages(languages: Collection<LanguageLayout>) {
        val want = languages.filter { it != currentLanguage && fileFor(it) != null }.toSet()
        secondary.keys.filter { it !in want }.forEach { secondary.remove(it) }
        for (lang in want) if (!secondary.containsKey(lang)) scope.launch {
            try {
                val input = openDict(fileFor(lang)!!, reloadFor = lang) ?: return@launch
                val lex = input.use { SymSpellLexicon.load(it, maxWords = 60_000, indexedWords = 0) }
                secondary[lang] = lex
            } catch (e: Exception) { android.util.Log.w("DictionaryEngine", "No secondary dictionary for $lang", e) }
        }
    }

    private fun foldAccents(w: String): String =
        java.text.Normalizer.normalize(w, java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").replace('ı', 'i').replace('ł', 'l')

    /** English names, places and brands as they're written ("york" → "York", "iphone" → "iPhone"). */
    private val properNouns = java.util.concurrent.ConcurrentHashMap<String, String>(16_000)

    /** How a word is normally written (proper nouns get their capitals), else null. */
    fun properForm(word: String): String? = if (currentLanguage.isEnglish && !knownInOtherLanguage(word.lowercase())) properNouns[word.lowercase()] else null

    /** Tests: secondary dictionaries currently loaded. */
    fun secondaryLanguagesForTest(): Set<LanguageLayout> = secondary.keys.toSet()

    private fun knownInOtherLanguage(w: String): Boolean = secondary.values.any { it.contains(w) }

    /**
     * Full spelling data for another keyboard's language, built the first time a sentence
     * is clearly in that language (so typos in it get fixed in that language too).
     */
    private val sentenceData = java.util.concurrent.ConcurrentHashMap<LanguageLayout, LangData>()
    private val sentenceLoading = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<LanguageLayout, Boolean>())

    /**
     * Which of the user's other languages the sentence is in: at least two of the last few
     * words belong only to that language, and more of them than to the keyboard's own.
     */
    private fun sentenceLanguage(previousWords: List<String>, primary: LangData): LanguageLayout? {
        if (secondary.isEmpty()) return null
        val recent = previousWords.takeLast(5).map { it.trim().lowercase() }.filter { it.length >= 2 && it.all { c -> c.isLetter() || c == '\'' } }
        if (recent.size < 2) return null
        fun inPrimary(w: String) = primary.lexicon.rankOf(w).let { it >= 0 && primary.cleanCount[it] > 0 } || synchronized(lock) { learned.containsKey(w) }
        var primaryOnly = 0
        val counts = HashMap<LanguageLayout, Int>()
        for (w in recent) {
            val langs = secondary.entries.filter { it.value.contains(w) }.map { it.key }
            val p = inPrimary(w)
            if (p && langs.isEmpty()) primaryOnly++
            else if (!p && langs.size == 1) counts.merge(langs[0], 1, Int::plus)
        }
        val (lang, n) = counts.maxByOrNull { it.value }?.toPair() ?: return null
        if (n < 2 || n <= primaryOnly) return null
        if (!sentenceData.containsKey(lang) && sentenceLoading.add(lang)) scope.launch {
            try {
                val file = fileFor(lang) ?: return@launch
                val lex = (openDict(file) ?: return@launch).use { SymSpellLexicon.load(it, maxWords = 100_000, indexedWords = 30_000) }
                // Only the newest one is kept (memory).
                sentenceData.keys.filter { it != lang }.forEach { sentenceData.remove(it) }
                sentenceData[lang] = LangData(lex, NextWordModel.EMPTY, Trie(), null, emptyMap())
            } catch (e: Exception) {
                android.util.Log.w("DictionaryEngine", "No sentence dictionary for $lang", e)
            } finally { sentenceLoading.remove(lang) }
        }
        return lang
    }

    /** Tests: wait for / read the language detected for a sentence. */
    fun sentenceLanguageForTest(previousWords: List<String>): LanguageLayout? = data?.let { sentenceLanguage(previousWords, it) }
    fun sentenceDataReadyForTest(lang: LanguageLayout) = sentenceData.containsKey(lang)

    private fun load(language: LanguageLayout) {
        try {
            val user = HashMap<String, Long>()
            try {
                for ((w, f) in userDb.getAllWordsForLanguage(language.name)) {
                    // Words typed only once or twice stay "pending": earlier versions learned
                    // every typo at once, and those must not block autocorrect forever.
                    if (f >= LEARN_AFTER_TYPO || undoManager.isIgnored(w)) user[w.lowercase()] = USER_WORD_COUNT * f.coerceAtLeast(1)
                    else synchronized(lock) { pending[w.lowercase()] = f.coerceAtLeast(1) }
                }
            } catch (_: Exception) {}
            val file = fileFor(language)
            // Your own word list (Settings › Word Lists): extra words, or the whole dictionary
            // for keyboards that have none built in.
            val imported = if (ImportedDictionaries.canImport(language)) ImportedDictionaries.words(context, language) else emptyMap()
            if (file == null && imported.isEmpty()) {
                synchronized(lock) { loading.remove(language); if (language == currentLanguage) { data = null; dataLanguage = language } }
                return
            }
            val input = if (file != null) openDict(file, reloadFor = language) else ImportedDictionaries.stream(context, language)
            if (input == null) {
                // Pack still downloading: no autocorrect for now (reloads when it's here).
                synchronized(lock) { loading.remove(language); if (language == currentLanguage) { data = null; dataLanguage = language } }
                return
            }
            val extra = HashMap<String, Long>().apply {
                if (language == LanguageLayout.ENGLISH_IN) {
                    try {
                        context.assets.open("dictionaries/en_in_overlay.txt").bufferedReader().useLines { lines ->
                            for (l in lines) {
                                val t = l.indexOf('\t')
                                if (t > 0) put(l.substring(0, t).lowercase(), l.substring(t + 1).toLongOrNull() ?: 50_000_000L)
                            }
                        }
                    } catch (_: Exception) {}
                }
                if (file != null && imported.isNotEmpty()) {
                    // Boost imported word counts to real corpus scale so Benglish/Hinglish words rank
                    // inside top 20k completions & glide trie and are never treated as low-frequency junk.
                    for ((w, c) in imported) {
                        val boosted = if (c < 1_000_000L) (c * 140L).coerceIn(3_000_000L, 60_000_000L) else c
                        val prev = this[w]
                        if (prev == null || boosted > prev) put(w, boosted)
                    }
                }
                putAll(user)
            }
            if (imported.isNotEmpty()) importedWordsByLang[language] = imported.keys else importedWordsByLang.remove(language)
            val lexicon = input.use {
                SymSpellLexicon.load(it, maxWords = 200_000, indexedWords = 50_000, extra = extra)
            }
            // Next-word predictions: English built in, other languages a pack (1.6.0).
            val ngrams = file?.replace("_words.txt", "_ngrams.txt")
            val nextWords = if (ngrams == null) NextWordModel.EMPTY else if (!multilingualPredictionsOff) try {
                openDict(ngrams, reloadFor = language)?.use { NextWordModel.load(it, lexicon.words) { w -> lexicon.rankOf(w) } } ?: NextWordModel.EMPTY
            } catch (_: Exception) { NextWordModel.EMPTY } else if (file == "en_words.txt") try {
                context.assets.open("dictionaries/en_ngrams.txt").use { NextWordModel.load(it, lexicon.words) { w -> lexicon.rankOf(w) } }
            } catch (_: Exception) { NextWordModel.EMPTY } else NextWordModel.EMPTY
            if (file == "en_words.txt" && properNouns.isEmpty()) try {
                context.assets.open("dictionaries/en_proper.txt").bufferedReader().useLines { lines ->
                    for (l in lines) { val t = l.indexOf('\t'); if (t > 0) properNouns[l.substring(0, t)] = l.substring(t + 1) }
                }
            } catch (_: Exception) {}
            val glideList = if (fileFor(language) == "en_words.txt") {
                try { context.assets.open("dictionaries/en_glide.txt").use { loadGlideList(it, lexicon) } } catch (_: Exception) { null }
            } else null
            // Glide typing walks a trie of the 30k most common words.
            val trie = Trie()
            val top = minOf(30_000, lexicon.size)
            for (i in 0 until top) trie.insert(lexicon.words[i], frequencyScore(lexicon.counts[i]))
            if (language.isEnglish) synchronized(personal) { personal.clear(); personalTotal.clear() }.also { loadPersonal() }
            synchronized(lock) {
                loading.remove(language)
                if (language == currentLanguage) {
                    data = LangData(lexicon, nextWords, trie, glideList, user)
                    dataLanguage = language
                    // Words typed a few times that don't look like typos stay learned
                    // (names, slang); typo-looking ones wait for LEARN_AFTER_TYPO uses.
                    for ((w, f) in pending.toList()) if (f >= LEARN_AFTER && !looksLikeTypo(w)) learnLocked(w)
                }
            }
            if (language == currentLanguage) try { onLanguageLoaded?.invoke(language) } catch (_: Exception) {}
        } catch (e: Exception) {
            synchronized(lock) { loading.remove(language) }
            android.util.Log.e("DictionaryEngine", "Dictionary load failed", e)
        }
    }

    /** Maps raw corpus counts (1 … 2.6e10) onto 1..1000 for the trie / glide ranking. */
    private fun frequencyScore(count: Long): Int = (ln(count.toDouble() + 1) * 40).toInt().coerceIn(1, 1000)

    /** Per-language set of user-imported words so they are never autocorrected or overridden by typo rules. */
    private val importedWordsByLang = java.util.concurrent.ConcurrentHashMap<LanguageLayout, Set<String>>()

    fun isKnownWord(word: String): Boolean {
        val w = word.lowercase()
        val d = data ?: return true // unknown until loaded: never flag anything
        return d.lexicon.contains(w) || synchronized(lock) { learned.containsKey(w) } || knownInOtherLanguage(w) ||
            (importedWordsByLang[currentLanguage]?.contains(w) == true)
    }

    /** For benchmarks: words of the active lexicon, most frequent first. */
    fun lexiconWordsForTest(): Array<String> = data?.lexicon?.words ?: emptyArray()

    fun glideDecoder(): org.iosclone.keyboard.gesture.GlideTypingDecoder? = data?.takeIf { dataLanguage == currentLanguage }?.glide

    /** How often each word follows [previousWord] (bigram counts), for ranking swipes. */
    fun glideContext(previousWord: String?): ((String) -> Long)? {
        val prev = previousWord?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        val d = data ?: return null
        return { w -> d.nextWords.count(prev, w) }
    }

    /** en_glide.txt: word<TAB>round(100·ln count). Reuses the lexicon's strings where it can. */
    private fun loadGlideList(input: java.io.InputStream, lexicon: SymSpellLexicon): Pair<Array<String>, LongArray> {
        val ws = ArrayList<String>(90_000); val cs = ArrayList<Long>(90_000)
        input.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                val w = line.substring(0, tab)
                val lc = line.substring(tab + 1).toIntOrNull() ?: continue
                val r = lexicon.rankOf(w)
                ws += if (r >= 0) lexicon.words[r] else w
                cs += kotlin.math.exp(lc / 100.0).toLong().coerceAtLeast(1)
            }
        }
        return ws.toTypedArray() to cs.toLongArray()
    }

    fun getTrie(language: LanguageLayout): Trie? = data?.takeIf { dataLanguage == language }?.trie

    // ------------------------------------------------------------------ suggestions

    fun getSuggestions(
        rawInput: String,
        previousWords: List<String> = emptyList(),
        autocorrectEnabled: Boolean = true,
        touchPoints: List<TouchPoint>? = null,
        keyMatrix: Map<Char, KeyCenter>? = null
    ): AutocorrectResult {
        val prevWord = previousWords.lastOrNull()?.trim()?.lowercase()
        if (rawInput.isBlank()) return nextWordResult(previousWords)

        // Text replacement shortcuts ("omw" → "On my way!")
        textReplacementManager.getReplacement(rawInput)?.let { rep ->
            return AutocorrectResult(rep, rawInput, "", false, rawInput, isAutocorrectCandidate = autocorrectEnabled, shortcutReplacement = rep)
        }

        val lower = rawInput.lowercase()
        // A fix the user taught us comes first.
        if (autocorrectEnabled) personalFixes[lower]?.takeIf { !undoManager.isIgnored(rawInput) }?.let { fix ->
            val cased = applyCasing(fix, rawInput)
            return AutocorrectResult(cased, rawInput, "", false, rawInput, isAutocorrectCandidate = true)
        }
        // Multilingual typing: a sentence in another of the user's languages is spelled in that language.
        val primary = data
        val otherLanguage = if (primary != null && autocorrectEnabled) sentenceLanguage(previousWords, primary) else null
        val otherData = otherLanguage?.let { sentenceData[it] }
        val english = currentLanguage.isEnglish && otherData == null
        val ignored = undoManager.isIgnored(rawInput)

        val inImported = importedWordsByLang[currentLanguage]?.contains(lower) == true

        // Deterministic English fixes: contractions ("dont" → "don't"), "i" → "I", common typos ("teh").
        // Never overwrite an explicitly imported word (e.g. Benglish "hoyto") via TypoCorrectionCorpus.
        if (english && autocorrectEnabled && !ignored) {
            val fix = when {
                lower == "i" -> "I"
                else -> CONTRACTIONS[lower] ?: if (!inImported) TypoCorrectionCorpus.findCorrection(lower)?.takeIf { !it.equals(lower, true) } else null
            }
            if (fix != null && fix != rawInput) {
                val cased = if (fix == "I" || fix.startsWith("I'") || fix.startsWith("I ")) fix else applyCasing(fix, rawInput)
                val emoji = PredictiveEmojiEngine.getSuggestedEmojis(fix)?.firstOrNull()
                return AutocorrectResult(cased, rawInput, emoji ?: "", false, rawInput, isAutocorrectCandidate = true, suggestedEmoji = emoji)
            }
        }

        // Names, places and brands get their capitals ("london" → "London", "iphone" → "iPhone").
        // (Not for words of the user's other languages or imported word lists.)
        if (english && autocorrectEnabled && !ignored && !inImported && rawInput.all { it.isLowerCase() || it == '\'' } && !knownInOtherLanguage(lower)) {
            properNouns[lower]?.let { p ->
                return AutocorrectResult(p, rawInput, "", false, rawInput, isAutocorrectCandidate = true)
            }
        }

        val d = otherData ?: primary ?: return AutocorrectResult(rawInput, "", "", true, rawInput)
        val lex = d.lexicon
        val rank = lex.rankOf(lower)
        val learnedCount = synchronized(lock) { learned[lower] }
        // "Known" = a real word (or one the user has typed / imported). Junk-only entries are not.
        val knownInPrimary = otherData != null && primary != null && primary.lexicon.rankOf(lower).let { it >= 0 && primary.cleanCount[it] > 0 }
        val known = (rank >= 0 && d.cleanCount[rank] > 0) || learnedCount != null || knownInOtherLanguage(lower) || knownInPrimary || inImported
        val tu = autocorrectTuning

        // Candidates: completions of what is typed + corrections within two edits.
        // Completions: real words starting with what's typed, ranked by how likely they
        // follow the previous word (not just by overall frequency).
        val completions = run {
            val pool = LinkedHashSet<String>()
            lex.completions(lower, limit = 40, maxScan = 20_000).forEach { if (unigram(d, it.term) > 0) pool += it.term }
            for (ctx in contexts(previousWords))
                d.nextWords.next(ctx, 20).forEach { if (it.length > lower.length && it.startsWith(lower)) pool += it }
            synchronized(lock) { learned.keys.forEach { if (it.length > lower.length && it.startsWith(lower)) pool += it } }
            personalNext(previousWords, 20).forEach { if (it.length > lower.length && it.startsWith(lower)) pool += it }
            val ct = tu.copy(contextLambda = predictionTuning.completionLambda)
            val ranked = pool.map { it to languageScore(d, it, previousWords, ct) }.sortedByDescending { it.second }.take(4).map { it.first }
            // Multilingual: the most likely completion from the user's other keyboards too.
            val otherLex = secondary.values.mapNotNull { lx -> lx.completions(lower, limit = 1).firstOrNull()?.let { lx to it.term } }
                .minByOrNull { (lx, w) -> lx.rankOf(w) }
            val other = otherLex?.second
            // Put it first when it's more common in its language than our best guess is in ours.
            val otherFirst = otherLex != null && ranked.firstOrNull()?.let { otherLex.first.rankOf(otherLex.second) < lex.rankOf(it).let { r -> if (r < 0) Int.MAX_VALUE else r } } != false
            (if (other == null || other in ranked) ranked else if (otherFirst) listOf(other) + ranked else ranked.take(2) + other + ranked.drop(2)).take(4)
                .map { SymSpellLexicon.Suggestion(it, 0, 0) }
        }
        val lettersOnly = lower.length >= 2 && lower.all { it.isLetter() || it == '\'' }
        val corrections = if (!known && lettersOnly)
            (lex.lookup(lower, maxDistance = if (lower.length <= 3) 1 else 2, limit = 60) + learnedLookup(lower))
                .filter { s -> s.distance > 0 && (unigram(d, s.term) > 0) }
        else emptyList()

        fun lm(word: String): Double = languageScore(d, word, previousWords, tu)
        val kw = channel.keyWidth(keyMatrix)

        val ranked = corrections.distinctBy { it.term }.map { s ->
            s to (tu.lmWeight * lm(s.term) - channel.cost(lower, s.term, touchPoints, keyMatrix, kw))
        }.sortedByDescending { it.second }.toMutableList()

        // Typed without accents ("dziekuje", "tesekkurler"): subtitle word lists contain the
        // bare spelling too, so it looks "known". Fix it when the accented word is far more common.
        // Also short words ("fur" → "für", "nao" → "não": a much bigger margin) and words only
        // known from the user's other keyboards ("estes" → "estés" in a Spanish sentence).
        if (known && !english && autocorrectEnabled && !ignored && learnedCount == null && lower.length >= 3) {
            val folded = foldAccents(lower)
            if (folded == lower) {
                val need = if (rank >= 0) lex.counts[rank] * (if (lower.length <= 3) 100 else 20) else 1000L
                val accented = lex.lookup(lower, maxDistance = 2, limit = 20)
                    .filter { it.term != lower && foldAccents(it.term) == lower && it.count >= need }
                    .maxByOrNull { it.count }
                if (accented != null) {
                    val fix = applyCasing(accented.term, rawInput)
                    return AutocorrectResult(fix, rawInput, "", false, rawInput, isAutocorrectCandidate = true)
                }
            }
        }

        // Missed space ("ofthe") or space typed as c/v/b/n ("ofvthe").
        val split = if (!known && lettersOnly && lower.length >= 4) bestSplit(d, lower, previousWords, tu) else null

        // Score of leaving the word as typed: a junk-list entry or an unknown word (name, slang).
        val keepScore = tu.lmWeight * (if (rank >= 0 && d.cleanCount[rank] == 0L) ln(lex.counts[rank].toDouble() + 1) - d.lnTotal - tu.junkPenalty
            else tu.novelWord - lower.length * tu.novelPerLetter)
        val bestSingle = ranked.firstOrNull()
        val useSplit = split != null && (bestSingle == null || split.second > bestSingle.second)
        val bestScore = if (useSplit) split!!.second else bestSingle?.second
        val runnerUp = if (useSplit) bestSingle?.second else ranked.getOrNull(1)?.second

        val emojiFor: (String) -> String? = { PredictiveEmojiEngine.getSuggestedEmojis(it)?.firstOrNull() }
        if (debugScores) lastDebug = "keep=%.2f split=%s ranked=%s".format(keepScore, split, ranked.take(5).map { "${it.first.term}:%.2f".format(it.second) })

        // Autocorrect when the word isn't a real word and one fix clearly beats keeping it.
        val willCorrect = autocorrectEnabled && !known && !ignored && bestScore != null &&
            rawInput.length >= 2 && !(rawInput.length > 1 && rawInput.all { it.isUpperCase() }) &&
            bestScore - keepScore > tu.margin &&
            (runnerUp == null || bestScore - runnerUp > tu.runnerUpMargin)

        val completionWords = completions.map { properNouns[it.term]?.takeIf { _ -> english && !knownInOtherLanguage(it.term) } ?: applyCasing(it.term, rawInput) }

        return if (willCorrect) {
            val fixWord = if (useSplit) split!!.first else bestSingle!!.first.term
            val fix = applyCasing(fixWord, rawInput)
            // The other slot: a completion if the word may be unfinished, else the next-best fix.
            val alt = completionWords.firstOrNull { !it.equals(fix, true) }
                ?: ranked.map { applyCasing(it.first.term, rawInput) }.firstOrNull { !it.equals(fix, true) }
            val emoji = emojiFor(fixWord.substringAfterLast(' '))
            AutocorrectResult(fix, rawInput, emoji ?: alt ?: "", false, rawInput, isAutocorrectCandidate = true, suggestedEmoji = emoji)
        } else {
            // Keep what was typed in the middle (quoted on the left on iOS) and offer completions / fixes.
            // Finishing the word being typed comes first (iOS), then spelling alternatives.
            val fixes = (listOfNotNull(split?.takeIf { useSplit }?.first) + ranked.map { it.first.term }).map { applyCasing(it, rawInput) }
            val others = (if (known) completionWords else fixes.take(1) + completionWords.take(1) + fixes.drop(1) + completionWords.drop(1))
                .filter { !it.equals(rawInput, true) }.distinct()
            val emoji = emojiFor(lower)
            AutocorrectResult(
                centerCandidate = others.getOrNull(0) ?: "",
                leftCandidate = rawInput,
                rightCandidate = emoji ?: others.getOrNull(1) ?: "",
                isExactMatch = known,
                rawTypedWord = rawInput,
                isAutocorrectCandidate = false,
                suggestedEmoji = emoji,
                inlinePrediction = completionWords.firstOrNull()?.substring(rawInput.length.coerceAtMost(completionWords.first().length))
            )
        }
    }

    /** Autocorrect weights (log-probabilities in nats); tuned with AutocorrectReport. */
    data class AutocorrectTuning(
        val novelWord: Double = -14.0,      // log-prob of a word the dictionary doesn't know…
        val novelPerLetter: Double = 1.3,  // …minus this per letter (long unknown words are mostly typos)
        val junkPenalty: Double = 3.5,     // book-scan entries count for less than real words
        val margin: Double = 0.5,          // a fix must beat keeping the word by this much
        val runnerUpMargin: Double = 0.25, // …and the second-best fix by this much
        val contextLambda: Double = 0.35,  // weight of the previous word
        val splitCost: Double = 1.0,       // missed space bar
        val slipSplitCost: Double = 4.0,   // space typed as c / v / b / n
        val lmWeight: Double = 0.6,        // word likelihood vs typing-error likelihood
        val channel: NoisyChannel.Costs = NoisyChannel.Costs()
    )

    /** Scores behind the last suggestion (tests / tuning only; off on the keyboard). */
    @Volatile var lastDebug: String = ""
    var debugScores = false

    var autocorrectTuning = AutocorrectTuning()
        set(value) { field = value; channel = NoisyChannel(value.channel) }
    private var channel = NoisyChannel(autocorrectTuning.channel)

    /** Corpus count of a real word (0 for junk entries and unknown words). */
    private fun unigram(d: LangData, w: String): Long {
        val r = d.lexicon.rankOf(w)
        val c = if (r >= 0) d.cleanCount[r] else 0L
        return maxOf(c, synchronized(lock) { learned[w] } ?: 0L)
    }

    /** Prediction weights; tuned with PredictionReport. */
    data class PredictionTuning(
        val trigramWeight: Double = 0.9,   // two-word context vs one-word context
        val personalPrior: Double = 150.0,  // how many of the user's own uses after one word outweigh the built-in data
        val personalPrior2: Double = 20.0,  // …after two words
        val completionLambda: Double = 0.95, // context vs overall frequency when finishing a word
        val chatStartWeight: Double = 0.3   // messaging prior at the start of a sentence
    )

    var predictionTuning = PredictionTuning()

    /** The last 1–3 words as n-gram contexts ("<s>" marks the start of the sentence), longest last. */
    private fun contexts(prevWords: List<String>): List<String> {
        val w = (listOf("<s>") + prevWords.map { it.lowercase() }).takeLast(3)
        return (w.size - 1 downTo 0).map { w.subList(it, w.size).joinToString(" ") }.filter { it != "<s>" || prevWords.isEmpty() }
    }

    /**
     * P(word | the previous words) from the n-gram table (0 if unlisted): the longest
     * context the table knows, interpolated with the shorter ones.
     */
    private fun contextProb(d: LangData, w: String, prevWords: List<String>): Double {
        val all = contexts(prevWords)
        val ctxs = all.filter { d.nextWords.hasContext(it) }
        val l = predictionTuning.trigramWeight
        var p = 0.0
        if (ctxs.isNotEmpty()) {
            p = d.nextWords.prob(ctxs[0], w)
            for (i in 1 until ctxs.size) p = l * d.nextWords.prob(ctxs[i], w) + (1 - l) * p
        }
        // The user's own phrases count as extra evidence on top of the built-in odds
        // (P = (times typed + α·P) / (n + α)), longest context first.
        synchronized(personal) {
            for (c in all) {
                val n = personalTotal[c] ?: continue
                if (n <= 0) continue
                val k = personal[c]?.get(w) ?: 0
                // A repeated phrase ("at the gym") is stronger evidence than a habit after one word.
                val a = if (' ' in c) predictionTuning.personalPrior2 else predictionTuning.personalPrior
                p = (k + a * p) / (n + a)
            }
        }
        return p
    }

    /** Words the user has typed after these contexts, most frequent first. */
    private fun personalNext(prevWords: List<String>, limit: Int): List<String> = synchronized(personal) {
        contexts(prevWords).reversed().flatMap { c -> personal[c]?.entries?.sortedByDescending { it.value }?.take(limit)?.map { it.key } ?: emptyList() }.distinct()
    }

    /** ln P(word | previous words): unigram interpolated with the n-gram table and the user's habits. */
    private fun languageScore(d: LangData, w: String, prevWords: List<String>, tu: AutocorrectTuning): Double {
        val uni = unigram(d, w).toDouble() / kotlin.math.exp(d.lnTotal)
        val ctx = contextProb(d, w, prevWords)
        return ln((1 - tu.contextLambda) * uni + tu.contextLambda * ctx + 1e-12)
    }

    /** Best two-word reading of a run-together word, with its score. */
    private fun bestSplit(d: LangData, typed: String, prevWords: List<String>, tu: AutocorrectTuning): Pair<String, Double>? {
        var best: Pair<String, Double>? = null
        fun ok(w: String) = (w.length >= 2 || w == "a" || w == "i") && unigram(d, w) > 0
        fun consider(a: String, b: String, cost: Double) {
            if (!ok(a) || !ok(b)) return
            val sc = tu.lmWeight * (languageScore(d, a, prevWords, tu) + languageScore(d, b, prevWords + a, tu)) - cost
            if (best == null || sc > best!!.second) best = "${if (a == "i") "I" else a} $b" to sc
        }
        for (i in 1 until typed.length) {
            consider(typed.substring(0, i), typed.substring(i), tu.splitCost)
            if (typed[i] in "cvbn" && i < typed.length - 1) consider(typed.substring(0, i), typed.substring(i + 1), tu.slipSplitCost)
        }
        return best
    }

    /** Next-word predictions after a space (or at the start of a sentence). */
    private fun nextWordResult(previousWords: List<String>): AutocorrectResult {
        val prev = previousWords.lastOrNull()?.lowercase()
        val d = data
        val scores = HashMap<String, Double>()
        if (d != null) {
            val cands = LinkedHashSet<String>()
            for (ctx in contexts(previousWords).reversed()) cands += d.nextWords.next(ctx, 10)
            cands += personalNext(previousWords, 5).filter { it !in CONTRACTIONS }
            for (w in cands) scores[w] = contextProb(d, w, previousWords)
            // Sentence start in English: the built-in counts come from books and subtitles
            // ("the", "he"); people texting start with "I", "hey", "thanks"… Blend a
            // messaging prior in (the user's own habits still win through contextProb).
            if (previousWords.isEmpty() && currentLanguage.isEnglish) {
                val w = predictionTuning.chatStartWeight
                for ((word, p) in CHAT_STARTS) scores[word] = (1 - w) * (scores[word] ?: contextProb(d, word, previousWords)) + w * p
                for (k in scores.keys.toList()) if (k !in CHAT_STARTS) scores[k] = (1 - w) * scores[k]!!
            }
        }
        if (scores.isEmpty() && currentLanguage.isEnglish && prev == null) listOf("i", "the", "i'm").forEachIndexed { i, w -> scores[w] = 1.0 - i * 0.1 }
        val startOfSentence = previousWords.isEmpty()
        val list = scores.entries.sortedByDescending { it.value }.map { it.key }.take(3).map { w ->
            when {
                w == "i" || w.startsWith("i'") -> w.replaceFirstChar { it.uppercaseChar() }
                startOfSentence -> w.replaceFirstChar { it.uppercaseChar() }
                else -> w
            }
        }
        val emoji = prev?.let { PredictiveEmojiEngine.getSuggestedEmojis(it)?.firstOrNull() }
        if (list.isEmpty() && emoji == null) return AutocorrectResult.Empty
        // iOS puts the most likely word in the middle.
        return AutocorrectResult(
            centerCandidate = list.getOrNull(0) ?: "",
            leftCandidate = list.getOrNull(1) ?: "",
            rightCandidate = emoji ?: list.getOrNull(2) ?: "",
            isExactMatch = true,
            rawTypedWord = "",
            suggestedEmoji = emoji
        )
    }


    private fun learnedLookup(input: String): List<SymSpellLexicon.Suggestion> = synchronized(lock) {
        learned.entries.mapNotNull { (w, c) ->
            val dist = SymSpellLexicon.damerauOsa(input, w, 2)
            if (dist in 1..2) SymSpellLexicon.Suggestion(w, dist, c) else null
        }
    }

    private fun collapseDoubles(w: String): String {
        val sb = StringBuilder(w.length)
        for (c in w) if (sb.isEmpty() || sb.last() != c) sb.append(c)
        return sb.toString()
    }

    private fun applyCasing(word: String, typed: String): String = when {
        typed.length > 1 && typed.all { it.isUpperCase() } -> word.uppercase()
        typed.firstOrNull()?.isUpperCase() == true -> word.replaceFirstChar { if (it == 'ß') 'ẞ' else it.uppercaseChar() }
        else -> word
    }

    // ------------------------------------------------------------------ learning

    private var wordsSinceLastBackup = 0

    /**
     * What this user types after a given context ("<s>", "see", "see you" → next word →
     * times). Learned as they type, kept on the device (user dictionary database), and
     * mixed into predictions, completions and autocorrect: the more often a phrase is
     * used, the more it is trusted over the built-in data.
     */
    private val personal = HashMap<String, HashMap<String, Int>>()
    private val personalTotal = HashMap<String, Int>()

    private fun addPersonal(ctx: String, w: String, n: Int) = synchronized(personal) {
        if (personal.size >= MAX_PERSONAL_CONTEXTS && !personal.containsKey(ctx)) return
        val m = personal.getOrPut(ctx) { HashMap() }
        if (m.size >= 40 && !m.containsKey(w)) {
            val weakest = m.minByOrNull { it.value }!!
            m.remove(weakest.key); personalTotal[ctx] = (personalTotal[ctx] ?: 0) - weakest.value
        }
        m[w] = (m[w] ?: 0) + n
        personalTotal[ctx] = (personalTotal[ctx] ?: 0) + n
    }

    /**
     * Reset Keyboard Dictionary (iOS): forgets every learned word, phrase and undone
     * correction, on disk and in memory, then reloads the built-in dictionary.
     */
    fun forgetEverythingLearned() {
        userDb.clearAll()
        personalFixes.clear(); fixPrefs.edit().clear().apply()
        undoManager.clearAllIgnored()
        synchronized(personal) { personal.clear(); personalTotal.clear() }
        val lang = currentLanguage
        synchronized(lock) {
            learned.clear(); pending.clear()
            data = null; dataLanguage = null
            loading.remove(lang)
        }
        setLanguage(lang)
    }

    /** Tests: forget the user's phrases (memory only). */
    fun resetPersonalForTest() = synchronized(personal) { personal.clear(); personalTotal.clear() }

    private fun loadPersonal() {
        try {
            for ((ctx, list) in userDb.getAllBigrams()) for ((w, f) in list) addPersonal(ctx, w, f)
        } catch (_: Exception) {}
    }

    // ------------------------------------------------------------------ your own fixes

    /**
     * Fixes learned from the user: they typed X (not a word), then fixed it to Y themselves
     * (picked Y in the bar, or backspaced and retyped it). Next time X becomes Y on its own,
     * even when X is too far from Y for normal autocorrect ("nosjjssjtsj" → "nothing").
     * Kept in its own file so saving one doesn't refresh the keyboard's settings.
     */
    private val fixPrefs = context.getSharedPreferences("ios_keyboard_learning", android.content.Context.MODE_PRIVATE)
    private val personalFixes: MutableMap<String, String> = java.util.concurrent.ConcurrentHashMap<String, String>().also { m ->
        try {
            val o = org.json.JSONObject(fixPrefs.getString("fixes", "{}") ?: "{}")
            for (k in o.keys()) m[k] = o.getString(k)
        } catch (_: Exception) {}
    }

    private fun saveFixes() {
        val o = org.json.JSONObject()
        for ((k, v) in personalFixes.entries.take(2000)) o.put(k, v)
        fixPrefs.edit().putString("fixes", o.toString()).apply()
    }

    /** The user fixed [typed] to [intended] by hand: remember it. */
    fun learnFix(typed: String, intended: String) {
        if (incognito) return
        val t = typed.trim().lowercase(); val i = intended.trim()
        if (t.length < 2 || i.isEmpty() || t == i.lowercase() || !t.all { it.isLetter() || it == '\'' } || !i.all { it.isLetter() || it == '\'' }) return
        personalFixes[t] = i.lowercase()
        saveFixes()
    }

    /** Tests / Settings: the fix learned for [typed], if any. */
    fun learnedFixFor(typed: String): String? = personalFixes[typed.lowercase()]

    /** Close to a common real word (so more likely a misspelling than a new word). */
    private fun looksLikeTypo(w: String): Boolean {
        val d = data ?: return false
        if (w.length < 3) return false
        // One slip (a wrong, missing, extra or swapped letter) is how typos usually look;
        // two only for long words, so new short words ("zorbly") still learn quickly.
        return d.lexicon.lookup(w, maxDistance = if (w.length >= 8) 2 else 1, limit = 8).any { s ->
            s.distance > 0 && d.lexicon.rankOf(s.term).let { r -> r in 0 until 30_000 && d.cleanCount[r] > 0 }
        }
    }

    /** Tests: how many times [word] must be typed before it's learned. */
    fun timesNeededToLearnForTest(word: String): Int = synchronized(lock) { if (looksLikeTypo(word.lowercase())) LEARN_AFTER_TYPO else LEARN_AFTER }

    /** Learns words and phrases the user types (kept on the device). */
    /** Must hold [lock]: [lower] is now a word of the user's (known, completable, swipeable). */
    private fun learnLocked(lower: String) {
        pending.remove(lower)
        if (learned.size < 3000) learned[lower] = (learned[lower] ?: 0L) + USER_WORD_COUNT
        // New words become swipeable too (only once the decoder exists).
        data?.takeIf { it.glideBuilt }?.glide?.addWord(lower, USER_WORD_COUNT)
    }

    /**
     * The user insisted on this word (undid its correction or tapped it as typed in the
     * bar): learn it now instead of waiting for it to be typed [LEARN_AFTER] times.
     */
    fun learnWordNow(word: String) {
        if (incognito) return
        val lower = word.trim().lowercase()
        if (lower.length < 2 || !lower.all { it.isLetter() || it == '\'' }) return
        // The user kept this word on purpose: a fix they taught us for it no longer applies.
        if (personalFixes.remove(lower) != null) saveFixes()
        synchronized(lock) { if (data?.lexicon?.contains(lower) != true) learnLocked(lower) }
        scope.launch(Dispatchers.IO) {
            // Stored with enough uses to count as learned after a restart too.
            try { repeat(LEARN_AFTER) { userDb.insertOrIncrementWord(word.trim(), currentLanguage.name) } } catch (_: Exception) {}
        }
    }

    /** Tests: how many more times [word] must be typed before it is learned (0 = known). */
    fun timesUntilLearnedForTest(word: String): Int = synchronized(lock) {
        val l = word.lowercase()
        if (learned.containsKey(l) || data?.lexicon?.contains(l) == true) 0 else LEARN_AFTER - (pending[l] ?: 0)
    }

    fun onWordCommitted(word: String, previousWord: String? = null, previousWords: List<String>? = null) {
        if (incognito) return
        val trimmed = word.trim()
        if (trimmed.isEmpty() || trimmed.length > 32 || !trimmed.all { it.isLetter() || it == '\'' }) return
        val lower = trimmed.lowercase()
        val prevs = previousWords ?: listOfNotNull(previousWord)
        val ctxs = contexts(prevs).take(2) // one and two words of context (plus "<s>" at a sentence start)
        for (c in ctxs) addPersonal(c, lower, 1)
        if (trimmed.length >= 2) synchronized(lock) {
            if (data?.lexicon?.contains(lower) != true) {
                val times = (pending[lower] ?: 0) + 1
                // A word one or two letters away from a common word is probably a typo that
                // slipped through ("thnks", "becuase"): it needs many more uses before it's learned.
                val need = if (looksLikeTypo(lower)) LEARN_AFTER_TYPO else LEARN_AFTER
                if (learned.containsKey(lower) || times >= need) learnLocked(lower) else pending[lower] = times
            }
        }
        scope.launch(Dispatchers.IO) {
            if (trimmed.length >= 2) userDb.insertOrIncrementWord(trimmed, currentLanguage.name)
            for (c in ctxs) try { userDb.learnBigram(c, lower) } catch (_: Exception) {}
            if (++wordsSinceLastBackup >= 20) {
                wordsSinceLastBackup = 0
                UserDictionaryBackupHelper.backup(context, userDb)
            }
        }
    }

    /**
     * Spell checker for Proofread: the autocorrect decision for one word, given the words
     * before it (null = leave it). Text-replacement shortcuts are not expanded.
     */
    fun proofreadSpeller(): (String, List<String>) -> String? = { word, prev ->
        if (word.length < 2 || textReplacementManager.getReplacement(word) != null || isKnownWord(word)) null
        else getSuggestions(word, prev, autocorrectEnabled = true).takeIf { it.isAutocorrectCandidate && it.shortcutReplacement == null }
            ?.centerCandidate?.takeIf { it.isNotBlank() && !it.equals(word, true) }
    }

    /** Spelling suggestions for a word under the cursor (tap-to-fix callout). */
    fun getFuzzySuggestions(word: String, limit: Int = 3): List<String> {
        val lower = word.lowercase().trim()
        val d = data ?: return emptyList()
        if (lower.isEmpty()) return emptyList()
        return (d.lexicon.lookup(lower, 2, limit + 2) + learnedLookup(lower))
            .filter { it.distance > 0 }
            .sortedWith(compareBy<SymSpellLexicon.Suggestion> { it.distance }.thenByDescending { it.count })
            .map { applyCasing(it.term, word) }.distinct().take(limit)
    }

    companion object {
        /** Word list file for a language (null = none). */
        fun wordListFor(language: LanguageLayout): String? = when (language) {
            LanguageLayout.QWERTY, LanguageLayout.ENGLISH_IN -> "en_words.txt"
            LanguageLayout.SPANISH -> "es_words.txt"
            LanguageLayout.AZERTY -> "fr_words.txt"
            LanguageLayout.QWERTZ -> "de_words.txt"
            LanguageLayout.CYRILLIC -> "ru_words.txt"
            LanguageLayout.ITALIAN -> "it_words.txt"
            LanguageLayout.PORTUGUESE -> "pt_words.txt"
            LanguageLayout.DUTCH -> "nl_words.txt"
            LanguageLayout.POLISH -> "pl_words.txt"
            LanguageLayout.SWEDISH -> "sv_words.txt"
            LanguageLayout.NORWEGIAN -> "no_words.txt"
            LanguageLayout.DANISH -> "da_words.txt"
            LanguageLayout.TURKISH -> "tr_words.txt"
            LanguageLayout.INDONESIAN -> "id_words.txt"
            LanguageLayout.UKRAINIAN -> "uk_words.txt"
            LanguageLayout.ARABIC -> "ar_words.txt"
            else -> null
        }

        /** Benchmarks: compare with the 1.5.8 behaviour (no predictions outside English). */
        @Volatile var multilingualPredictionsOff = false

        /** Downloads a keyboard language needs (tiny APK): its word list or CJK converter. */
        fun packsFor(language: LanguageLayout): List<String> = when (language) {
            LanguageLayout.JAPANESE -> listOf("dictionaries/ja_kana.txt")
            LanguageLayout.CHINESE_PINYIN -> listOf("dictionaries/zh_pinyin.txt")
            else -> wordListFor(language)?.takeIf { !it.startsWith("en_") }
                ?.let { listOf("dictionaries/$it", "dictionaries/" + it.replace("_words.txt", "_ngrams.txt")) } ?: emptyList()
        }


        /** How messages usually start (rough shares), for sentence-start predictions. */
        val CHAT_STARTS: Map<String, Double> = linkedMapOf(
            "i" to 0.14, "i'm" to 0.05, "hey" to 0.05, "the" to 0.04, "thanks" to 0.035, "ok" to 0.03,
            "yes" to 0.025, "what" to 0.03, "can" to 0.025, "so" to 0.02, "how" to 0.025, "it's" to 0.02,
            "we" to 0.025, "you" to 0.02, "that's" to 0.015, "sorry" to 0.015, "please" to 0.012, "did" to 0.015,
            "do" to 0.015, "let's" to 0.012, "just" to 0.012, "no" to 0.015, "hi" to 0.015, "is" to 0.012, "are" to 0.012
        )

        @Volatile private var sharedInstance: DictionaryEngine? = null

        /** One engine per process: the keyboard and the system spell checker share it. */
        fun shared(context: Context): DictionaryEngine = sharedInstance?.takeIf { it.appContext === context.applicationContext } ?: synchronized(this) {
            sharedInstance?.takeIf { it.appContext === context.applicationContext } ?: DictionaryEngine(context.applicationContext).also {
                it.setLanguage(LanguageLayout.QWERTY)
                sharedInstance = it
            }
        }

        /** Corpus-scale count given to a word each time the user types it. */
        private const val USER_WORD_COUNT = 200_000L
        /** Times a new word must be typed before it's learned (iOS learns after a few uses). */
        const val LEARN_AFTER = 3
        /** Uses before a typo-looking word is learned (see looksLikeTypo). */
        const val LEARN_AFTER_TYPO = 7
        private const val MAX_PERSONAL_CONTEXTS = 30_000

        private val CONTRACTIONS = mapOf(
            "dont" to "don't", "cant" to "can't", "wont" to "won't", "im" to "I'm", "ive" to "I've",
            "ill" to "I'll", "youre" to "you're", "theyre" to "they're", "isnt" to "isn't", "arent" to "aren't",
            "didnt" to "didn't", "doesnt" to "doesn't", "wasnt" to "wasn't", "werent" to "weren't",
            "couldnt" to "couldn't", "shouldnt" to "shouldn't", "wouldnt" to "wouldn't", "havent" to "haven't",
            "hasnt" to "hasn't", "hadnt" to "hadn't", "thats" to "that's", "whats" to "what's",
            "theres" to "there's", "heres" to "here's", "youve" to "you've", "youll" to "you'll",
            "theyve" to "they've", "weve" to "we've", "shes" to "she's", "hes" to "he's", "itll" to "it'll",
            "lets" to "let's", "ain't" to "ain't", "aint" to "ain't", "yall" to "y'all", "id" to "I'd", "iam" to "I am"
        )
    }
}
