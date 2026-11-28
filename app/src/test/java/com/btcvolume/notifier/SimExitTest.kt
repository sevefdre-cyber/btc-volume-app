package com.btcvolume.notifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Simulation de sortie du balayage : stop avant take-profit dans une même bougie, durée maximale, frais, long et short. */
class SimExitTest {
    private val n = 10
    private val delta = 1e-4

    /** Bougies plates (haut 100,5 / bas 99,5 / clôture 100) ; [override] remplace une bougie (indice, haut, bas, clôture). */
    private fun series(vararg override: DoubleArray): Series {
        val h = FloatArray(n) { 100.5f }
        val l = FloatArray(n) { 99.5f }
        val c = FloatArray(n) { 100f }
        for (o in override) {
            val i = o[0].toInt()
            h[i] = o[1].toFloat()
            l[i] = o[2].toFloat()
            c[i] = o[3].toFloat()
        }
        return Series(LongArray(n) { it * 60_000L }, FloatArray(n) { 100f }, h, l, c)
    }

    @Test fun longTakeProfit() {
        val s = series(doubleArrayOf(3.0, 103.0, 99.5, 102.0))
        assertEquals(1.8, BarrierSweep.simExit(s, 2, 1, 2.0, 1.0, 5), delta)       // +2 % − 0,2 % de frais
    }

    @Test fun longStopLoss() {
        val s = series(doubleArrayOf(3.0, 100.5, 98.5, 99.0))
        assertEquals(-1.3, BarrierSweep.simExit(s, 2, 1, 2.0, 1.0, 5), delta)      // −1 % − 0,2 % − 0,1 % de glissement du stop
    }

    @Test fun leStopPasseAvantLeTakeProfitDansUneMemeBougie() {
        val s = series(doubleArrayOf(3.0, 103.0, 98.0, 100.0))
        assertEquals(-1.3, BarrierSweep.simExit(s, 2, 1, 2.0, 1.0, 5), delta)
    }

    @Test fun sortieALaDureeMaximale() {
        val s = series(doubleArrayOf(4.0, 100.5, 99.5, 101.0))
        assertEquals(0.8, BarrierSweep.simExit(s, 2, 1, 2.0, 1.0, 3), delta)       // dernière bougie tenue : indice 4, clôture 101
    }

    @Test fun shortTakeProfit() {
        val s = series(doubleArrayOf(3.0, 100.5, 97.5, 98.0))
        assertEquals(1.8, BarrierSweep.simExit(s, 2, -1, 2.0, 1.0, 5), delta)
    }

    @Test fun shortStopLoss() {
        val s = series(doubleArrayOf(3.0, 101.5, 99.5, 101.0))
        assertEquals(-1.3, BarrierSweep.simExit(s, 2, -1, 2.0, 1.0, 5), delta)
    }

    @Test fun entreeApresLaFinDesDonnees() {
        val s = series()
        assertTrue(BarrierSweep.simExit(s, n, 1, 2.0, 1.0, 5).isNaN())
    }
}
