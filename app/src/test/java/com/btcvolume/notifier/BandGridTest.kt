package com.btcvolume.notifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Grille des intervalles de corps de bougie balayés de 0 à 9 %. */
class BandGridTest {
    @Test fun filtresBtc_quaranteCinqIntervallesEtCinqCentQuatreVingtCinqJeux() {
        val g = BGrid("3m", false)
        assertEquals(45, g.bands.size)            // 36 paires (min, max) + 9 « min et au-delà »
        assertEquals(585, g.sets.size)            // 45 intervalles × (sans MACD + 3 réglages × 2 attentes × 2 attentes)
    }

    @Test fun modeJeton_vingtEtUnIntervalles() {
        val g = BGrid("15m", true)
        assertEquals(21, g.bands.size)
        assertEquals(273, g.sets.size)
    }

    @Test fun lesBornesVontDeZeroANeufPourCent() {
        for (tf in listOf("3m", "15m", "1h")) {
            for (token in listOf(false, true)) {
                val g = BGrid(tf, token)
                assertEquals(0.0, g.edges.first(), 0.0)
                assertEquals(9.0, g.edges.last(), 0.0)
                assertTrue(g.bands.all { it[0] >= 0.0 && (it[1].isInfinite() || (it[1] <= 9.0 && it[1] > it[0])) })
            }
        }
    }

    @Test fun lApplicationDUnIntervalleRegleLeMinimumEtLeMaximum() {
        val g = BGrid("3m", false)
        val i = g.bands.indexOfFirst { it[0] == 0.65 && it[1] == 2.0 }
        val cfg = g.applier(intArrayOf(i, 0, 0, 0), 0, 3, 0)(BarCfg())
        assertEquals(0.65, cfg.thr, 0.0)
        assertEquals(2.0, cfg.thrMax, 0.0)
        val open = g.bands.indexOfFirst { it[0] == 1.0 && it[1].isInfinite() }
        assertEquals(100.0, g.applier(intArrayOf(open, 0, 0, 0), 0, 3, 0)(BarCfg()).thrMax, 0.0)
    }
}
