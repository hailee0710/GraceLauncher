package com.galaxyrio.gracelauncher.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import org.commonmark.ext.autolink.AutolinkExtension
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableBody
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser

/*
 * Reddit-flavoured markdown for post text and comments, parsed into a small
 * immutable model that the Compose renderer below draws. Adapted from Ilay for
 * Reddit (MIT, github.com/bennybar/LuliReddit) so post bodies and comments read
 * the same as they do there: headings, lists, quotes (accent bar), code,
 * tables, links, `>!spoilers!<` and `^superscript`.
 */

/** Inline style bits for [MdInline.style]. */
object MdStyle {
    const val BOLD = 1
    const val ITALIC = 2
    const val STRIKE = 4
    const val CODE = 8
    const val SUP = 16
}

/** A run of inline text with one style. [spoiler] is the spoiler's index in the document (-1 = none). */
@Immutable
data class MdInline(val text: String, val style: Int = 0, val link: String? = null, val spoiler: Int = -1) {
    fun has(bit: Int) = style and bit != 0
}

@Immutable
sealed interface MdBlock {
    data class Paragraph(val inlines: List<MdInline>) : MdBlock
    data class Heading(val level: Int, val inlines: List<MdInline>) : MdBlock
    data class Quote(val blocks: List<MdBlock>) : MdBlock
    data class ListBlock(val ordered: Boolean, val start: Int, val items: List<List<MdBlock>>) : MdBlock
    data class CodeBlock(val code: String) : MdBlock
    /** [align]: -1 left/none, 0 center, 1 right, per column. */
    data class Table(val header: List<List<MdInline>>, val rows: List<List<List<MdInline>>>, val align: List<Int>) : MdBlock
    data class ImageBlock(val url: String, val alt: String) : MdBlock
    data object Rule : MdBlock
}

@Immutable
data class MdDocument(val blocks: List<MdBlock>, val spoilerCount: Int)

object RedditMarkdownParser {
    // `>!` at the start of a line would be parsed as a blockquote before any
    // inline syntax runs, so spoilers are swapped for private-use markers first.
    private const val OPEN = '\uE000'
    private const val CLOSE = '\uE001'
    private val spoilerRe = Regex(">!(.+?)!<")

    // `^(several words)` or `^word`, as Reddit renders them.
    private val supRe = Regex("""\^\(([^)\n]+)\)|\^([^\s^()]+)""")

    // A bare u/name or r/name, with an optional leading slash, as Reddit links
    // them. Not in the middle of a word or path (and/or/r/foo). A word character
    // is any script's letter or digit; spelled out, because Android's ICU throws
    // on `(?U)`.
    private val mentionRe = Regex("""(?<![\p{L}\p{N}_/])/?[ru]/[A-Za-z0-9_][A-Za-z0-9_-]+""")

    private val parser: Parser = Parser.builder()
        .extensions(listOf(TablesExtension.create(), StrikethroughExtension.create(), AutolinkExtension.create()))
        .build()

    // Parsing is cheap but a long thread re-binds hundreds of rows while
    // scrolling; keep recent results (keyed by the raw text).
    private val cache = object : LinkedHashMap<String, MdDocument>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MdDocument>?) = size > 600
    }

    /** Parses (or returns the cached parse of) [text]. Thread-safe. */
    fun parse(text: String): MdDocument {
        synchronized(cache) { cache[text]?.let { return it } }
        val doc = parseUncached(text)
        synchronized(cache) { cache[text] = doc }
        return doc
    }

    fun parseUncached(text: String): MdDocument {
        val src = if (text.contains(">!")) spoilerRe.replace(text) { "$OPEN${it.groupValues[1]}$CLOSE" } else text
        val root = parser.parse(src)
        val b = Builder()
        return MdDocument(b.blocks(root), b.spoilers)
    }

    private class Builder {
        var spoilers = 0
        private var inSpoiler = -1

        fun blocks(parent: Node): List<MdBlock> {
            val out = mutableListOf<MdBlock>()
            var n = parent.firstChild
            while (n != null) {
                block(n, out)
                n = n.next
            }
            return out
        }

        private fun block(n: Node, out: MutableList<MdBlock>) {
            when (n) {
                is Paragraph -> {
                    val kids = children(n)
                    if (kids.none { it is Image }) {
                        val inl = inlines(kids)
                        if (inl.isNotEmpty()) out.add(MdBlock.Paragraph(inl))
                    } else {
                        var run = mutableListOf<Node>()
                        fun flush() {
                            val inl = inlines(run)
                            if (inl.isNotEmpty()) out.add(MdBlock.Paragraph(inl))
                            run = mutableListOf()
                        }
                        for (k in kids) {
                            if (k is Image) {
                                flush()
                                out.add(MdBlock.ImageBlock(k.destination, altOf(k)))
                            } else {
                                run.add(k)
                            }
                        }
                        flush()
                    }
                }
                is Heading -> out.add(MdBlock.Heading(n.level, inlines(children(n))))
                is BlockQuote -> out.add(MdBlock.Quote(blocks(n)))
                is BulletList -> out.add(MdBlock.ListBlock(false, 1, children(n).filterIsInstance<ListItem>().map { blocks(it) }))
                is OrderedList -> out.add(
                    MdBlock.ListBlock(true, n.markerStartNumber ?: 1, children(n).filterIsInstance<ListItem>().map { blocks(it) }),
                )
                is FencedCodeBlock -> out.add(MdBlock.CodeBlock(n.literal.trimEnd('\n')))
                is IndentedCodeBlock -> out.add(MdBlock.CodeBlock(n.literal.trimEnd('\n')))
                is ThematicBreak -> out.add(MdBlock.Rule)
                is HtmlBlock -> out.add(MdBlock.Paragraph(textRuns(n.literal.trim(), 0, null)))
                is TableBlock -> out.add(table(n))
                else -> if (n.firstChild != null) out.addAll(blocks(n))
            }
        }

        private fun table(t: TableBlock): MdBlock.Table {
            var header: List<List<MdInline>> = emptyList()
            val rows = mutableListOf<List<List<MdInline>>>()
            var align: List<Int> = emptyList()
            for (section in children(t)) {
                for (row in children(section).filterIsInstance<TableRow>()) {
                    val cells = children(row).filterIsInstance<TableCell>()
                    val content = cells.map { inlines(children(it)) }
                    if (section is TableHead) {
                        header = content
                        align = cells.map {
                            when (it.alignment) {
                                TableCell.Alignment.CENTER -> 0
                                TableCell.Alignment.RIGHT -> 1
                                else -> -1
                            }
                        }
                    } else if (section is TableBody) {
                        rows.add(content)
                    }
                }
            }
            return MdBlock.Table(header, rows, align)
        }

        /** Inline runs of [nodes] (a block's children, or a slice of them). */
        fun inlines(nodes: List<Node>): List<MdInline> {
            val out = mutableListOf<MdInline>()
            for (n in nodes) walkNode(n, 0, null, out)
            // Trim the paragraph's outer whitespace and merge equal runs.
            val merged = mutableListOf<MdInline>()
            for (r in out) {
                val last = merged.lastOrNull()
                if (last != null && last.style == r.style && last.link == r.link && last.spoiler == r.spoiler) {
                    merged[merged.size - 1] = last.copy(text = last.text + r.text)
                } else {
                    merged.add(r)
                }
            }
            if (merged.isNotEmpty()) {
                merged[0] = merged[0].copy(text = merged[0].text.trimStart())
                val li = merged.size - 1
                merged[li] = merged[li].copy(text = merged[li].text.trimEnd())
            }
            return merged.filter { it.text.isNotEmpty() }
        }

        private fun walk(parent: Node, style: Int, link: String?, out: MutableList<MdInline>) {
            var n = parent.firstChild
            while (n != null) {
                walkNode(n, style, link, out)
                n = n.next
            }
        }

        private fun walkNode(n: Node, style: Int, link: String?, out: MutableList<MdInline>) {
            when (n) {
                is Text -> out.addAll(textRuns(n.literal, style, link))
                is Code -> out.add(MdInline(n.literal, style or MdStyle.CODE, link, inSpoiler))
                is Emphasis -> walk(n, style or MdStyle.ITALIC, link, out)
                is StrongEmphasis -> walk(n, style or MdStyle.BOLD, link, out)
                is Strikethrough -> walk(n, style or MdStyle.STRIKE, link, out)
                is Link -> walk(n, style, n.destination, out)
                // An image nested in a link or emphasis: its alt text, linking to the image.
                is Image -> out.add(MdInline(altOf(n).ifEmpty { n.destination }, style, n.destination, inSpoiler))
                is SoftLineBreak -> out.add(MdInline(" ", style, link, inSpoiler))
                is HardLineBreak -> out.add(MdInline("\n", style, link, inSpoiler))
                is HtmlInline -> out.addAll(textRuns(n.literal, style, link))
                else -> walk(n, style, link, out)
            }
        }

        /** Splits on spoiler markers and superscripts. */
        fun textRuns(text: String, style: Int, link: String?): List<MdInline> {
            val out = mutableListOf<MdInline>()
            val sb = StringBuilder()
            fun flush() {
                if (sb.isEmpty()) return
                supRuns(sb.toString(), style, link, inSpoiler, out)
                sb.setLength(0)
            }
            for (ch in text) {
                when (ch) {
                    OPEN -> {
                        flush()
                        inSpoiler = spoilers++
                    }
                    CLOSE -> {
                        flush()
                        inSpoiler = -1
                    }
                    else -> sb.append(ch)
                }
            }
            flush()
            return out
        }

        private fun supRuns(text: String, style: Int, link: String?, spoiler: Int, out: MutableList<MdInline>) {
            if (!text.contains('^')) {
                mentionRuns(text, style, link, spoiler, out)
                return
            }
            var i = 0
            for (m in supRe.findAll(text)) {
                if (m.range.first > i) mentionRuns(text.substring(i, m.range.first), style, link, spoiler, out)
                val inner = m.groups[1]?.value ?: m.groups[2]!!.value
                mentionRuns(inner, style or MdStyle.SUP, link, spoiler, out)
                i = m.range.last + 1
            }
            if (i < text.length) mentionRuns(text.substring(i), style, link, spoiler, out)
        }

        // Reddit links a bare u/name and r/name; the API's markdown leaves them
        // as text. Only outside links and code.
        private fun mentionRuns(text: String, style: Int, link: String?, spoiler: Int, out: MutableList<MdInline>) {
            if (link != null || !(text.contains("r/") || text.contains("u/"))) {
                out.add(MdInline(text, style, link, spoiler))
                return
            }
            var i = 0
            for (m in mentionRe.findAll(text)) {
                if (m.range.first > i) out.add(MdInline(text.substring(i, m.range.first), style, null, spoiler))
                out.add(MdInline(m.value, style, m.value, spoiler))
                i = m.range.last + 1
            }
            if (i < text.length) out.add(MdInline(text.substring(i), style, null, spoiler))
        }

        private fun altOf(img: Image): String {
            val sb = StringBuilder()
            var c = img.firstChild
            while (c != null) {
                if (c is Text) sb.append(c.literal)
                c = c.next
            }
            return sb.toString()
        }

        private fun children(n: Node): List<Node> {
            val out = mutableListOf<Node>()
            var c = n.firstChild
            while (c != null) {
                out.add(c)
                c = c.next
            }
            return out
        }
    }
}

/** Redditor-style rendering of markdown post text and comment bodies. */
@Composable
internal fun RedditMarkdown(
    text: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 15.sp,
    color: Color = Color.Unspecified,
    selectable: Boolean = false,
) {
    val doc = remember(text) { RedditMarkdownParser.parse(text) }
    val cs = MaterialTheme.colorScheme
    val typo = MaterialTheme.typography
    val textColor = color.takeOrElse { LocalContentColor.current }
    var revealed by remember(text) { mutableStateOf(emptySet<Int>()) }
    val uriHandler = LocalUriHandler.current
    val onLink: (String) -> Unit = { href ->
        resolveRedditLink(href)?.let { url -> runCatching { uriHandler.openUri(url) } }
    }

    val ctx = MdContext(
        base = typo.bodyMedium.copy(fontSize = fontSize, lineHeight = 1.45.em, color = textColor),
        fontSize = fontSize,
        textColor = textColor,
        link = cs.primary,
        codeBg = cs.surfaceContainerHighest,
        quoteBg = cs.surfaceContainerHighest,
        quoteBar = cs.primary,
        quoteText = cs.onSurfaceVariant,
        spoiler = cs.onSurfaceVariant,
        revealedBg = cs.surfaceContainerHighest,
        border = cs.outlineVariant,
        headings = listOf(typo.headlineSmall, typo.titleLarge, typo.titleMedium, typo.bodyLarge, typo.bodyLarge, typo.bodyLarge),
        revealed = revealed,
        onReveal = { revealed = revealed + it },
        onLink = onLink,
    )
    val content: @Composable () -> Unit = { Blocks(doc.blocks, ctx, Modifier) }
    if (selectable) SelectionContainer(modifier) { content() } else Box(modifier) { content() }
}

/**
 * A post's text as a feed card shows it (a few lines): the inline markdown
 * drawn (bold, italic, strikethrough, code, spoilers covered) instead of its
 * `**` and `>!` showing; links as their words, headings bold, quote marks
 * dropped. Adapted from Ilay's SnippetMarkdown (MIT). Pure, so it is testable.
 */
internal fun redditSnippetMarkdown(text: String, spoiler: Color): AnnotatedString = buildAnnotatedString {
    val decoded = decodeRedditEntities(text).replace("\u200B", "")
        .replace(Regex("\n[ \t]*(\n[ \t]*)+"), "\n\n").trim()
    decoded.split('\n').forEachIndexed { n, raw ->
        if (n > 0) append('\n')
        var line = raw
        val heading = Regex("^#{1,6}\\s+").find(line)
        if (heading != null) line = line.substring(heading.range.last + 1)
        // A quote's "> " (not a spoiler's ">!").
        while (line.startsWith(">") && !line.startsWith(">!")) line = line.removePrefix(">").trimStart()
        if (heading != null) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { snippetInline(line, spoiler) }
        else snippetInline(line, spoiler)
    }
}

private fun AnnotatedString.Builder.snippetInline(s: String, spoiler: Color) {
    var i = 0
    fun closing(token: String, from: Int): Int {
        val end = s.indexOf(token, from)
        return if (end > from && !s[from].isWhitespace() && !s[end - 1].isWhitespace()) end else -1
    }
    while (i < s.length) {
        val c = s[i]
        when {
            c == '\\' && i + 1 < s.length && !s[i + 1].isLetterOrDigit() -> {
                append(s[i + 1]); i += 2; continue
            }
            s.startsWith(">!", i) -> {
                val end = s.indexOf("!<", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(color = Color.Transparent, background = spoiler)) {
                        snippetInline(s.substring(i + 2, end), spoiler)
                    }
                    i = end + 2; continue
                }
            }
            s.startsWith("**", i) || s.startsWith("__", i) || s.startsWith("~~", i) -> {
                val token = s.substring(i, i + 2)
                val end = closing(token, i + 2)
                if (end > 0) {
                    val style = if (token == "~~") SpanStyle(textDecoration = TextDecoration.LineThrough)
                    else SpanStyle(fontWeight = FontWeight.Bold)
                    withStyle(style) { snippetInline(s.substring(i + 2, end), spoiler) }
                    i = end + 2; continue
                }
            }
            c == '`' -> {
                val end = s.indexOf('`', i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(s.substring(i + 1, end)) }
                    i = end + 1; continue
                }
            }
            // _italic_ only between words' edges, so snake_case stays as typed.
            c == '*' || (c == '_' && (i == 0 || !s[i - 1].isLetterOrDigit())) -> {
                val end = closing(c.toString(), i + 1)
                if (end > 0 && (c == '*' || end + 1 >= s.length || !s[end + 1].isLetterOrDigit())) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { snippetInline(s.substring(i + 1, end), spoiler) }
                    i = end + 1; continue
                }
            }
            c == '[' -> {
                val mid = s.indexOf("](", i + 1)
                val end = if (mid > i) s.indexOf(')', mid + 2) else -1
                if (end > 0) { snippetInline(s.substring(i + 1, mid), spoiler); i = end + 1; continue }
            }
        }
        append(c)
        i++
    }
}

private val RedditEntity = Regex("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|amp|lt|gt|quot|apos|nbsp);")
private val RedditNamedEntities = mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to "\u00A0",
)

internal fun decodeRedditEntities(s: String): String {
    var out = s
    repeat(3) {
        if (!out.contains('&')) return out
        val next = RedditEntity.replace(out) { m ->
            val e = m.groupValues[1]
            when {
                e.startsWith("#x", ignoreCase = true) ->
                    e.drop(2).toIntOrNull(16)?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) }
                e.startsWith("#") ->
                    e.drop(1).toIntOrNull()?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) }
                else -> RedditNamedEntities[e]
            } ?: m.value
        }
        if (next == out) return out
        out = next
    }
    return out
}

/** Bare r/… and u/… mentions, and site-relative paths, become reddit.com links. */
private fun resolveRedditLink(href: String): String? = when {
    href.startsWith("http://") || href.startsWith("https://") -> href
    href.startsWith("mailto:") -> href
    href.startsWith("/") -> "https://www.reddit.com$href"
    href.startsWith("r/") || href.startsWith("u/") -> "https://www.reddit.com/$href"
    else -> null
}

@Immutable
private class MdContext(
    val base: TextStyle,
    val fontSize: TextUnit,
    val textColor: Color,
    val link: Color,
    val codeBg: Color,
    val quoteBg: Color,
    val quoteBar: Color,
    val quoteText: Color,
    val spoiler: Color,
    val revealedBg: Color,
    val border: Color,
    val headings: List<TextStyle>,
    val revealed: Set<Int>,
    val onReveal: (Int) -> Unit,
    val onLink: (String) -> Unit,
) {
    fun withColor(c: Color) = MdContext(
        base.copy(color = c), fontSize, c, link, codeBg, quoteBg, quoteBar, quoteText, spoiler, revealedBg, border,
        headings, revealed, onReveal, onLink,
    )

    fun annotate(inlines: List<MdInline>, size: TextUnit = fontSize): AnnotatedString = buildAnnotatedString {
        for (r in inlines) {
            var s = SpanStyle()
            if (r.has(MdStyle.BOLD)) s = s.merge(SpanStyle(fontWeight = FontWeight.Bold))
            if (r.has(MdStyle.ITALIC)) s = s.merge(SpanStyle(fontStyle = FontStyle.Italic))
            if (r.has(MdStyle.STRIKE)) s = s.merge(SpanStyle(textDecoration = TextDecoration.LineThrough))
            if (r.has(MdStyle.CODE)) {
                s = s.merge(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, fontSize = size * 0.9f))
            }
            if (r.has(MdStyle.SUP)) s = s.merge(SpanStyle(fontSize = size * 0.75f, baselineShift = BaselineShift.Superscript))
            val hiddenSpoiler = r.spoiler >= 0 && r.spoiler !in revealed
            when {
                // Hidden behind a solid box until tapped; then it takes a light tint.
                hiddenSpoiler -> {
                    val idx = r.spoiler
                    val span = s.merge(SpanStyle(color = spoiler, background = spoiler))
                    withLink(LinkAnnotation.Clickable("spoiler$idx") { onReveal(idx) }) { withStyle(span) { append(r.text) } }
                }
                r.spoiler >= 0 -> withStyle(s.merge(SpanStyle(background = revealedBg))) { append(r.text) }
                r.link != null -> {
                    val href = r.link
                    val url = resolveRedditLink(href)
                    if (url != null) {
                        withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = link)))) {
                            withStyle(s) { append(r.text) }
                        }
                    } else {
                        withLink(LinkAnnotation.Clickable(href, TextLinkStyles(SpanStyle(color = link))) { onLink(href) }) {
                            withStyle(s) { append(r.text) }
                        }
                    }
                }
                else -> withStyle(s) { append(r.text) }
            }
        }
    }
}

@Composable
private fun Blocks(blocks: List<MdBlock>, ctx: MdContext, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (b in blocks) Block(b, ctx)
    }
}

@Composable
private fun Block(b: MdBlock, ctx: MdContext) {
    when (b) {
        is MdBlock.Paragraph -> {
            val s = remember(b, ctx.revealed, ctx.textColor, ctx.link, ctx.fontSize) { ctx.annotate(b.inlines) }
            Text(s, style = ctx.base)
        }
        is MdBlock.Heading -> {
            val style = ctx.headings[(b.level - 1).coerceIn(0, 5)].copy(color = ctx.textColor)
            val s = remember(b, ctx.revealed, ctx.textColor, ctx.link, style.fontSize) { ctx.annotate(b.inlines, style.fontSize) }
            Text(s, style = style)
        }
        is MdBlock.Quote -> {
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(ctx.quoteBg)
                    .drawBehind {
                        val w = 3.dp.toPx()
                        drawRect(ctx.quoteBar, Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - w else 0f, 0f), Size(w, size.height))
                    }
                    .padding(start = 12.dp, top = 6.dp, end = 12.dp, bottom = 6.dp),
            ) {
                Blocks(b.blocks, ctx.withColor(ctx.quoteText), Modifier)
            }
        }
        is MdBlock.ListBlock -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                b.items.forEachIndexed { i, item ->
                    Row {
                        Text(
                            if (b.ordered) "${b.start + i}." else "•",
                            Modifier.widthIn(min = 22.dp).padding(end = 6.dp),
                            style = ctx.base,
                            textAlign = TextAlign.End,
                        )
                        Blocks(item, ctx, Modifier.weight(1f))
                    }
                }
            }
        }
        is MdBlock.CodeBlock -> {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(ctx.codeBg)
                    .horizontalScroll(rememberScrollState())
                    .padding(8.dp),
            ) {
                Text(b.code, style = ctx.base.copy(fontFamily = FontFamily.Monospace, fontSize = ctx.fontSize * 0.9f), softWrap = false)
            }
        }
        is MdBlock.Table -> Table(b, ctx)
        is MdBlock.ImageBlock -> {
            if (b.url.startsWith("http")) {
                val uriHandler = LocalUriHandler.current
                AsyncImage(
                    model = b.url,
                    contentDescription = b.alt,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { runCatching { uriHandler.openUri(b.url) } },
                )
            } else if (b.alt.isNotEmpty()) {
                Text(b.alt, style = ctx.base)
            }
        }
        MdBlock.Rule -> HorizontalDivider(color = ctx.border)
    }
}

/** Column-major so each column is as wide as its widest cell; cells don't wrap (the table scrolls). */
@Composable
private fun Table(t: MdBlock.Table, ctx: MdContext) {
    val cols = maxOf(t.header.size, t.rows.maxOfOrNull { it.size } ?: 0)
    Row(
        Modifier
            .horizontalScroll(rememberScrollState())
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, ctx.border, RoundedCornerShape(8.dp)),
    ) {
        for (c in 0 until cols) {
            Column(Modifier.width(IntrinsicSize.Max)) {
                val align = when (t.align.getOrNull(c)) { 0 -> TextAlign.Center; 1 -> TextAlign.End; else -> TextAlign.Start }
                Cell(t.header.getOrNull(c).orEmpty(), ctx, header = true, align = align)
                for (row in t.rows) Cell(row.getOrNull(c).orEmpty(), ctx, header = false, align = align)
            }
        }
    }
}

@Composable
private fun Cell(inlines: List<MdInline>, ctx: MdContext, header: Boolean, align: TextAlign) {
    val s = remember(inlines, ctx.revealed, ctx.textColor, ctx.link, ctx.fontSize) { ctx.annotate(inlines) }
    Text(
        s,
        style = ctx.base.copy(fontWeight = if (header) FontWeight.Bold else ctx.base.fontWeight, textAlign = align),
        softWrap = false,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (header) Modifier.background(ctx.codeBg) else Modifier)
            .border(0.5.dp, ctx.border)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}
