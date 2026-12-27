package io.github.vandmollevej.photopack.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class FooterTest {
    private val album = FooterItem.Pinned("f", "2024/Ferie", "Ferie", "abc")
    private fun albumNo(n: Int) = FooterItem.Pinned("f", "a$n", "a$n", null)
    private fun tool(tool: FooterTool) = FooterItem.Tool(tool)
    private fun Footer.keys() = items.map { it.key }

    @Test
    fun startsWithPhotosAlbumsAndShared() {
        assertEquals(listOf("tool:Photos", "tool:Albums", "tool:Shared"), Footer().keys())
    }

    @Test
    fun albumsAreAlwaysBelowAndNeverReplaceAFunction() {
        val one = Footer().drop(album, Spot.Between(0))
        assertEquals(Footer().keys() + album.key, one.keys())
        val full = (1..MAX_ALBUMS).fold(Footer()) { footer, n -> footer.add(albumNo(n)) }
        assertEquals(full, full.add(album))
        val replaced = full.drop(album, full.spot(album, -3f))
        assertEquals(Footer().keys(), replaced.tools.map { it.key })
        assertEquals(album.key, replaced.albums.first().key)
        assertEquals(MAX_ALBUMS, replaced.albums.size)
    }

    @Test
    fun betweenMakesRoomAndOnTopReplaces() {
        val people = tool(FooterTool.People)
        assertEquals(Spot.Between(1), Footer().spot(people, 1.1f))
        assertEquals(Spot.Onto(1), Footer().spot(people, 1.5f))
        assertEquals(Spot.Between(2), Footer().spot(people, 1.9f))
        assertEquals(listOf("tool:Photos", "tool:People", "tool:Albums", "tool:Shared"), Footer().drop(people, Spot.Between(1)).keys())
        assertEquals(listOf("tool:Photos", "tool:People", "tool:Shared"), Footer().drop(people, Spot.Onto(1)).keys())
    }

    @Test
    fun movesAButtonAndKeepsTheLastFunction() {
        val shared = tool(FooterTool.Shared)
        assertEquals("tool:Shared", Footer().drop(shared, Spot.Between(0)).keys().first())
        assertEquals(listOf("tool:Shared", "tool:Albums"), Footer().drop(shared, Spot.Onto(0)).keys())
        val one = Footer().add(album).remove("tool:Albums").remove("tool:Shared")
        assertEquals(one, one.remove("tool:Photos"))
        assertEquals(listOf("tool:Photos"), one.remove(album.key).keys())
    }

    @Test
    fun comesBackFromText() {
        val footer = Footer().add(album)
        assertEquals(footer, Footer.decode(footer.encode()))
        assertEquals(Footer(), Footer.decode(null))
        assertEquals(Footer(), Footer.decode("nonsense"))
    }
}
