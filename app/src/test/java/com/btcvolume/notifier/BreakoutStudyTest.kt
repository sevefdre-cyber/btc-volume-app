package com.btcvolume.notifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Étude « cassure du calme » : schémas de sortie, cumuls par fenêtre, libellés et lecture. */
class BreakoutStudyTest {
    private val n = 40
    private val d = 1e-3

    private fun flat() = arrayOf(FloatArray(n) { 100.5f }, FloatArray(n) { 99.5f }, FloatArray(n) { 100f })   // haut, bas, clôture
    private val ema = DoubleArray(n) { 100.0 }

    @Test fun achat_objectifDeTroisPourCentAtteint() {
        val (h, l, c) = flat()
        h[12] = 103.5f
        val o = BreakoutStudy.outcomes(h, l, c, ema, 10, 1, 100.0, 160)
        assertEquals(2.8, o[0].toDouble(), d)          // stop 2 %, TP 3 % : +3 − 0,2
        assertEquals(-0.2, o[1].toDouble(), d)         // TP 5 % non atteint : sortie à la clôture finale
    }

    @Test fun achat_stopTouchePlusTard() {
        val (h, l, c) = flat()
        l[12] = 97.5f
        val o = BreakoutStudy.outcomes(h, l, c, ema, 10, 1, 100.0, 160)
        for (xi in 0 until 4) assertEquals(-2.3, o[xi].toDouble(), d)          // stop 2 % touché
        for (xi in 0 until 4) assertEquals(-0.2, o[4 + xi].toDouble(), d)      // stop 3 % (97) non touché
    }

    @Test fun bougieDEntree_seuleLaClotureCompte() {
        val (h, l, c) = flat()
        l[10] = 90f                  // la mèche basse de la bougie d'entrée est ignorée
        c[10] = 97.5f                // sa clôture sous le stop de 2 % : stoppé
        val o = BreakoutStudy.outcomes(h, l, c, ema, 10, 1, 100.0, 160)
        assertEquals(-2.3, o[0].toDouble(), d)
        assertEquals(-0.2, o[4].toDouble(), d)         // stop 3 % (97) non touché : le reste est plat, sortie à la clôture finale
    }

    @Test fun short_objectifEtStop() {
        val (h, l, c) = flat()
        l[12] = 96.5f
        val o = BreakoutStudy.outcomes(h, l, c, ema, 10, -1, 100.0, 160)
        assertEquals(2.8, o[0].toDouble(), d)          // TP 3 % vers le bas
        val (h2, l2, c2) = flat()
        h2[11] = 102.5f
        val o2 = BreakoutStudy.outcomes(h2, l2, c2, ema, 10, -1, 100.0, 160)
        assertEquals(-2.3, o2[0].toDouble(), d)        // stop 2 % vers le haut
    }

    @Test fun sortieSuiveuseEma25() {
        val (h, l, c) = flat()
        c[13] = 99.5f
        val o = BreakoutStudy.outcomes(h, l, c, ema, 10, 1, 100.0, 160)
        assertEquals(-0.7, o[3].toDouble(), d)         // sortie à la clôture 99,5 sous l'EMA : −0,5 − 0,2
    }

    @Test fun libelles() {
        assertEquals("stop 3 % · TP 5 %", BreakoutStudy.label(5))
        assertEquals("stop 3 % · sortie EMA(25)", BreakoutStudy.label(7))
    }

    @Test fun cumulParFenetre() {
        val a = BreakoutStudy.Agg(10)
        a.add(0, FloatArray(BreakoutStudy.NOUT) { 1f })
        a.add(0, FloatArray(BreakoutStudy.NOUT) { 3f })
        a.add(2, FloatArray(BreakoutStudy.NOUT) { 5f })
        assertEquals(3, a.n)
        assertEquals(2, a.clusters())
        assertEquals(3.0, a.stats()[0].first, d)       // moyenne par événement
        assertEquals(0.0, a.stats()[0].second, d)      // moins de 3 fenêtres : pas de statistique t
        a.add(3, FloatArray(BreakoutStudy.NOUT) { 1f })
        assertEquals(2.2188, a.stats()[0].second, 1e-3)   // moyennes de fenêtres 2 ; 5 ; 1
    }

    @Test fun lectureAvecPeuDeCassures() {
        val b = BreakoutStudy.Block("t", 5, 1.0, 5, "", List(BreakoutStudy.NOUT) { 0.0 }, List(BreakoutStudy.NOUT) { 0.0 })
        assertTrue(BreakoutStudy.verdict(b, b).contains("Trop peu"))
    }

    @Test fun lectureSansAvantageDemontre() {
        val ev = BreakoutStudy.Block("t", 200, 10.0, 150, "", List(BreakoutStudy.NOUT) { 0.4 }, List(BreakoutStudy.NOUT) { 1.0 })
        val base = BreakoutStudy.Block("b", 500, 10.0, 300, "", List(BreakoutStudy.NOUT) { -0.2 }, List(BreakoutStudy.NOUT) { -3.0 })
        assertTrue(BreakoutStudy.verdict(ev, base).contains("Aucun avantage"))
    }

    @Test fun lectureAvecAvantageADemontrer() {
        val ev = BreakoutStudy.Block("t", 200, 10.0, 150, "", List(BreakoutStudy.NOUT) { 1.0 }, List(BreakoutStudy.NOUT) { 3.5 })
        val base = BreakoutStudy.Block("b", 500, 10.0, 300, "", List(BreakoutStudy.NOUT) { -0.2 }, List(BreakoutStudy.NOUT) { -3.0 })
        assertTrue(BreakoutStudy.verdict(ev, base).contains("À confirmer"))
    }
}
