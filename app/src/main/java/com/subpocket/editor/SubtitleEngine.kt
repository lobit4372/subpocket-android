package com.subpocket.editor

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.roundToLong

data class SubtitleEvent(
    var comment: Boolean = false,
    var layer: String = "0",
    var startMs: Long = 0L,
    var endMs: Long = 0L,
    var style: String = "Default",
    var name: String = "",
    var marginL: String = "0",
    var marginR: String = "0",
    var marginV: String = "0",
    var effect: String = "",
    var text: String = ""
)

data class AssStyle(
    var fields: MutableMap<String, String>
)

data class OtherSection(
    val name: String,
    val lines: MutableList<String>
)

data class AssDocument(
    val scriptInfo: MutableList<String> = mutableListOf(),
    val otherSections: MutableList<OtherSection> = mutableListOf(),
    var styleFormat: List<String> = DEFAULT_STYLE_FORMAT,
    val styles: MutableList<AssStyle> = mutableListOf(),
    var eventFormat: List<String> = DEFAULT_EVENT_FORMAT,
    val events: MutableList<SubtitleEvent> = mutableListOf()
) {
    companion object {
        val DEFAULT_STYLE_FORMAT = listOf(
            "Name", "Fontname", "Fontsize", "PrimaryColour", "SecondaryColour",
            "OutlineColour", "BackColour", "Bold", "Italic", "Underline", "StrikeOut",
            "ScaleX", "ScaleY", "Spacing", "Angle", "BorderStyle", "Outline",
            "Shadow", "Alignment", "MarginL", "MarginR", "MarginV", "Encoding"
        )
        val DEFAULT_EVENT_FORMAT = listOf(
            "Layer", "Start", "End", "Style", "Name", "MarginL", "MarginR", "MarginV", "Effect", "Text"
        )
    }
}

object SubtitleEngine {

    fun defaultStyle(name: String = "Default"): AssStyle {
        val map = linkedMapOf(
            "Name" to name, "Fontname" to "Arial", "Fontsize" to "58",
            "PrimaryColour" to "&H00FFFFFF", "SecondaryColour" to "&H000000FF",
            "OutlineColour" to "&H00000000", "BackColour" to "&H80000000",
            "Bold" to "-1", "Italic" to "0", "Underline" to "0", "StrikeOut" to "0",
            "ScaleX" to "100", "ScaleY" to "100", "Spacing" to "0", "Angle" to "0",
            "BorderStyle" to "1", "Outline" to "2.5", "Shadow" to "1", "Alignment" to "2",
            "MarginL" to "30", "MarginR" to "30", "MarginV" to "35", "Encoding" to "162"
        )
        return AssStyle(map)
    }

    fun parseAssTime(s: String): Long {
        val m = Regex("""^(\d+):(\d{1,2}):(\d{1,2})[.,](\d{1,3})$""").find(s.trim()) ?: return 0L
        val (hStr, minStr, secStr, fracStr) = m.destructured
        val h = hStr.toLong()
        val min = minStr.toLong()
        val sec = secStr.toLong()
        val frac = if (fracStr.length == 2) fracStr.toLong() * 10L else fracStr.padEnd(3, '0').toLong()
        return ((h * 3600L) + (min * 60L) + sec) * 1000L + frac
    }

    fun formatAssTime(msInput: Long): String {
        val ms = max(0L, msInput)
        val h = ms / 3600000L
        val min = (ms % 3600000L) / 60000L
        val sec = (ms % 60000L) / 1000L
        val cs = (ms % 1000L) / 10L
        return "%d:%02d:%02d.%02d".format(h, min, sec, cs)
    }

    fun formatSrtTime(msInput: Long): String {
        val ms = max(0L, msInput)
        val h = ms / 3600000L
        val min = (ms % 3600000L) / 60000L
        val sec = (ms % 60000L) / 1000L
        val rem = ms % 1000L
        return "%02d:%02d:%02d,%03d".format(h, min, sec, rem)
    }

    fun parseAss(text: String): AssDocument {
        val doc = AssDocument()
        val lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n")
        var section = ""
        var currentOther: OtherSection? = null

        for (raw in lines) {
            val trimmed = raw.trim()
            val secMatch = Regex("""^\[(.+)]$""").find(trimmed)
            if (secMatch != null) {
                section = secMatch.groupValues[1]
                currentOther = if (section !in listOf("Script Info", "V4+ Styles", "Events")) {
                    OtherSection(section, mutableListOf()).also { doc.otherSections.add(it) }
                } else {
                    null
                }
                continue
            }

            when (section) {
                "", "Script Info" -> {
                    if (raw.isNotEmpty() || doc.scriptInfo.isNotEmpty()) {
                        doc.scriptInfo.add(raw)
                    }
                }
                "V4+ Styles" -> {
                    if (trimmed.startsWith("Format:")) {
                        doc.styleFormat = trimmed.substring(7).split(",").map { it.trim() }
                    } else if (trimmed.startsWith("Style:")) {
                        val vals = trimmed.substring(6).split(",")
                        val map = linkedMapOf<String, String>()
                        doc.styleFormat.forEachIndexed { i, k ->
                            map[k] = vals.getOrElse(i) { "" }.trim()
                        }
                        doc.styles.add(AssStyle(map))
                    }
                }
                "Events" -> {
                    if (trimmed.startsWith("Format:")) {
                        doc.eventFormat = trimmed.substring(7).split(",").map { it.trim() }
                    } else if (trimmed.startsWith("Dialogue:") || trimmed.startsWith("Comment:")) {
                        val isComment = trimmed.startsWith("Comment:")
                        val rest = trimmed.substring(if (isComment) 8 else 9).trimStart()
                        val parts = mutableListOf<String>()
                        var startIdx = 0
                        for (i in 0 until doc.eventFormat.size - 1) {
                            val comma = rest.indexOf(',', startIdx)
                            if (comma == -1) break
                            parts.add(rest.substring(startIdx, comma).trim())
                            startIdx = comma + 1
                        }
                        parts.add(if (startIdx <= rest.length) rest.substring(startIdx) else "")

                        val map = mutableMapOf<String, String>()
                        doc.eventFormat.forEachIndexed { i, k ->
                            map[k] = parts.getOrElse(i) { "" }
                        }
                        doc.events.add(
                            SubtitleEvent(
                                comment = isComment,
                                layer = map["Layer"] ?: "0",
                                startMs = parseAssTime(map["Start"] ?: "0:00:00.00"),
                                endMs = parseAssTime(map["End"] ?: "0:00:00.00"),
                                style = map["Style"] ?: "Default",
                                name = map["Name"] ?: "",
                                marginL = map["MarginL"] ?: "0",
                                marginR = map["MarginR"] ?: "0",
                                marginV = map["MarginV"] ?: "0",
                                effect = map["Effect"] ?: "",
                                text = map["Text"] ?: ""
                            )
                        )
                    }
                }
                else -> currentOther?.lines?.add(raw)
            }
        }

        if (doc.styles.isEmpty()) {
            doc.styles.add(defaultStyle("Default"))
        }
        return doc
    }

    fun parseSrt(text: String): AssDocument {
        val doc = AssDocument(
            scriptInfo = mutableListOf(
                "; Script generated by SubPocket",
                "ScriptType: v4.00+",
                "PlayResX: 1920",
                "PlayResY: 1080"
            ),
            styles = mutableListOf(defaultStyle("Default"))
        )
        val blocks = text.replace("\r\n", "\n").replace("\r", "\n").trim().split(Regex("""\n\s*\n"""))
        val timeRegex = Regex("""(\d{1,2}:\d{2}:\d{2}[.,]\d{1,3})\s*-->\s*(\d{1,2}:\d{2}:\d{2}[.,]\d{1,3})""")

        for (block in blocks) {
            val lines = block.split("\n")
            if (lines.size < 2) continue
            val timeLineIdx = if (lines[0].contains("-->")) 0 else 1
            val m = timeRegex.find(lines.getOrElse(timeLineIdx) { "" }) ?: continue
            val startMs = parseAssTime(m.groupValues[1].replace(',', '.'))
            val endMs = parseAssTime(m.groupValues[2].replace(',', '.'))
            val body = lines.drop(timeLineIdx + 1).joinToString("\\N")
            doc.events.add(
                SubtitleEvent(
                    startMs = startMs,
                    endMs = endMs,
                    text = body
                )
            )
        }
        return doc
    }

    fun serializeAss(doc: AssDocument): String {
        val sb = StringBuilder()
        sb.append("[Script Info]\n")
        doc.scriptInfo.forEach { sb.append(it).append('\n') }
        sb.append('\n')

        for (sec in doc.otherSections) {
            sb.append('[').append(sec.name).append("]\n")
            sec.lines.forEach { sb.append(it).append('\n') }
            sb.append('\n')
        }

        sb.append("[V4+ Styles]\n")
        sb.append("Format: ").append(doc.styleFormat.joinToString(", ")).append('\n')
        for (st in doc.styles) {
            sb.append("Style: ").append(doc.styleFormat.joinToString(",") { st.fields[it] ?: "" }).append('\n')
        }
        sb.append('\n')

        sb.append("[Events]\n")
        sb.append("Format: ").append(doc.eventFormat.joinToString(", ")).append('\n')
        for (ev in doc.events) {
            val prefix = if (ev.comment) "Comment: " else "Dialogue: "
            val row = doc.eventFormat.joinToString(",") { col ->
                when (col) {
                    "Layer" -> ev.layer
                    "Start" -> formatAssTime(ev.startMs)
                    "End" -> formatAssTime(ev.endMs)
                    "Style" -> ev.style
                    "Name" -> ev.name
                    "MarginL" -> ev.marginL
                    "MarginR" -> ev.marginR
                    "MarginV" -> ev.marginV
                    "Effect" -> ev.effect
                    "Text" -> ev.text
                    else -> ""
                }
            }
            sb.append(prefix).append(row).append('\n')
        }
        return sb.toString()
    }

    fun serializeSrt(doc: AssDocument): String {
        val sb = StringBuilder()
        var idx = 1
        val tagRegex = Regex("""\{[^}]*\}""")
        for (ev in doc.events) {
            if (ev.comment) continue
            val clean = ev.text
                .replace(tagRegex, "")
                .replace("\\N", "\n")
                .replace("\\n", "\n")
                .replace("\\h", " ")
            if (idx > 1) sb.append("\n\n")
            sb.append(idx).append('\n')
                .append(formatSrtTime(ev.startMs)).append(" --> ").append(formatSrtTime(ev.endMs)).append('\n')
                .append(clean)
            idx++
        }
        return sb.append('\n').toString()
    }

    fun shiftTimes(doc: AssDocument, deltaMs: Long, target: String = "both", fromIndex: Int = 0, onlyIndex: Int? = null) {
        doc.events.forEachIndexed { idx, ev ->
            if (onlyIndex != null && idx != onlyIndex) return@forEachIndexed
            if (onlyIndex == null && idx < fromIndex) return@forEachIndexed
            if (target == "both" || target == "start") ev.startMs = max(0L, ev.startMs + deltaMs)
            if (target == "both" || target == "end") ev.endMs = max(0L, ev.endMs + deltaMs)
        }
    }

    fun convertFps(doc: AssDocument, fromFps: Double, toFps: Double) {
        if (fromFps <= 0.0 || toFps <= 0.0) return
        val ratio = fromFps / toFps
        doc.events.forEach { ev ->
            ev.startMs = (ev.startMs * ratio).roundToLong()
            ev.endMs = (ev.endMs * ratio).roundToLong()
        }
    }

    fun fixOverlaps(doc: AssDocument): Int {
        var fixed = 0
        for (i in 0 until doc.events.size - 1) {
            val cur = doc.events[i]
            val nxt = doc.events[i + 1]
            if (!cur.comment && !nxt.comment && cur.endMs > nxt.startMs) {
                cur.endMs = max(cur.startMs + 100L, nxt.startMs)
                fixed++
            }
        }
        return fixed
    }

    fun fixTurkishMojibake(doc: AssDocument): Int {
        val replacements = listOf(
            "Ã§" to "ç", "Ã‡" to "Ç", "ÅŸ" to "ş", "Åž" to "Ş",
            "Ä±" to "ı", "Ä°" to "İ", "ÄŸ" to "ğ", "Äž" to "Ğ",
            "Ã¼" to "ü", "Ãœ" to "Ü", "Ã¶" to "ö", "Ã–" to "Ö",
            "þ" to "ş", "Þ" to "Ş", "ð" to "ğ", "Ð" to "Ğ",
            "ý" to "ı", "Ý" to "İ"
        )
        var count = 0
        for (ev in doc.events) {
            var t = ev.text
            for ((bad, good) in replacements) {
                t = t.replace(bad, good)
            }
            if (t != ev.text) {
                ev.text = t
                count++
            }
        }
        return count
    }
}
