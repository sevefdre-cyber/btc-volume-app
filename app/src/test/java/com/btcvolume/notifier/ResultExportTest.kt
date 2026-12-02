package com.btcvolume.notifier

import org.junit.Assert.assertEquals
import org.junit.Test

class ResultExportTest {
    @Test fun nomDeFichierSansAccentsNiSymboles() {
        assertEquals("etude-d-evenements-compression-puis-explosion", ResultExport.fileSafe("Étude d'événements · compression puis explosion"))
        assertEquals("balayage-barriere-btc-3m", ResultExport.fileSafe("balayage-Barrière BTC 3m"))
    }

    @Test fun nomVideDevientResultats() {
        assertEquals("resultats", ResultExport.fileSafe("  ·· "))
    }
}
