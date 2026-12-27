package cc.skysparkle.sparkledns

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.LongBuffer

class ExceptionsTest {

    private fun set(vararg domains: String) = domains.map { DomainHash.of(it) }.sorted().toLongArray()

    private val lists = LongBuffer.wrap(set("ads.example.com", "tracker.net", "metrics.shop.org"))
    private val none = LongArray(0)

    @Test
    fun anExceptionFreesTheDomainAndItsSubdomains() {
        val allowed = set("tracker.net")

        assertFalse(isBlockedIn("tracker.net", lists, none, allowed))
        assertFalse(isBlockedIn("cdn.tracker.net.", lists, none, allowed))
        assertTrue(isBlockedIn("ads.example.com", lists, none, allowed))
    }

    @Test
    fun anExceptionForTheParentCoversWhatTheListHasBelowIt() {
        assertFalse(isBlockedIn("metrics.shop.org", lists, none, set("shop.org")))
        assertFalse(isBlockedIn("a.metrics.shop.org", lists, none, set("shop.org")))
    }

    @Test
    fun anExceptionForASubdomainLeavesTheRestBlocked() {
        val allowed = set("login.tracker.net")

        assertFalse(isBlockedIn("login.tracker.net", lists, none, allowed))
        assertTrue(isBlockedIn("tracker.net", lists, none, allowed))
        assertTrue(isBlockedIn("cdn.tracker.net", lists, none, allowed))
    }

    @Test
    fun theClosestOwnRuleWins() {
        val custom = set("ads.shop.org")
        val allowed = set("shop.org")

        assertTrue(isBlockedIn("ads.shop.org", EMPTY_SET, custom, allowed))
        assertTrue(isBlockedIn("x.ads.shop.org", EMPTY_SET, custom, allowed))
        assertFalse(isBlockedIn("www.shop.org", lists, custom, allowed))
        assertFalse(isBlockedIn("ok.ads.shop.org", EMPTY_SET, custom, set("ok.ads.shop.org")))
    }
}
