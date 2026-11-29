package com.btcvolume.notifier

import org.junit.Assert.assertEquals
import org.junit.Test

/** Disposition des bulles et effet du doigt. */
class WaterLayoutTest {
    @Test fun troisBullesSurUnEcranEtroitFontDeuxColonnes() {
        val p = gridPlan(3, 360f, 430f, 600f)
        assertEquals(2, p.cols)
        assertEquals(2, p.rows)
        assertEquals(180f, p.cell, 1e-3f)
    }

    @Test fun uneSeuleBulleEstPlafonnee() {
        val p = gridPlan(1, 360f, 430f, 210f)
        assertEquals(1, p.cols)
        assertEquals(210f, p.cell, 1e-3f)
    }

    @Test fun neufBullesRestentDansLaZone() {
        val p = gridPlan(9, 360f, 600f, 1000f)
        assertEquals(120f, p.cell, 1e-3f)
        assertEquals(true, p.cols * p.cell <= 360f + 1e-3f && p.rows * p.cell <= 600f + 1e-3f)
    }

    @Test fun effetDuDoigtDecroitAvecLaDistance() {
        assertEquals(1f, fingerWeight(0f, 100f), 1e-6f)
        assertEquals(0.25f, fingerWeight(50f, 100f), 1e-6f)
        assertEquals(0f, fingerWeight(100f, 100f), 1e-6f)
        assertEquals(0f, fingerWeight(250f, 100f), 1e-6f)
    }
}
