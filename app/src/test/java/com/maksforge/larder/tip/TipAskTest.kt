package com.maksforge.larder.tip

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class TipAskTest {
    private val installedAt = Instant.parse("2026-09-01T08:00:00Z")
    private val monthLater = installedAt + TIP_ASK_AFTER

    private fun due(
        asked: Boolean = false,
        transfers: Int = TIP_ASK_AFTER_TRANSFERS,
        now: Instant = monthLater,
    ) = tipAskDue(asked, transfers, installedAt, now)

    @Test
    fun `due once installed a month with enough transfers`() {
        assertTrue(due())
    }

    @Test
    fun `not due a millisecond short of the month`() {
        assertFalse(due(transfers = 1_000, now = monthLater.minusMillis(1)))
    }

    @Test
    fun `not due one transfer short`() {
        assertFalse(due(transfers = TIP_ASK_AFTER_TRANSFERS - 1, now = monthLater.plus(TIP_ASK_AFTER)))
    }

    @Test
    fun `never again once answered`() {
        assertFalse(due(asked = true, transfers = 1_000, now = monthLater.plus(TIP_ASK_AFTER)))
    }
}
