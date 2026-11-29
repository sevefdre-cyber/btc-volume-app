package com.btcvolume.notifier

import org.junit.Assert.assertEquals
import org.junit.Test

/** Libellés des badges de stratégie et emojis de clôture. */
class LabelsTest {
    @Test fun nomsCourtsDesStrategies() {
        assertEquals("Scan", strategyShortName("SCAN"))
        assertEquals("Classement", strategyShortName("RANK"))
        assertEquals("Labo", strategyShortName("LAB:60"))
        assertEquals("Jeton 3m", strategyShortName("TOK3"))
        assertEquals("Jeton 15m", strategyShortName("TOK15"))
        assertEquals("Jeton 1h", strategyShortName("TOK60"))
        assertEquals("Test filtre", strategyShortName("BAR15"))
        assertEquals("Manuel", strategyShortName(""))
    }

    @Test fun emojisDeCloture() {
        assertEquals("🎯", closeEmoji("TP"))
        assertEquals("🛑", closeEmoji("SL"))
        assertEquals("📊", closeEmoji("RANG"))
        assertEquals("✋", closeEmoji("MANUEL"))
        assertEquals("🏁", closeEmoji("INCONNU"))
    }
}
