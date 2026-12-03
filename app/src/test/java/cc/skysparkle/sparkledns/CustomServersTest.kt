package cc.skysparkle.sparkledns

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomServersTest {
    @Test
    fun keepsServersThroughSaving() {
        val servers = listOf(
            CustomServer("a1", "https://dns.example.org/dns-query", "1.2.3.4, 5.6.7.8", http3 = true),
            CustomServer("b2"),
        )
        assertEquals(servers, CustomServers.decode(CustomServers.encode(servers)))
    }

    @Test
    fun tabsAndLineBreaksDoNotBreakTheList() {
        val saved = CustomServers.encode(listOf(CustomServer("a1", "https://dns.example.org/\tq\n", "")))
        val read = CustomServers.decode(saved)
        assertEquals(1, read.size)
        assertEquals("a1", read[0].id)
    }

    @Test
    fun skipsDamagedLines() {
        assertEquals(emptyList<CustomServer>(), CustomServers.decode(""))
        assertEquals(listOf(CustomServer("ok", "https://x.org/", "", false)), CustomServers.decode("broken\nok\thttps://x.org/\t\t0\n\tno-id\t\t0"))
    }

    @Test
    fun nameIsTheHostOnceTheAddressIsValid() {
        assertEquals("", CustomServer("a").name)
        assertEquals("dns.example.org", CustomServer("a", " https://dns.example.org/dns-query ").name)
        val provider = CustomServer("a", "https://dns.example.org/dns-query", "9.9.9.9").toProvider()
        assertTrue(provider.id.startsWith(CustomServers.PREFIX))
        assertEquals(listOf("9.9.9.9"), provider.bootstrap)
    }
}
