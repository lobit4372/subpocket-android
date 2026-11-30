package com.subpocket.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleEngineTest {

    @Test
    fun parseAndSerializeAss_preservesAllSectionsAndCommas() {
        val sample = """
            [Script Info]
            Title: Nisekoi Test
            PlayResX: 1920
            PlayResY: 1080

            [Aegisub Project Garbage]
            Last Style Storage: Default
            Video File: test.mkv

            [V4+ Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
            Style: Default,Arial,58,&H00FFFFFF,&H000000FF,&H00000000,&H80000000,-1,0,0,0,100,100,0,0,1,2.5,1,2,30,30,35,162

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:03.50,Default,Ali,0,0,0,,Merhaba, dünya, nasılsın?
            Comment: 0,0:00:04.00,0:00:05.00,Default,,0,0,0,,Bu bir yorumdur
        """.trimIndent()

        val doc = SubtitleEngine.parseAss(sample)
        assertEquals(2, doc.events.size)
        assertEquals(1, doc.otherSections.size)
        assertEquals("Aegisub Project Garbage", doc.otherSections[0].name)
        assertFalse(doc.events[0].comment)
        assertTrue(doc.events[1].comment)
        assertEquals("Merhaba, dünya, nasılsın?", doc.events[0].text)

        val out = SubtitleEngine.serializeAss(doc)
        assertTrue(out.contains("[Aegisub Project Garbage]"))
        assertTrue(out.contains("Video File: test.mkv"))
        assertTrue(out.contains("Dialogue: 0,0:00:01.00,0:00:03.50,Default,Ali,0,0,0,,Merhaba, dünya, nasılsın?"))
        assertTrue(out.contains("Comment: 0,0:00:04.00,0:00:05.00,Default,,0,0,0,,Bu bir yorumdur"))
    }

    @Test
    fun parseSrtAndVtt_andSerializeBoth() {
        val srt = """
            1
            00:00:01,500 --> 00:00:04,250
            <i>İlk satır</i>
            İkinci satır
        """.trimIndent()
        val doc = SubtitleEngine.parseSrtOrVtt(srt)
        assertEquals(1, doc.events.size)
        assertEquals(1500L, doc.events[0].startMs)
        assertEquals(4250L, doc.events[0].endMs)
        assertEquals("{\\i1}İlk satır{\\i0}\\Nİkinci satır", doc.events[0].text)

        val vttOut = SubtitleEngine.serializeVtt(doc)
        assertTrue(vttOut.startsWith("WEBVTT"))
        assertTrue(vttOut.contains("00:00:01.500 --> 00:00:04.250"))
        assertTrue(vttOut.contains("İlk satır\nİkinci satır"))

        val vttIn = """
            WEBVTT

            00:01.000 --> 00:03.500
            Kısa zaman formatı
        """.trimIndent()
        val vttDoc = SubtitleEngine.parseSrtOrVtt(vttIn)
        assertEquals(1000L, vttDoc.events[0].startMs)
        assertEquals(3500L, vttDoc.events[0].endMs)
    }

    @Test
    fun cpsCalculation_ignoresAssTagsAndNewlines() {
        val ev = SubtitleEvent(
            startMs = 0L,
            endMs = 2000L,
            text = "{\\an8}{\\i1}Merhaba\\NTest{\\i0}"
        )
        // "MerhabaTest" = 11 chars / 2s = 5.5 CPS
        assertEquals(5.5, SubtitleEngine.calcCps(ev), 0.01)
    }

    @Test
    fun shiftTimes_supportsAllFromSelectedAndClampsZero() {
        val doc = SubtitleEngine.parseSrt(
            """
            1
            00:00:00,200 --> 00:00:01,000
            A

            2
            00:00:02,000 --> 00:00:03,000
            B

            3
            00:00:04,000 --> 00:00:05,000
            C
            """.trimIndent()
        )
        SubtitleEngine.shiftTimes(doc, -500L, target = "both", onlyIndex = 0)
        assertEquals(0L, doc.events[0].startMs)
        assertEquals(500L, doc.events[0].endMs)
        assertEquals(2000L, doc.events[1].startMs)

        SubtitleEngine.shiftTimes(doc, 1000L, target = "start", selectedIndices = setOf(1, 2))
        assertEquals(3000L, doc.events[1].startMs)
        assertEquals(3000L, doc.events[1].endMs)
        assertEquals(5000L, doc.events[2].startMs)
    }

    @Test
    fun convertFps_scalesTimestampsAccurately() {
        val doc = SubtitleEngine.parseSrt("1\n00:01:40,000 --> 00:01:50,000\nFPS test\n")
        SubtitleEngine.convertFps(doc, 25.0, 50.0)
        assertEquals(50000L, doc.events[0].startMs)
        assertEquals(55000L, doc.events[0].endMs)
    }

    @Test
    fun sortOverlapsAndShortLineDetection_workCorrectly() {
        val doc = SubtitleEngine.parseSrt(
            """
            1
            00:00:05,000 --> 00:00:06,000
            Geç

            2
            00:00:01,000 --> 00:00:04,000
            Erken

            3
            00:00:03,500 --> 00:00:03,700
            Kısa
            """.trimIndent()
        )
        SubtitleEngine.sortEventsByTime(doc)
        assertEquals("Erken", doc.events[0].text)
        assertEquals("Kısa", doc.events[1].text)
        assertEquals("Geç", doc.events[2].text)

        val overlaps = SubtitleEngine.findOverlaps(doc)
        assertEquals(setOf(0, 1), overlaps)

        val shorts = SubtitleEngine.findShortLines(doc, 500L)
        assertEquals(setOf(1), shorts)

        val fixed = SubtitleEngine.fixOverlaps(doc)
        assertEquals(1, fixed)
        assertEquals(3500L, doc.events[0].endMs)
    }

    @Test
    fun turkishMojibakeCleanSpacesAndFindReplace_workCorrectly() {
        val doc = SubtitleEngine.parseSrt(
            """
            1
            00:00:01,000 --> 00:00:02,000
            þimdi   Ã§ok   güzel

            2
            00:00:03,000 --> 00:00:04,000
            ðeçmiþ  olsun
            """.trimIndent()
        )
        assertEquals(2, SubtitleEngine.fixTurkishMojibake(doc))
        assertEquals(2, SubtitleEngine.cleanSpaces(doc))
        assertEquals("şimdi çok güzel", doc.events[0].text)
        assertEquals("ğeçmiş olsun", doc.events[1].text)

        assertEquals(1, SubtitleEngine.findAndReplace(doc, "güzel", "harika", isRegex = false, caseSensitive = false))
        assertEquals("şimdi çok harika", doc.events[0].text)

        // Invalid regex should return -1 cleanly, never throw
        assertEquals(-1, SubtitleEngine.findAndReplace(doc, "[invalid(", "x", isRegex = true, caseSensitive = false))
    }

    @Test
    fun splitMergeBatchOpsAndCloneStyle_workCorrectly() {
        val doc = SubtitleEngine.parseSrt(
            """
            1
            00:00:01,000 --> 00:00:05,000
            Bir

            2
            00:00:06,000 --> 00:00:08,000
            İki
            """.trimIndent()
        )
        assertTrue(SubtitleEngine.splitEvent(doc, 0))
        assertEquals(3, doc.events.size)
        assertEquals(3000L, doc.events[0].endMs)
        assertEquals(3000L, doc.events[1].startMs)

        assertTrue(SubtitleEngine.mergeWithNext(doc, 0))
        assertEquals(2, doc.events.size)
        assertEquals("Bir\\NBir", doc.events[0].text)

        assertEquals(2, SubtitleEngine.batchSetStyle(doc, setOf(0, 1), "Baslik"))
        assertEquals("Baslik", doc.events[1].style)

        assertEquals(1, SubtitleEngine.batchSetComment(doc, setOf(1), true))
        assertTrue(doc.events[1].comment)

        assertEquals(1, SubtitleEngine.batchDelete(doc, setOf(1)))
        assertEquals(1, doc.events.size)

        val newStyleIdx = SubtitleEngine.cloneStyle(doc, 0)
        assertEquals(1, newStyleIdx)
        assertEquals("Default_Kopya", doc.styles[1].fields["Name"])
    }

    @Test
    fun batchReplacePlainText_preservesPosAndInlineTags() {
        val doc = AssDocument(
            scriptInfo = mutableListOf("PlayResX: 1280", "PlayResY: 720"),
            events = mutableListOf(
                SubtitleEvent(startMs = 0L, endMs = 100L, text = "{\\pos(100,200)}Chapter 1"),
                SubtitleEvent(startMs = 100L, endMs = 200L, text = "{\\pos(105,205)\\fad(50,0)}Chapter 1"),
                SubtitleEvent(startMs = 200L, endMs = 400L, text = "{\\i1}Chapter 1{\\i0}"),
                SubtitleEvent(startMs = 500L, endMs = 900L, text = "Farklı satır")
            )
        )
        val (rx, ry) = SubtitleEngine.extractPlayRes(doc)
        assertEquals(1280, rx)
        assertEquals(720, ry)

        val changed = SubtitleEngine.batchReplacePlainText(doc, setOf(0, 1, 2), "Bölüm 1")
        assertEquals(3, changed)
        assertEquals("{\\pos(100,200)}Bölüm 1", doc.events[0].text)
        assertEquals("{\\pos(105,205)\\fad(50,0)}Bölüm 1", doc.events[1].text)
        assertEquals("{\\i1}Bölüm 1{\\i0}", doc.events[2].text)
        assertEquals("Farklı satır", doc.events[3].text)
        assertTrue(SubtitleEngine.hasEffectTags(doc.events[0].text))
    }

    @Test
    fun mergeConsecutiveDuplicates_andGroupsJson_workCorrectly() {
        val doc = AssDocument(
            events = mutableListOf(
                SubtitleEvent(startMs = 0L, endMs = 500L, style = "Sign", text = "Kafe"),
                SubtitleEvent(startMs = 500L, endMs = 1000L, style = "Sign", text = "Kafe"),
                SubtitleEvent(startMs = 1050L, endMs = 1500L, style = "Sign", text = "Kafe"),
                SubtitleEvent(startMs = 2000L, endMs = 3000L, style = "Default", text = "{\\pos(10,20)}Aynı"),
                SubtitleEvent(startMs = 3000L, endMs = 4000L, style = "Default", text = "{\\pos(30,40)}Aynı")
            )
        )
        val groupsJson = SubtitleEngine.getGroupsJson(doc, "plainText")
        assertTrue(groupsJson.contains("\"plainText\":\"Kafe\""))
        assertTrue(groupsJson.contains("\"count\":3"))
        assertTrue(groupsJson.contains("\"plainText\":\"Aynı\""))

        val merged = SubtitleEngine.mergeConsecutiveDuplicates(doc)
        assertEquals(2, merged)
        assertEquals(3, doc.events.size)
        assertEquals(0L, doc.events[0].startMs)
        assertEquals(1500L, doc.events[0].endMs)
    }
}
