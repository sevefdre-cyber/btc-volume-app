package com.btcvolume.notifier

import org.junit.Assert.assertEquals
import org.junit.Test

/** Cooldown après achat d'un jeton. */
class BuyCooldownTest {
    private val min = 60_000L
    private val now = 100_000_000L

    private fun pos(sym: String, env: String, status: String, open: Long, close: Long = 0L) = Position(
        id = open, symbol = sym, mode = env, entryPrice = 1.0, qty = 1.0, cost = 15.0, tp = 1.1, sl = 0.9,
        orderListId = -1L, status = status, exitPrice = 0.0, pnl = 0.0, closeReason = "", openTime = open, closeTime = close
    )

    @Test fun positionClotureeIlYA10MinutesAvecUnCooldownDe30() {
        val list = listOf(pos("BLUR", "SIM", "CLOSED", now - 60 * min, now - 10 * min))
        assertEquals(20 * min, BuyCooldown.remainingMs(list, "BLUR", "SIM", now, 30))
    }

    @Test fun cooldownTermine() {
        val list = listOf(pos("BLUR", "SIM", "CLOSED", now - 120 * min, now - 40 * min))
        assertEquals(0L, BuyCooldown.remainingMs(list, "BLUR", "SIM", now, 30))
    }

    @Test fun cooldownADeuxMinutesEstDesactive() {
        val list = listOf(pos("BLUR", "SIM", "CLOSED", now - 10 * min, now - 1 * min))
        assertEquals(0L, BuyCooldown.remainingMs(list, "BLUR", "SIM", now, 0))
    }

    @Test fun autreJetonOuAutreEnvironnementNeCompteQuePourLuiMeme() {
        val list = listOf(pos("BLUR", "SIM", "CLOSED", now - 10 * min, now - 5 * min))
        assertEquals(0L, BuyCooldown.remainingMs(list, "PNUT", "SIM", now, 30))
        assertEquals(0L, BuyCooldown.remainingMs(list, "BLUR", "FTEST", now, 30))
    }

    @Test fun positionOuverteCompteDepuisSonOuverture() {
        val list = listOf(pos("WCT", "SIM", "OPEN", now - 5 * min))
        assertEquals(25 * min, BuyCooldown.remainingMs(list, "WCT", "SIM", now, 30))
    }

    @Test fun laPlusRecenteDesPositionsFaitFoi() {
        val list = listOf(
            pos("BLUR", "SIM", "CLOSED", now - 300 * min, now - 100 * min),
            pos("BLUR", "SIM", "CLOSED", now - 60 * min, now - 10 * min)
        )
        assertEquals(20 * min, BuyCooldown.remainingMs(list, "BLUR", "SIM", now, 30))
    }

    @Test fun aucunHistorique() {
        assertEquals(0L, BuyCooldown.remainingMs(emptyList(), "BLUR", "SIM", now, 30))
    }
}
