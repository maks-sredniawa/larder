package com.maksforge.larder.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairingLinkTest {
    private val key = "A".repeat(43)

    @Test
    fun `reads what the server prints`() {
        val link =
            PairingLink.parse(
                " larder://pair?a=100.64.0.1%3A8790&a=192.168.1.5%3A8790&c=CODE&k=$key&n=Home+PC+%C5%BB&v=1\n",
            )
        assertEquals(PairingLink("Home PC Ż", key, "CODE", listOf("100.64.0.1:8790", "192.168.1.5:8790")), link)
    }

    @Test
    fun `refuses anything else`() {
        listOf(
            "",
            "https://example.com",
            "larder://other?v=1&k=$key&c=C&a=h:1",
            "larder://pair?v=2&k=$key&c=C&a=h:1",
            "larder://pair?v=1&k=short&c=C&a=h:1",
            "larder://pair?v=1&k=$key&a=h:1",
            "larder://pair?v=1&k=$key&c=C",
            "larder://pair?v=1&k=$key&c=C&a=user%40host%3A1",
            "larder://pair?v=1&k=$key&c=C&a=host%2Fpath",
        ).forEach { assertNull(it, PairingLink.parse(it)) }
    }
}
