package com.btcvolume.notifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IndTest {
    @Test fun emaDUneSerieConstanteResteConstante() {
        val e = Ind.ema(DoubleArray(50) { 5.0 }, 10)
        assertEquals(5.0, e[49], 1e-9)
    }

    @Test fun macdDifDevientPositifApresUneHausseEtDepasseLeDea() {
        val x = DoubleArray(80) { if (it < 60) 100.0 else 110.0 }
        val l = Ind.macdLines(x, 12, 26, 9)
        assertTrue(l[0][62] > 0.0)               // DIF positif juste après le saut
        assertTrue(l[0][62] > l[1][62])          // le DEA est plus lent : DIF au-dessus de DEA
    }

    @Test fun macdDifDevientNegatifApresUneBaisse() {
        val x = DoubleArray(80) { if (it < 60) 100.0 else 90.0 }
        val l = Ind.macdLines(x, 12, 26, 9)
        assertTrue(l[0][62] < 0.0)
        assertTrue(l[0][62] < l[1][62])
    }
}
