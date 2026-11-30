package com.btcvolume.notifier

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Règle du filtre de barrière : bougie ±x %, croisement DIF / DEA, attentes, refroidissement, chauffe. */
class BarrierLogicTest {
    private val n = 80
    private val thr = 0.65

    private fun ret(vararg p: Pair<Int, Double>): DoubleArray {
        val r = DoubleArray(n)
        for ((i, v) in p) r[i] = v
        return r
    }

    /** DIF au-dessus du DEA à partir de [from] (croisement haussier) ; avec up = false : DIF sous le DEA à partir de [from]. */
    private fun dif(from: Int, up: Boolean = true) = DoubleArray(n) { if ((it >= from) == up) 1.0 else -1.0 }

    private val dea = DoubleArray(n)

    private fun fires(r: DoubleArray, d: DoubleArray?, wc: Int, wcd: Int, dir: Int): IntArray =
        BarrierLogic.fires(r, d, if (d == null) null else dea, thr, wc, wcd, dir)

    @Test fun sansMacd_uneGrosseBougieDeclenche() {
        assertArrayEquals(intArrayOf(50), fires(ret(50 to 1.0), null, 3, 6, 1))
    }

    @Test fun sansMacd_leShortEstLeMiroir() {
        assertArrayEquals(intArrayOf(50), fires(ret(50 to -1.0), null, 3, 6, -1))
        assertArrayEquals(intArrayOf(), fires(ret(50 to -1.0), null, 3, 6, 1))
    }

    @Test fun refroidissement_deuxDeclenchementsDansLeMemeSensSontEspaces() {
        val r = ret(50 to 1.0, 51 to 1.0, 52 to 1.0, 54 to 1.0)
        assertArrayEquals(intArrayOf(50, 54), fires(r, null, 3, 6, 1))
    }

    @Test fun chauffe_aucunDeclenchementAvantLesPremieresBougies() {
        assertArrayEquals(intArrayOf(), fires(ret(10 to 1.0), null, 3, 6, 1))
    }

    @Test fun bougieDabord_puisCroisement_ouvreAuCroisement() {
        assertArrayEquals(intArrayOf(52), fires(ret(50 to 1.0), dif(52), 3, 6, 1))
    }

    @Test fun bougieDabord_croisementTropTard_neDeclenchePas() {
        assertArrayEquals(intArrayOf(), fires(ret(50 to 1.0), dif(56), 3, 6, 1))
    }

    @Test fun croisementDabord_puisBougie_ouvreALaBougie() {
        assertArrayEquals(intArrayOf(45), fires(ret(45 to 1.0), dif(40), 3, 6, 1))
    }

    @Test fun croisementDabord_bougieTropTardSelonLaLimite() {
        assertArrayEquals(intArrayOf(), fires(ret(50 to 1.0), dif(40), 3, 6, 1))
        assertArrayEquals(intArrayOf(50), fires(ret(50 to 1.0), dif(40), 3, 0, 1))   // 0 = sans limite
    }

    @Test fun shortAvecMacd_bougieBaissierePuisCroisementBaissier() {
        assertArrayEquals(intArrayOf(52), fires(ret(50 to -1.0), dif(52, up = false), 3, 6, -1))
    }

    @Test fun macdContraire_uneBougieHaussiereSeuleNeDeclenchePas() {
        val d = DoubleArray(n) { -1.0 }           // DIF toujours sous le DEA
        assertArrayEquals(intArrayOf(), fires(ret(50 to 1.0), d, 3, 6, 1))
    }

    @Test fun etatDattente_sansMacd() {
        val txt = BarrierLogic.waiting(ret(), null, null, BarCfg(thr = thr, macd = 0))
        assertTrue(txt, txt.contains("±0.65"))
    }

    @Test fun etatDattente_croisementHaussierFait() {
        val txt = BarrierLogic.waiting(ret(), DoubleArray(n) { 1.0 }, dea, BarCfg(thr = thr))
        assertTrue(txt, txt.contains("croisement haussier fait"))
        assertTrue(txt, txt.contains("+0.65"))
    }

    @Test fun etatDattente_croisementBaissierFait() {
        val txt = BarrierLogic.waiting(ret(), DoubleArray(n) { -1.0 }, dea, BarCfg(thr = thr))
        assertTrue(txt, txt.contains("croisement baissier fait"))
    }

    @Test fun etatDattente_bougieVueEtCroisementAttendu() {
        val txt = BarrierLogic.waiting(ret(n - 1 to 1.0), DoubleArray(n) { -1.0 }, dea, BarCfg(thr = thr, waitCross = 3))
        assertTrue(txt, txt.contains("attente du croisement haussier"))
    }

    @Test fun intervalleDeCorps_uneBougieTropGrosseNeDeclenchePas() {
        // corps de 1,0 % : dans [0,2 ; 2,0[ elle déclenche, dans [0,2 ; 0,8[ elle est exclue
        assertArrayEquals(intArrayOf(50), BarrierLogic.fires(ret(50 to 1.0), null, null, 0.2, 3, 6, 1, 2.0))
        assertArrayEquals(intArrayOf(), BarrierLogic.fires(ret(50 to 1.0), null, null, 0.2, 3, 6, 1, 0.8))
    }

    @Test fun intervalleDeCorps_laBorneMaximaleEstExclue() {
        assertArrayEquals(intArrayOf(), BarrierLogic.fires(ret(50 to 1.0), null, null, 0.2, 3, 6, 1, 1.0))
    }

    @Test fun intervalleDeCorps_sansBorneMaximaleLeComportementEstInchange() {
        assertArrayEquals(intArrayOf(50), BarrierLogic.fires(ret(50 to 8.0), null, null, 0.65, 3, 6, 1))
    }

    @Test fun etatDattente_indiqueLaBorneMaximale() {
        val txt = BarrierLogic.waiting(ret(), DoubleArray(n) { 1.0 }, dea, BarCfg(thr = thr, thrMax = 2.0))
        assertTrue(txt, txt.contains("< 2"))
    }
}
