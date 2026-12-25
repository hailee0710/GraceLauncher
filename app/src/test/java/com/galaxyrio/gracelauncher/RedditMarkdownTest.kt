package com.galaxyrio.gracelauncher

import com.galaxyrio.gracelauncher.platform.RedditComment
import com.galaxyrio.gracelauncher.ui.home.MdBlock
import com.galaxyrio.gracelauncher.ui.home.MdInline
import com.galaxyrio.gracelauncher.ui.home.MdStyle
import com.galaxyrio.gracelauncher.ui.home.RedditMarkdownParser
import com.galaxyrio.gracelauncher.ui.home.visibleRedditComments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RedditMarkdownTest {
    private fun inlines(block: MdBlock): List<MdInline> = when (block) {
        is MdBlock.Paragraph -> block.inlines
        is MdBlock.Heading -> block.inlines
        else -> error("not inline block: $block")
    }

    @Test fun parsesInlineStylesLinksMentionsAndSpoilers() {
        val doc = RedditMarkdownParser.parseUncached(
            "**bold** *it* ~~gone~~ `code` r/pics and [site](https://example.com) >!secret!<",
        )
        val inl = inlines(doc.blocks.single())
        assertTrue(inl.any { it.text == "bold" && it.has(MdStyle.BOLD) })
        assertTrue(inl.any { it.text == "it" && it.has(MdStyle.ITALIC) })
        assertTrue(inl.any { it.text == "gone" && it.has(MdStyle.STRIKE) })
        assertTrue(inl.any { it.text == "code" && it.has(MdStyle.CODE) })
        assertTrue(inl.any { it.text == "r/pics" && it.link == "r/pics" })
        assertTrue(inl.any { it.text == "site" && it.link == "https://example.com" })
        val spoiler = inl.single { it.text == "secret" }
        assertEquals(0, spoiler.spoiler)
        assertEquals(1, doc.spoilerCount)
    }

    @Test fun parsesBlocksHeadingsListsQuotesAndCode() {
        val doc = RedditMarkdownParser.parseUncached(
            """
            # Title

            Line one
            line two

            > quoted

            - a
            - b

            1. one

            ```
            val x = 1
            ```
            """.trimIndent(),
        )
        val heading = doc.blocks.filterIsInstance<MdBlock.Heading>().single()
        assertEquals(1, heading.level)
        assertEquals("Title", heading.inlines.joinToString("") { it.text })
        val quote = doc.blocks.filterIsInstance<MdBlock.Quote>().single()
        assertEquals("quoted", inlines(quote.blocks.single()).joinToString("") { it.text })
        val bullets = doc.blocks.filterIsInstance<MdBlock.ListBlock>().first()
        assertFalse(bullets.ordered)
        assertEquals(2, bullets.items.size)
        val ordered = doc.blocks.filterIsInstance<MdBlock.ListBlock>().last()
        assertTrue(ordered.ordered)
        assertEquals(1, ordered.start)
        assertEquals("val x = 1", doc.blocks.filterIsInstance<MdBlock.CodeBlock>().single().code)
    }

    @Test fun bodyWithoutMarkupStaysPlainText() {
        val doc = RedditMarkdownParser.parseUncached("Just a normal sentence.")
        val inl = inlines(doc.blocks.single())
        assertEquals("Just a normal sentence.", inl.joinToString("") { it.text })
        assertNull(inl.single().link)
    }

    private fun comment(id: String, depth: Int) = RedditComment(
        id = id, author = "u", body = "body $id", score = 1, createdUtcSeconds = 0, depth = depth,
    )

    @Test fun visibleRowsTrackThreadBranchesForRails() {
        val comments = listOf(
            comment("a", 0),
            comment("b", 1),
            comment("c", 2),
            comment("d", 1),
            comment("e", 0),
        )
        val rows = visibleRedditComments(comments, emptySet())
        assertEquals(listOf("a", "b", "c", "d", "e"), rows.map { it.comment.id })
        assertTrue(rows[0].firstInThread)
        assertTrue(rows[0].lastInThread.not())
        assertFalse(rows[1].firstInThread)
        assertEquals(0, rows[1].prevDepth)
        assertEquals(2, rows[1].nextDepth)
        assertEquals(1, rows[2].prevDepth)
        assertEquals(1, rows[2].nextDepth)
        assertEquals(2, rows[3].prevDepth)
        assertEquals(0, rows[3].nextDepth)
        assertTrue(rows[4].firstInThread)
        assertTrue(rows[4].lastInThread)
    }

    @Test fun collapsingHidesDescendantsAndCountsThem() {
        val comments = listOf(
            comment("a", 0),
            comment("b", 1),
            comment("c", 2),
            comment("d", 0),
        )
        val rows = visibleRedditComments(comments, setOf("a"))
        assertEquals(listOf("a", "d"), rows.map { it.comment.id })
        assertEquals(2, rows[0].hiddenReplies)
        assertEquals(0, rows[1].hiddenReplies)
        assertTrue(rows[0].lastInThread)
        assertTrue(rows[1].firstInThread)
    }
}
