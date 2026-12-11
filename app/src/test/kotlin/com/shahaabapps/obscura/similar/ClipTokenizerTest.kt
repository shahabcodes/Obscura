package com.shahaabapps.obscura.similar

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** The Kotlin tokenizer must give exactly the ids CLIP's own tokenizer gives. */
class ClipTokenizerTest {

    private val tokenizer = ClipTokenizer(File("src/main/assets/models/clip_merges.txt").readLines().filter { it.isNotBlank() })

    /** Expected ids from the Hugging Face CLIP tokenizer the model shipped with. */
    private val expected = listOf(
        "a dog on the beach" to listOf(49406, 320, 1929, 525, 518, 2117, 49407),
        "Receipt" to listOf(49406, 30479, 49407),
        "PASSPORT photo!!" to listOf(49406, 14739, 1125, 748, 49407),
        "sunset over mountains, 2024" to listOf(49406, 3424, 962, 5873, 267, 273, 271, 273, 275, 49407),
        "it's my cat's toy" to listOf(49406, 585, 568, 607, 2368, 568, 5988, 49407),
        "  lots   of\tspaces \n" to listOf(49406, 2958, 539, 9006, 49407),
        "café naïve résumé" to listOf(49406, 15304, 1097, 35689, 563, 29106, 7054, 4166, 49407),
        "東京の夜" to listOf(49406, 48338, 21078, 105, 21575, 23170, 506, 49407),
        "😀 party" to listOf(49406, 7334, 1580, 49407),
        "e-mail @ home #1" to listOf(49406, 324, 268, 2614, 287, 1137, 258, 272, 49407),
        "don't" to listOf(49406, 847, 713, 49407),
        "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx" to listOf(49406, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 32035, 22819, 49407),
        "a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b a b " to listOf(49406, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 321, 320, 49407),
    )

    @Test
    fun matchesTheReferenceTokenizer() {
        for ((text, ids) in expected) {
            val encoded = tokenizer.encode(text)
            assertEquals(text, ids, encoded.ids.take(encoded.end + 1))
            assertEquals(text, ids.size - 1, encoded.end)
            // The rest is padding, which the model never reads.
            assert(encoded.ids.drop(encoded.end + 1).all { it == 0 })
        }
    }

    @Test
    fun nothingTypedIsJustStartAndEnd() {
        val encoded = tokenizer.encode("   ")
        assertEquals(listOf(ClipTokenizer.START, ClipTokenizer.END), encoded.ids.take(2))
        assertEquals(1, encoded.end)
    }
}
