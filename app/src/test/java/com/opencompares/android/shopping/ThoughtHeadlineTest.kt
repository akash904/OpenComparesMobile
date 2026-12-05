package com.opencompares.android.shopping

import com.opencompares.android.chatgpt.SseParser
import com.opencompares.android.chatgpt.StreamEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ThoughtHeadlineTest {

    @Test
    fun newestTitleIsShown() {
        val summary = "**Planning the searches**\n\nI'll search every site.\n\n**Comparing butter packs**\n\nThe 100 g packs differ."
        assertEquals("Comparing butter packs", ThoughtHeadline.of(summary))
    }

    @Test
    fun aTitleStillComingInIsNotShown() {
        assertEquals("Planning the searches", ThoughtHeadline.of("**Planning the searches**\n\nI'll search.\n\n**Compar"))
    }

    @Test
    fun withoutTitlesTheFirstSentenceOfTheNewestParagraph() {
        assertEquals("Looking for 100 g Amul butter on each site", ThoughtHeadline.of("Looking for 100 g Amul butter on each site. Then I compare."))
        assertNull(ThoughtHeadline.of("Look"))
        assertNull(ThoughtHeadline.of(""))
    }

    @Test
    fun summaryEventsAreRead() {
        val parser = SseParser()
        fun event(json: String): StreamEvent? {
            parser.feed("data: $json")
            return parser.feed("")
        }
        assertEquals(StreamEvent.ThinkingDelta("\n\n"), event("""{"type":"response.reasoning_summary_part.added"}"""))
        assertEquals(StreamEvent.ThinkingDelta("**Plan**"), event("""{"type":"response.reasoning_summary_text.delta","delta":"**Plan**"}"""))
    }
}
