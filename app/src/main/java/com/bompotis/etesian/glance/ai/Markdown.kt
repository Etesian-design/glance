package com.bompotis.etesian.glance.ai

/**
 * The markdown models write, as plain data: blocks (headings, paragraphs, list items, quotes, rules, code) holding runs
 * of styled text. Tolerant of half-written text, so an answer can be drawn while it streams: an unclosed ``` is a code
 * block that is still coming, an unclosed ** is just text.
 */
object Markdown {
    /** A piece of text and its style; [link] is a web address the run opens. */
    data class Run(val text: String, val bold: Boolean = false, val italic: Boolean = false, val code: Boolean = false,
                   val strike: Boolean = false, val link: String? = null)

    sealed class Block {
        data class Heading(val level: Int, val runs: List<Run>) : Block()
        data class Paragraph(val runs: List<Run>) : Block()
        /** [marker]: "•" or "3."; [depth] from 0. */
        data class Item(val marker: String, val depth: Int, val runs: List<Run>) : Block()
        data class Quote(val runs: List<Run>) : Block()
        object Rule : Block()
        data class Code(val language: String, val text: String) : Block()
    }

    private val heading = Regex("^(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private val bullet = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val numbered = Regex("^(\\s*)(\\d{1,9})[.)]\\s+(.*)$")
    private val rule = Regex("^\\s{0,3}([-*_])(\\s*\\1){2,}\\s*$")
    private val fence = Regex("^\\s{0,3}(```|~~~)\\s*([\\w+#.-]*)\\s*$")

    fun parse(text: String): List<Block> {
        val out = ArrayList<Block>()
        val para = StringBuilder()
        fun endPara() { if (para.isNotBlank()) out += Block.Paragraph(inline(para.toString().trim())); para.setLength(0) }
        val lines = text.replace("\r\n", "\n").split('\n')
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val f = fence.matchEntire(line)
            if (f != null) {
                endPara()
                val close = f.groupValues[1]
                val body = ArrayList<String>()
                i++
                while (i < lines.size && lines[i].trim() != close) { body += lines[i]; i++ }
                out += Block.Code(f.groupValues[2], body.joinToString("\n"))
                i++; continue
            }
            when {
                line.isBlank() -> endPara()
                rule.matches(line) -> { endPara(); out += Block.Rule }
                heading.matchEntire(line) != null -> {
                    endPara(); val m = heading.matchEntire(line)!!
                    out += Block.Heading(m.groupValues[1].length, inline(m.groupValues[2]))
                }
                bullet.matchEntire(line) != null -> {
                    endPara(); val m = bullet.matchEntire(line)!!
                    out += Block.Item("•", depth(m.groupValues[1]), inline(m.groupValues[2]))
                }
                numbered.matchEntire(line) != null -> {
                    endPara(); val m = numbered.matchEntire(line)!!
                    out += Block.Item(m.groupValues[2] + ".", depth(m.groupValues[1]), inline(m.groupValues[3]))
                }
                line.trimStart().startsWith(">") -> { endPara(); out += Block.Quote(inline(line.trimStart().removePrefix(">").trim())) }
                // a line under a list item that is indented carries the item on
                para.isEmpty() && out.lastOrNull() is Block.Item && line.startsWith("  ") -> {
                    val last = out.removeAt(out.size - 1) as Block.Item
                    out += last.copy(runs = last.runs + Run(" ") + inline(line.trim()))
                }
                else -> { if (para.isNotEmpty()) para.append('\n'); para.append(line) }
            }
            i++
        }
        endPara()
        return out
    }

    private fun depth(indent: String) = (indent.replace("\t", "    ").length / 2).coerceAtMost(4)

    /** Bold (** or __), italic (* or _), strike (~~), `code`, [text](url) and bare web addresses. */
    fun inline(s: String): List<Run> {
        val out = ArrayList<Run>()
        val buf = StringBuilder()
        var bold = false; var italic = false; var strike = false
        fun flush() { if (buf.isNotEmpty()) { out += Run(buf.toString(), bold, italic, strike = strike); buf.setLength(0) } }
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            when {
                ch == '\\' && i + 1 < s.length && s[i + 1] in "\\`*_[]()#+-.!~>" -> { buf.append(s[i + 1]); i += 2; continue }
                ch == '`' -> {
                    val end = s.indexOf('`', i + 1)
                    if (end > i) { flush(); out += Run(s.substring(i + 1, end), code = true); i = end + 1; continue }
                }
                ch == '[' -> {
                    val close = s.indexOf("](", i + 1)
                    val end = if (close > 0) s.indexOf(')', close + 2) else -1
                    if (close > 0 && end > 0) {
                        val url = s.substring(close + 2, end).trim()
                        if (web(url)) { flush(); out += Run(s.substring(i + 1, close), bold, italic, strike = strike, link = url); i = end + 1; continue }
                    }
                }
                (ch == '*' || ch == '_') && i + 1 < s.length && s[i + 1] == ch && closes(s, i + 2, "$ch$ch") -> { flush(); bold = !bold; i += 2; continue }
                (ch == '*' || ch == '_') && bold && i + 1 < s.length && s[i + 1] == ch -> { flush(); bold = false; i += 2; continue }
                ch == '~' && i + 1 < s.length && s[i + 1] == '~' && (strike || closes(s, i + 2, "~~")) -> { flush(); strike = !strike; i += 2; continue }
                (ch == '*' || ch == '_') && (italic || (closes(s, i + 1, ch.toString()) && wordStart(s, i))) -> { flush(); italic = !italic; i++; continue }
                (ch == 'h') && (s.startsWith("http://", i) || s.startsWith("https://", i)) && (i == 0 || !s[i - 1].isLetterOrDigit()) -> {
                    var end = i
                    while (end < s.length && !s[end].isWhitespace() && s[end] != ')' && s[end] != '<') end++
                    while (end > i && s[end - 1] in ".,;:!?\"'") end--
                    flush(); val url = s.substring(i, end); out += Run(url, bold, italic, strike = strike, link = url); i = end; continue
                }
            }
            buf.append(ch); i++
        }
        flush()
        return out
    }

    private fun web(u: String) = u.startsWith("http://") || u.startsWith("https://")
    /** Whether [mark] comes again later, with text before it: a lone * is not italic. */
    private fun closes(s: String, from: Int, mark: String): Boolean { val j = s.indexOf(mark, from); return j > from }
    /** `_` inside a word (snake_case) is not italic. */
    private fun wordStart(s: String, i: Int) = s[i] == '*' || i == 0 || !s[i - 1].isLetterOrDigit()

    /**
     * The markdown as simple HTML for another app to draw with android.text.Html (Messaging's AI chats): headings,
     * paragraphs, list items (their markers kept as text), quotes, rules, code in <tt>, bold, italic, strike, links.
     */
    fun html(text: String): String = buildString {
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        fun runs(rs: List<Run>) = rs.joinToString("") { r ->
            var t = esc(r.text)
            if (r.code) t = "<tt>$t</tt>"
            if (r.bold) t = "<b>$t</b>"
            if (r.italic) t = "<i>$t</i>"
            if (r.strike) t = "<s>$t</s>"
            if (r.link != null) t = "<a href=\"${esc(r.link)}\">$t</a>"
            t
        }
        for (b in parse(text)) when (b) {
            is Block.Heading -> append("<p><b>").append(runs(b.runs)).append("</b></p>")
            is Block.Paragraph -> append("<p>").append(runs(b.runs)).append("</p>")
            is Block.Item -> append("<p>").append("&nbsp;&nbsp;".repeat(b.depth + 1)).append(esc(b.marker)).append(" ").append(runs(b.runs)).append("</p>")
            is Block.Quote -> append("<blockquote>").append(runs(b.runs)).append("</blockquote>")
            Block.Rule -> append("<p>―――</p>")
            is Block.Code -> append("<p><tt>").append(esc(b.text).replace("\n", "<br>").replace("  ", "&nbsp; ")).append("</tt></p>")
        }
    }
}
