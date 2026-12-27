package cc.skysparkle.sparkledns

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AmberStoneTest {

    @Test
    fun shortensNamesFromTheLeft() {
        assertEquals("doubleclick.net", caughtLabel("www.DoubleClick.net."))
        assertEquals("graph.facebook.com", caughtLabel("graph.facebook.com"))
        assertEquals("app-measurement.com", caughtLabel("region1.very-long-name.app-measurement.com"))
        assertTrue(caughtLabel("a-single-name-that-is-far-too-long-for-the-stone.com").length <= MAX_CAUGHT_LENGTH)
        assertEquals("localhost", caughtLabel("localhost"))
    }

    @Test
    fun fillsTheStoneInOrder() {
        assertEquals(listOf("a", "b", null, null), trap(emptyList(), listOf("a", "b"), 4))
        assertEquals(listOf(null, null, null, null), trap(emptyList(), emptyList(), 4))
    }

    @Test
    fun aNewNameTakesThePlaceOfTheOldest() {
        // Newest first: "e" came in, "a" is the oldest and drops out
        assertEquals(listOf("e", "b", "c", "d"), trap(listOf("a", "b", "c", "d"), listOf("e", "d", "c", "b", "a"), 4))
    }

    @Test
    fun namesThatAreAlreadyInsideStayWhereTheyAre() {
        val before = listOf("a", "b", "c", "d")

        assertEquals(before, trap(before, listOf("c", "a", "d", "b"), 4))
        assertEquals(before, trap(before, listOf("a", "a", "b", "c", "d"), 4))
    }
}
