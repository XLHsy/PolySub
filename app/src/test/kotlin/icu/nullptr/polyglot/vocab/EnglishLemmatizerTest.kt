package icu.nullptr.polyglot.vocab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EnglishLemmatizerTest {
    @Test
    fun `silent-e verbs and irregulars lemmatize accurately`() {
        assertEquals("increase", EnglishLemmatizer.primaryLemma("increased"))
        assertEquals("release", EnglishLemmatizer.primaryLemma("released"))
        assertEquals("suppose", EnglishLemmatizer.primaryLemma("supposed"))
        assertEquals("compromise", EnglishLemmatizer.primaryLemma("compromised"))
        assertEquals("base", EnglishLemmatizer.primaryLemma("based"))
        assertEquals("close", EnglishLemmatizer.primaryLemma("closing"))
        assertEquals("focus", EnglishLemmatizer.primaryLemma("focused"))
        assertEquals("take", EnglishLemmatizer.primaryLemma("took"))
        assertEquals("study", EnglishLemmatizer.primaryLemma("studied"))
        assertEquals("stop", EnglishLemmatizer.primaryLemma("stopped"))
        assertEquals("movie", EnglishLemmatizer.primaryLemma("movies"))
    }

    @Test
    fun `invariants and multi-word phrases stay intact`() {
        assertEquals("series", EnglishLemmatizer.primaryLemma("series"))
        assertEquals("unprecedented", EnglishLemmatizer.primaryLemma("unprecedented"))
        assertEquals("take for granted", EnglishLemmatizer.primaryLemma("take for granted"))
        assertTrue("take" in EnglishLemmatizer.candidates("taken"))
    }
}
