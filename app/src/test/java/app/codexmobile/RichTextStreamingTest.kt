package app.codexmobile

import app.codexmobile.ui.LatexBlock
import app.codexmobile.ui.MarkdownSegment
import app.codexmobile.ui.RenderableFence
import app.codexmobile.ui.parseBlocks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RichTextStreamingTest {
    @Test
    fun partialFencesKeepShowingSourceUntilPreviewIsReady() {
        for (language in listOf("html", "svg", "latex")) {
            val source = "Intro\n```$language\nexample\n"
            val fence = "```"
            for (size in 0..2) {
                val partial = source + fence.take(size)
                assertEquals(MarkdownSegment(partial.trimEnd()), parseBlocks(partial).single())
            }
            val complete = parseBlocks(source + fence)
            assertEquals(MarkdownSegment("Intro"), complete.first())
            if (language == "latex") assertEquals(LatexBlock("example"), complete.last())
            else assertTrue(complete.last() is RenderableFence)
        }
    }
}
