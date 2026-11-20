package com.celue.ai.ui.strategy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResultViewTest {

    private val json = """
        {
          "net": -170000,
          "lines": [
            {"play":"special","level":0,"numbers":[7],"zodiacs":[],"hit":true,"m":48000,"net":47000},
            {"play":"special","level":0,"numbers":[8],"zodiacs":[],"hit":false,"m":48000,"net":-1000},
            {"play":"lianXiao","level":2,"numbers":[],"zodiacs":["马","鼠"],"hit":false,"m":4500,"net":-1000},
            {"play":"lianMa","level":2,"numbers":[3,9],"zodiacs":[],"hit":true,"m":64000,"net":63000}
          ],
          "plays": [
            {"play":"special","level":0,"lines":2,"hits":1,"net":46000},
            {"play":"lianXiao","level":2,"lines":1,"hits":0,"net":-1000},
            {"play":"lianMa","level":2,"lines":1,"hits":1,"net":63000}
          ],
          "observation": {"specialZodiac":true,"flatZodiacs":["马","鼠"],"flatNumbers":[3,9]}
        }
    """.trimIndent()

    @Test fun parsesPlaysAndLines() {
        val r = ResultParse.parse(json)!!
        assertEquals(-170000L, r.netMilli)
        assertEquals(3, r.plays.size)
        val special = r.plays[0]
        assertEquals("special", special.play)
        assertEquals(2, special.lines.size)
        assertEquals(listOf(7), special.lines[0].numbers)
        assertTrue(special.lines[0].hit)
        assertEquals(46000L, special.netMilli)
        val lx = r.plays[1]
        assertEquals(listOf("马", "鼠"), lx.lines[0].zodiacs)
        assertEquals(listOf(3, 9), r.plays[2].lines[0].numbers)
    }

    @Test fun parsesObservation() {
        val o = ResultParse.parse(json)!!.observation!!
        assertTrue(o.specialZodiac)
        assertEquals(listOf("马", "鼠"), o.flatZodiacs)
        assertEquals(listOf(3, 9), o.flatNumbers)
    }

    @Test fun missingOrBadJsonIsNull() {
        assertNull(ResultParse.parse(null))
        assertNull(ResultParse.parse(""))
        assertNull(ResultParse.parse("{bad"))
        assertNull(ResultParse.parse("""{"net":1}"""))
    }

    @Test fun observationIsSeparateFromScores() {
        val r = ResultParse.parse(json)!!
        assertEquals(2, r.observation!!.flatZodiacs.size)
        assertFalse(r.plays.any { it.play == "specialZodiac" || it.play == "flatZodiac" })
    }

    @Test fun parsesPassAndVerdict() {
        val json = """{"net":0,"verdict":"reward","plays":[{"play":"special","level":0,"lines":1,"hits":1,"pass":true}],"lines":[]}"""
        val r = ResultParse.parse(json)!!
        assertEquals("reward", r.verdict)
        assertEquals(true, r.plays.first().pass)
    }
}
