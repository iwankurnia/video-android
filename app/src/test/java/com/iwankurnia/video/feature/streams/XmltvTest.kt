package com.iwankurnia.video.feature.streams

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.io.ByteArrayInputStream

class XmltvTest {
    private fun stream(name: String) = javaClass.getResourceAsStream("/streams/$name")!!

    /** 30 Nov 2026, 18:30 in Jakarta (+0700) = 11:30 UTC. */
    private val now = Xmltv.parseTime("20261130183000 +0700")!!

    private fun titles(g: XmltvGuide, ch: String) = g.programmes.filter { it.channel == ch }.map { it.title }

    @Test fun `times with zones, without seconds and without zone`() {
        assertEquals(Xmltv.parseTime("20261130113000 +0000"), now)
        assertEquals(Xmltv.parseTime("202611301130 +0000"), now)
        assertEquals(Xmltv.parseTime("20261130113000"), now)
        assertEquals(Xmltv.parseTime("20261130113000 Z"), now)
        assertEquals(Xmltv.parseTime("20261130063000 -05:00"), now)
        assertEquals(1796038200000L, now)
        assertNull(Xmltv.parseTime("garbage"))
        assertNull(Xmltv.parseTime("20261340000000 +0000"))
        assertNull(Xmltv.parseTime("20261130113000 +7"))
    }

    @Test fun `keeps the wanted channels for the next 24 hours`() {
        val g = Xmltv.parse(stream("guide.xml"), KXmlParser(), now, setOf("kota24.id", "lautbiru.id"), setOf("parliament live"))
        // Ended and too-far-ahead programmes go; ids are lower-cased.
        assertEquals(listOf("Evening news", "Weather & traffic"), titles(g, "kota24.id"))
        assertEquals(listOf("Reef nights", "Deep blue"), titles(g, "lautbiru.id"))
        // Brought in by its display name; the unreadable start is skipped.
        assertEquals(listOf("Question time"), titles(g, "parliament"))
        assertTrue(titles(g, "other.id").isEmpty())
    }

    @Test fun `first title wins and entities are decoded`() {
        val g = Xmltv.parse(stream("guide.xml"), KXmlParser(), now)
        assertEquals("Evening news", g.programmes.first { it.channel == "kota24.id" }.title)
    }

    @Test fun `a missing stop is the next start, or an hour`() {
        val g = Xmltv.parse(stream("guide.xml"), KXmlParser(), now)
        val reef = g.programmes.first { it.title == "Reef nights" }
        val deep = g.programmes.first { it.title == "Deep blue" }
        assertEquals(deep.startMs, reef.stopMs)
        assertEquals(deep.startMs + 3600_000, deep.stopMs)
    }

    @Test fun `no filter keeps every channel`() {
        val g = Xmltv.parse(stream("guide.xml"), KXmlParser(), now)
        assertEquals(listOf("Not wanted"), titles(g, "other.id"))
    }

    @Test fun `display names map to channel ids`() {
        val g = Xmltv.parse(stream("guide.xml"), KXmlParser(), now)
        assertEquals("kota24.id", g.names["kota news 24"])
        assertEquals("kota24.id", g.names["k24"])
        assertEquals("parliament", g.names["parliament live"])
    }

    @Test fun `gzip is detected by its bytes`() {
        val plain = Xmltv.parse(stream("guide.xml"), KXmlParser(), now)
        val zipped = Xmltv.parse(stream("guide.xml.gz"), KXmlParser(), now)
        assertEquals(plain, zipped)
    }

    @Test fun `a file cut short keeps what came before the break`() {
        val g = Xmltv.parse(stream("truncated.xml"), KXmlParser(), now)
        assertEquals(listOf("Evening news", "Weather & traffic"), titles(g, "kota24.id"))
        assertEquals(listOf("Not wanted"), titles(g, "other.id"))
        assertTrue(titles(g, "parliament").isEmpty())
    }

    @Test fun `not xml at all gives an empty guide`() {
        val g = Xmltv.parse(ByteArrayInputStream("hello".toByteArray()), KXmlParser(), now)
        assertTrue(g.programmes.isEmpty())
    }

    @Test fun `now and next`() {
        val g = Xmltv.parse(stream("guide.xml"), KXmlParser(), now)
        val (cur, next) = Xmltv.nowAndNext(g.programmes.filter { it.channel == "kota24.id" }, now)
        assertEquals("Evening news", cur?.title)
        assertEquals("Weather & traffic", next?.title)
        val (none, first) = Xmltv.nowAndNext(g.programmes.filter { it.channel == "kota24.id" }, now - 3 * 3600_000)
        assertNull(none)
        assertEquals("Evening news", first?.title)
    }

    @Test fun `a short window keeps only what is on soon`() {
        val g = Xmltv.parse(stream("guide.xml"), KXmlParser(), now, windowMs = 30 * 60_000)
        assertEquals(listOf("Evening news"), titles(g, "kota24.id"))
    }
}
