package com.btcvolume.notifier

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Portes des filtres (priorité au sens le plus récent) et chef d'orchestre. */
class BarrierGateTest {
    private var now = 10_000_000L
    private val min = 60_000L

    @Before fun avant() {
        BarrierGate.reset()
        BarrierGate.clock = { now }
    }

    @After fun apres() {
        BarrierGate.reset()
        BarrierGate.clock = { System.currentTimeMillis() }
    }

    @Test fun laPorteSOuvrePuisExpire() {
        BarrierGate.update("BAR3", 1, 30)
        assertTrue(BarrierGate.allowsDir(1, 1))
        now += 29 * min
        assertTrue(BarrierGate.allowsDir(1, 1))
        now += 2 * min
        assertFalse(BarrierGate.allowsDir(1, 1))
    }

    @Test fun leSensInverseDeLaMemeBarriereRemplaceLePrecedent() {
        BarrierGate.update("BAR3", 1, 30)
        BarrierGate.update("BAR3", -1, 30)          // la durée de 30 min n'est pas écoulée
        assertFalse(BarrierGate.allowsDir(1, 1))
        assertTrue(BarrierGate.allowsDir(1, -1))
    }

    @Test fun uneNouvelleBarriereFermeLesAutresDeSensContraire() {
        BarrierGate.update("BAR15", 1, 90)
        assertTrue(BarrierGate.allowsDir(2, 1))
        val fermees = BarrierGate.update("BAR3", -1, 30)
        assertEquals(listOf("BAR15"), fermees)
        assertFalse(BarrierGate.allowsDir(2, 1))
        assertTrue(BarrierGate.allowsDir(1, -1))
    }

    @Test fun lesBarrieresDeMemeSensRestentOuvertes() {
        BarrierGate.update("BAR15", 1, 90)
        val fermees = BarrierGate.update("BAR3", 1, 30)
        assertTrue(fermees.isEmpty())
        assertTrue(BarrierGate.allowsDir(2, 1))
        assertTrue(BarrierGate.allowsDir(1, 1))
    }

    @Test fun lesBarrieresNonChoisiesSontIgnorees() {
        BarrierGate.update("BAR3", 1, 30)
        assertFalse(BarrierGate.allowsDir(2, 1))     // seule la 15 min est retenue
        assertFalse(BarrierGate.allowsDir(4, 1))
        assertTrue(BarrierGate.allowsDir(7, 1))
    }

    @Test fun chefDOrchestre_inactifLaisseToutPasser() {
        assertTrue(Conductor.allows(TradeConfig(), "LONG", "RANK"))
        assertTrue(Conductor.allows(TradeConfig(), "SHORT", "SCAN"))
    }

    @Test fun chefDOrchestre_actifBloqueTantQueLeFiltreEstFerme() {
        val tc = TradeConfig(condOn = true, condMask = 1)
        assertFalse(Conductor.allows(tc, "LONG", "RANK"))
        assertFalse(Conductor.allows(tc, "LONG", ""))             // achat manuel
        BarrierGate.update("BAR3", 1, 30)
        assertTrue(Conductor.allows(tc, "LONG", "RANK"))
        assertFalse(Conductor.allows(tc, "SHORT", "RANK"))        // le filtre est ouvert en LONG seulement
    }

    @Test fun chefDOrchestre_leModeJetonSeulResteIndependant() {
        val tc = TradeConfig(condOn = true, condMask = 7)
        assertTrue(Conductor.allows(tc, "LONG", "TOK3"))
        assertTrue(Conductor.allows(tc, "SHORT", "TOK3"))
        assertTrue(Conductor.allows(tc, "LONG", "TOK15"))
        assertTrue(Conductor.allows(tc, "SHORT", "TOK60"))
    }
}
