package com.shahaabapps.obscura.similar

import java.text.Normalizer

/**
 * Turns typed words into the numbers the text model reads, exactly as CLIP's own tokenizer does:
 * lower-case, split into words, numbers and punctuation, then each piece is broken into the
 * longest known fragments by byte-pair merges. Free of Android so it can be unit-tested.
 *
 * Only the merge list is needed: CLIP's vocabulary is the 256 byte characters, the same with an
 * end-of-word mark, every merge in order, then the start and end tokens.
 */
class ClipTokenizer(merges: List<String>) {

    private val byteChar: Array<String>
    private val ranks = HashMap<Pair<String, String>, Int>(merges.size * 2)
    private val vocab = HashMap<String, Int>(merges.size * 2 + 1024)

    init {
        // GPT-2's printable stand-ins for raw bytes, so merges never see a space or control byte.
        val printable = (('!'.code..'~'.code) + ('¡'.code..'¬'.code) + ('®'.code..'ÿ'.code)).toMutableList()
        val chars = printable.toMutableList()
        var n = 0
        for (b in 0 until 256) if (b !in printable) { printable += b; chars += 256 + n; n++ }
        byteChar = Array(256) { "" }
        printable.forEachIndexed { i, b -> byteChar[b] = String(Character.toChars(chars[i])) }

        val ordered = printable.map { byteChar[it] }
        var id = 0
        for (c in ordered) vocab[c] = id++
        for (c in ordered) vocab["$c</w>"] = id++
        merges.forEachIndexed { rank, line ->
            val space = line.indexOf(' ')
            val a = line.substring(0, space)
            val b = line.substring(space + 1)
            ranks[a to b] = rank
            vocab[a + b] = id++
        }
        check(id == START) { "Unexpected merge list: $id tokens" }
    }

    /**
     * [text] as [CONTEXT] token ids: start, the words, end, then padding. Words that don't fit
     * are cut. Also returns where the end token is, which is the position the model reads from.
     */
    fun encode(text: String): Encoded {
        val ids = IntArray(CONTEXT)
        ids[0] = START
        var at = 1
        val clean = Normalizer.normalize(text, Normalizer.Form.NFC).trim().replace(SPACES, " ").lowercase()
        outer@ for (match in PATTERN.findAll(clean)) {
            for (token in bpe(match.value)) {
                if (at == CONTEXT - 1) break@outer
                ids[at++] = token
            }
        }
        ids[at] = END
        return Encoded(ids, at)
    }

    class Encoded(val ids: IntArray, val end: Int)

    // No cache: typed words are not kept in memory once encoded.
    private fun bpe(piece: String): List<Int> = run {
        val bytes = piece.toByteArray(Charsets.UTF_8)
        val word = ArrayList<String>(bytes.size)
        for (b in bytes) word += byteChar[b.toInt() and 0xFF]
        word[word.lastIndex] = word.last() + "</w>"
        while (word.size > 1) {
            var best = -1
            var bestRank = Int.MAX_VALUE
            for (i in 0 until word.size - 1) {
                val r = ranks[word[i] to word[i + 1]] ?: continue
                if (r < bestRank) { bestRank = r; best = i }
            }
            if (best < 0) break
            // Merge every occurrence of the winning pair, left to right, as CLIP does.
            val a = word[best]
            val b = word[best + 1]
            var i = 0
            while (i < word.size - 1) {
                if (word[i] == a && word[i + 1] == b) { word[i] = a + b; word.removeAt(i + 1) }
                i++
            }
        }
        word.mapNotNull { vocab[it] }
    }

    companion object {
        const val CONTEXT = 77
        const val START = 49406
        const val END = 49407
        private val SPACES = Regex("\\s+")
        private val PATTERN = Regex(
            "<\\|startoftext\\|>|<\\|endoftext\\|>|'s|'t|'re|'ve|'m|'ll|'d|[\\p{L}]+|[\\p{N}]|[^\\s\\p{L}\\p{N}]+",
            RegexOption.IGNORE_CASE,
        )
    }
}
