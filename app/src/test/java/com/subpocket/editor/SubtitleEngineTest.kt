package com.subpocket.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleEngineTest {

    @Test
    fun parseAndSerializeAss_preservesEventsAndStyles() {
        val sample = """
            [Script Info]
            Title: Test

            [V4+ Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
            Style: Default,Arial,58,&H00FFFFFF,&H000000FF,&H00000000,&H80000000,-1,0,0,0,100,100,0,0,1,2.5,1,2,30,30,35,162

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:03.50,Default,Ali,0,0,0,,Merhaba, dünya!
        """.trimIndent()

        val doc = SubtitleEngine.parseAss(sample)
        assertEquals(1, doc.events.size)
        assertEquals(1000L, doc.events[0].startMs)
        assertEquals(3500L, doc.events[0].endMs)
        assertEquals("Ali", doc.events[0].name)

        val out = SubtitleEngine.serializeAss(doc)
        assertTrue(out.contains("Dialogue: 0,0:00:01.00,0:00:03.50,Default,Ali,0,0,0,,Merhaba, dünya!"))
    }

    @Test
    fun shiftFpsAndOverlaps_workCorrectly() {
        val doc = SubtitleEngine.parseSrt(
            """
            1
            00:00:01,000 --> 00:00:04,000
            Birinci satır

            2
            00:00:03,000 --> 00:00:05,000
            İkinci satır
            """.trimIndent()
        )
        val fixed = SubtitleEngine.fixOverlaps(doc)
        assertEquals(1, fixed)
        assertEquals(3000L, doc.events[0].endMs)

        SubtitleEngine.shiftTimes(doc, 500L)
        assertEquals(1500L, doc.events[0].startMs)
        assertEquals(5500L, doc.events[1].endMs)
    }

    @Test
    fun fixTurkishMojibake_repairsBrokenChars() {
        val doc = SubtitleEngine.parseSrt("1\n00:00:01,000 --> 00:00:02,000\nþimdi ðidiyoruz ýþýk\n")
        val count = SubtitleEngine.fixTurkishMojibake(doc)
        assertEquals(1, count)
        assertEquals("şimdi ğidiyoruz ışık", doc.events[0].text)
    }
}
