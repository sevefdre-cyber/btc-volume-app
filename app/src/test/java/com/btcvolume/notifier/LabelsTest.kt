package com.btcvolume.notifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test fun famillesDEtat() {
        assertEquals("OPEN", statusKind(true, ""))
        assertEquals("TP", statusKind(false, "TP"))
        assertEquals("SL", statusKind(false, "SL"))
        assertEquals("RANG", statusKind(false, "RANG"))
        assertEquals("DUREE", statusKind(false, "DUREE"))
        assertEquals("MANUEL", statusKind(false, "MANUAL"))
        assertEquals("MANUEL", statusKind(false, "MANUEL"))
        assertEquals("AUTRE", statusKind(false, "INCONNU"))
    }

    @Test fun chaqueEtatADuTexteEtUneExplication() {
        for (k in STATUS_KINDS) {
            assertTrue(k, statusText(k).isNotBlank())
            assertTrue(k, statusExplanation(k).isNotBlank())
        }
        assertEquals("Take-profit atteint", statusText("TP"))
    }

    @Test fun reglesDeSortieSelonLaStrategie() {
        assertTrue(exitRulesText("RANK").contains("rang"))
        assertTrue(exitRulesText("").contains("vous la clôturez"))
    }
}
