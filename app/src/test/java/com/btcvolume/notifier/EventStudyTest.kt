package com.btcvolume.notifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Étude d'événements : résultat d'une entrée, mèche, calme avant, séquence, médiane et statistiques. */
class EventStudyTest {
    private val n = 40
    private val d = 1e-6

    private fun arr(v: Float) = FloatArray(n) { v }

    /** Marché plat : ouverture 100, haut 100,5, bas 99,5, clôture 100 ; l'entrée se fait à l'ouverture de la bougie 11. */
    private fun flat() = arrayOf(arr(100f), arr(100.5f), arr(99.5f), arr(100f))

    @Test fun objectifAtteintAvantLeStop() {
        val (o, h, l, c) = flat()
        h[15] = 105.5f
        val r = EventStudy.outcome(o, h, l, c, DoubleArray(n) { 100.0 }, DoubleArray(n) { 100.0 }, 10)!!
        assertTrue(r.hit5)
        assertFalse(r.hit10)
        assertEquals(5.5, r.mfe, d)
        assertEquals(4.8, r.fixed, d)                // +5 % − 0,2 % de frais
    }

    @Test fun stopAvantObjectif() {
        val (o, h, l, c) = flat()
        l[12] = 97.9f
        h[14] = 106f
        val r = EventStudy.outcome(o, h, l, c, DoubleArray(n) { 100.0 }, DoubleArray(n) { 100.0 }, 10)!!
        assertFalse(r.hit5)
        assertEquals(-2.3, r.fixed, d)               // −2 % − 0,2 % − 0,1 % de glissement du stop
    }

    @Test fun leStopPasseAvantLObjectifDansUneMemeBougie() {
        val (o, h, l, c) = flat()
        h[13] = 106f
        l[13] = 97f
        val r = EventStudy.outcome(o, h, l, c, DoubleArray(n) { 100.0 }, DoubleArray(n) { 100.0 }, 10)!!
        assertFalse(r.hit5)
        assertEquals(-2.3, r.fixed, d)
    }

    @Test fun sortieSuiveuseSousLEma() {
        val (o, h, l, c) = flat()
        c[11] = 101.5f
        c[12] = 103f
        c[13] = 100.9f
        val r = EventStudy.outcome(o, h, l, c, DoubleArray(n) { 101.0 }, DoubleArray(n) { 90.0 }, 10)!!
        assertEquals(0.7, r.tr7, 1e-3)               // sortie à la clôture 100,9 : +0,9 % − 0,2 % (100,9 n'est pas exact en Float)
    }

    @Test fun finDeLHorizonSortALaCloture() {
        val (o, h, l, c) = flat()
        val r = EventStudy.outcome(o, h, l, c, DoubleArray(n) { 100.0 }, DoubleArray(n) { 100.0 }, 10, horizon = 5)!!
        assertEquals(-0.2, r.fixed, d)
    }

    @Test fun pasDeBougieSuivante() {
        val (o, h, l, c) = flat()
        assertNull(EventStudy.outcome(o, h, l, c, DoubleArray(n) { 100.0 }, DoubleArray(n) { 100.0 }, n - 1))
    }

    @Test fun mecheHaute() {
        assertEquals(4.0 / 9.0, EventStudy.wickRatio(100f, 108f, 99f, 104f), 1e-6)
        assertEquals(0.0, EventStudy.wickRatio(100f, 100f, 100f, 100f), 0.0)
    }

    @Test fun moyenneDesAmplitudes() {
        assertEquals(3.0, EventStudy.meanRange(DoubleArray(10) { it.toDouble() }, 2, 5), d)
    }

    @Test fun sequenceDeBougies() {
        val body = doubleArrayOf(0.2, 1.5, 2.0, 1.1, 3.0)
        assertEquals(3, EventStudy.seqCount(body, 4, 1.0))
        assertEquals(0, EventStudy.seqCount(body, 1, 1.0))
    }

    @Test fun mediane() {
        assertEquals(3.0, EventStudy.median(floatArrayOf(5f, 1f, 3f, 2f, 4f), 0, 5), d)
        assertEquals(2.5, EventStudy.median(floatArrayOf(4f, 1f, 3f, 2f), 0, 4), d)
    }

    @Test fun statistiquesDUnLot() {
        val a = EventStudy.Outcome(true, false, 5.5, 4.8, 3.0, 2.0)
        val b = EventStudy.Outcome(false, false, 0.5, -2.3, -2.3, -2.3)
        val row = EventStudy.rowOf("test", listOf(Pair(0L, a), Pair(3_600_000L, b)), 1.0)
        assertEquals(2, row.n)
        assertEquals(2.0, row.perMonth, d)
        assertEquals(2, row.clusters)
        assertEquals(50.0, row.hit5, d)
        assertEquals(1.25, row.fixed, d)
        assertEquals(3.0, row.mfeMed, d)
        assertEquals(0.35, row.tr7, d)
        assertEquals(3.0 / 2.3, row.tr7Pf, 1e-9)
        assertEquals(0.0, row.fixedT, d)             // moins de 3 groupes : pas de statistique t
    }

    @Test fun lotVide() {
        val row = EventStudy.rowOf("vide", emptyList(), 3.0)
        assertEquals(0, row.n)
        assertNotNull(row.label)
    }

    @Test fun lesEvenementsDeLaMemeFenetreFormentUnSeulGroupe() {
        val a = EventStudy.Outcome(false, false, 1.0, 1.0, 1.0, 1.0)
        val row = EventStudy.rowOf("groupes", listOf(Pair(0L, a), Pair(60_000L, a), Pair(120_000L, a), Pair(7_200_000L, a)), 1.0)
        assertEquals(4, row.n)
        assertEquals(2, row.clusters)
    }

    @Test fun lectureAvecPeuDEvenements() {
        val few = EventStudy.rowOf("peu", listOf(Pair(0L, EventStudy.Outcome(true, true, 9.0, 4.8, 4.8, 4.8))), 3.0)
        assertTrue(EventStudy.verdict(few, few).contains("Trop peu"))
    }

    @Test fun parametresSelonLaTailleDeBougie() {
        val p3 = EventStudy.params("3m")
        val p5 = EventStudy.params("5m")
        val p15 = EventStudy.params("15m")
        assertEquals(160, p3.horizon)                 // 8 h
        assertEquals(96, p5.horizon)
        assertEquals(32, p15.horizon)
        assertEquals(90, p3.days)
        assertEquals(365, p15.days)
        assertEquals(0.8, p3.rangeCap, 1e-9)
        assertEquals(0.8 * Math.sqrt(5.0 / 3.0), p5.rangeCap, 1e-9)
        assertEquals(0.8 * Math.sqrt(5.0), p15.rangeCap, 1e-9)
        assertEquals(100, p3.nTok)
        assertEquals(300, p15.nTok)
    }
}
