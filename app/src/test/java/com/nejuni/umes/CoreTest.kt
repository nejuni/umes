package com.nejuni.umes

import com.nejuni.umes.core.Address
import com.nejuni.umes.core.Hosts
import com.nejuni.umes.core.LoadTurns
import com.nejuni.umes.core.Pressure
import com.nejuni.umes.core.SleepRules
import com.nejuni.umes.core.TabFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    private val list = setOf("doubleclick.net", "connect.facebook.net")

    @Test fun blocksThirdPartyAds() {
        assertTrue(Hosts.shouldBlock("ad.g.doubleclick.net", "www.example.com", list))
        assertTrue(Hosts.shouldBlock("connect.facebook.net", "news.bbc.co.uk", list))
    }

    @Test fun keepsFirstPartyAndLookalikes() {
        assertFalse(Hosts.shouldBlock("ad.doubleclick.net", "www.doubleclick.net", list))
        assertFalse(Hosts.shouldBlock("notdoubleclick.net", "example.com", list))
        assertFalse(Hosts.shouldBlock("facebook.net", "example.com", list))
        assertFalse(Hosts.shouldBlock("doubleclick.net", "", list))
    }

    @Test fun findsSites() {
        assertEquals("bbc.co.uk", Hosts.site("news.bbc.co.uk"))
        assertEquals("example.com", Hosts.site("a.b.example.com"))
        assertEquals("me.github.io", Hosts.site("me.github.io"))
        assertEquals("192.168.1.1", Hosts.site("192.168.1.1"))
    }

    @Test fun readsListLines() {
        assertEquals("ads.com", Hosts.parseLine("0.0.0.0 ads.com # note"))
        assertEquals("ads.com", Hosts.parseLine("||ads.com^"))
        assertEquals("ads.com", Hosts.parseLine("ads.com"))
        assertNull(Hosts.parseLine("# comment"))
        assertNull(Hosts.parseLine("127.0.0.1 localhost"))
        assertNull(Hosts.parseLine("0.0.0.0 0.0.0.0"))
        assertNull(Hosts.parseLine("||ads.com^\$third-party"))
    }

    @Test fun readsTheAddressBar() {
        val search = "https://s.test/?q=%s"
        assertEquals("https://example.com/a", Address.resolve("example.com/a", search))
        assertEquals("http://192.168.0.1:8080", Address.resolve("192.168.0.1:8080", search))
        assertEquals("https://s.test/?q=hello+world", Address.resolve(" hello world ", search))
        assertEquals("https://s.test/?q=3.14", Address.resolve("3.14", search))
        assertNull(Address.resolve("  ", search))
    }

    @Test fun shortensTheSleepWait() {
        assertEquals(30 * SleepRules.MINUTE, SleepRules.waitMs(30, Pressure.NONE, false))
        assertEquals(10 * SleepRules.MINUTE, SleepRules.waitMs(120, Pressure.NONE, true))
        assertEquals(5 * SleepRules.MINUTE, SleepRules.waitMs(30, Pressure.WARNING, false))
        assertEquals(0L, SleepRules.waitMs(30, Pressure.CRITICAL, false))
    }

    @Test fun busyTabsStayAwake() {
        assertNull(SleepRules.awakeBecause(TabFacts()))
        assertEquals("playing media", SleepRules.awakeBecause(TabFacts(playing = true)))
        assertEquals("just stopped playing", SleepRules.awakeBecause(TabFacts(quietForMs = 500)))
    }

    @Test fun queuesBackgroundLoads() {
        val timers = ArrayList<Pair<Long, () -> Unit>>()
        val turns = LoadTurns(4) { delay, task -> timers.add(delay to task) }
        val begun = ArrayList<Int>()
        (1..4).forEach { id -> turns.request(id) { begun.add(id) } }
        assertEquals(listOf(1, 2), begun)
        turns.finished(1)
        assertEquals(listOf(1, 2, 3), begun)
        turns.started(2)
        // The 2 s timers: only the loads that never started give up their turn.
        timers.filter { it.first == 2_000L }.take(3).forEach { it.second() }
        assertEquals(listOf(1, 2, 3, 4), begun)
        assertEquals(2, turns.runningCount())
    }
}
