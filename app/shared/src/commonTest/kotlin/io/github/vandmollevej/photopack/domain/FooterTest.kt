package io.github.vandmollevej.photopack.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class FooterTest {
    private val album = FooterItem.Pinned("f", "2024/Ferie", "Ferie", "abc")

    @Test
    fun startsWithPhotosAlbumsAndShared() {
        assertEquals(listOf("tool:Photos", "tool:Albums", "tool:Shared"), Footer().items.map { it.key })
    }

    @Test
    fun takesUpToFiveButtonsAndThenReplaces() {
        val full = Footer().drop(album, 0).drop(FooterItem.Tool(FooterTool.People), 4)
        assertEquals(MAX_FOOTER_ITEMS, full.items.size)
        val replaced = full.drop(FooterItem.Tool(FooterTool.Geotags), 2)
        assertEquals(MAX_FOOTER_ITEMS, replaced.items.size)
        assertEquals("tool:Geotags", replaced.items[2].key)
    }

    @Test
    fun movesAButtonAndKeepsTheLastOne() {
        assertEquals("tool:Shared", Footer().drop(FooterItem.Tool(FooterTool.Shared), 0).items.first().key)
        val one = Footer().remove("tool:Albums").remove("tool:Shared")
        assertEquals(one, one.remove("tool:Photos"))
    }

    @Test
    fun comesBackFromText() {
        val footer = Footer().drop(album, 1)
        assertEquals(footer, Footer.decode(footer.encode()))
        assertEquals(Footer(), Footer.decode(null))
        assertEquals(Footer(), Footer.decode("nonsense"))
    }
}
