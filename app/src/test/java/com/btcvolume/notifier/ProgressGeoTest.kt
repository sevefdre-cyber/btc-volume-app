package com.btcvolume.notifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Positions relatives sur la barre SL | ENTRÉE | TP1 | TP2 | TP3. */
class ProgressGeoTest {
    private val d = 1e-9

    @Test fun long_leStopEstAZeroEtLeDernierObjectifAUn() {
        val g = progressGeo(100.0, 98.0, listOf(102.0, 104.0, 106.0), 101.0, short = false)
        assertEquals(0.25, g.entryX, d)                       // 2 % de stop pour 8 % de course totale
        assertEquals(0.5, g.tpX[0], d)
        assertEquals(0.75, g.tpX[1], d)
        assertEquals(1.0, g.tpX[2], d)
        assertEquals(0.375, g.markerX!!, d)
    }

    @Test fun short_lesNiveauxSontDansLeSensDuGain() {
        val g = progressGeo(100.0, 102.0, listOf(98.0, 96.0, 94.0), 99.0, short = true)
        assertEquals(0.25, g.entryX, d)
        assertEquals(1.0, g.tpX[2], d)
        assertEquals(0.375, g.markerX!!, d)
    }

    @Test fun lePrixSurLeStopOuAuDernierObjectif() {
        assertEquals(0.0, progressGeo(100.0, 98.0, listOf(104.0), 98.0, false).markerX!!, d)
        assertEquals(1.0, progressGeo(100.0, 98.0, listOf(104.0), 104.0, false).markerX!!, d)
    }

    @Test fun sansPrixPasDeMarqueur() {
        assertNull(progressGeo(100.0, 98.0, listOf(104.0), null, false).markerX)
        assertNotNull(progressGeo(100.0, 98.0, listOf(104.0), 100.0, false).markerX)
    }

    @Test fun unSeulObjectif() {
        val g = progressGeo(100.0, 99.0, listOf(103.0), 100.0, false)
        assertEquals(0.25, g.entryX, d)
        assertEquals(1, g.tpX.size)
    }
}
