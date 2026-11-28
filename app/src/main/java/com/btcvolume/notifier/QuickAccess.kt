package com.btcvolume.notifier

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Scan de volume : la stratégie des alertes (marche / arrêt, sous filtre, mode manuel / semi-auto / automatique). */
@Composable
fun ScanStrategyCard(tc: TradeConfig, updateTc: (TradeConfig) -> Unit) {
    Accordion(
        key = "strat-scan", icon = OutIcons.Tune, title = "Scan de volume · achats des alertes",
        summary = scanSummary(tc),
        switch = tc.scanOn, onSwitch = { updateTc(tc.copy(scanOn = it)) }
    ) {
        run {
            Muted("Le scan détecte les pics de volume et propose ou exécute l'achat selon le mode choisi. Le montant, le take-profit, le stop-loss et les protections se règlent dans Trade > Options de trade.")
                        GateSection(tc.scanGateOn, tc.scanGateMask) { on, m -> updateTc(tc.copy(scanGateOn = on, scanGateMask = m)) }
                        Text("Déclenchement des ordres")
                        ChoiceRow(
                            listOf("MANUAL" to "Manuel", "SEMI" to "Semi-auto", "AUTO" to "Automatique"),
                            tc.trigger
                        ) { updateTc(tc.copy(trigger = it)) }
                        Muted(
                            when (tc.trigger) {
                                "SEMI" -> "Chaque alerte affiche un bouton « Acheter » dans la notification. Rien n'est acheté sans votre appui."
                                "AUTO" -> "L'application achète seule les alertes qui respectent les filtres ci-dessous et les protections."
                                else -> "Vous achetez vous-même depuis la fiche du jeton, après confirmation."
                            }
                        )
                        NumField("Entrées maximales par scan (achats automatiques)", tc.maxEntriesPerScan.toDouble()) {
                            updateTc(tc.copy(maxEntriesPerScan = it.toInt().coerceAtLeast(1)))
                        }
                        NumField("Durée maximale des achats du scan (minutes, 0 = aucune)", tc.holdMin.toDouble()) {
                            updateTc(tc.copy(holdMin = it.toInt().coerceAtLeast(0)))
                        }
                        if (tc.trigger == "AUTO") {
                            NumField("Ratio de volume minimum pour acheter (×)", tc.autoMinRatio) {
                                updateTc(tc.copy(autoMinRatio = it))
                            }
                            SwitchRow(
                                "Acheter seulement si la bougie monte",
                                "Ignore les pics de volume accompagnés d'une baisse de prix",
                                tc.buyOnlyUp
                            ) { updateTc(tc.copy(buyOnlyUp = it)) }
                            if (tc.env == "REAL") {
                                SwitchRow(
                                    "Autoriser l'automatique en réel",
                                    "Sans cette case, aucun achat automatique n'est fait en mode réel.",
                                    tc.realAutoOk
                                ) { updateTc(tc.copy(realAutoOk = it)) }
                            }
                        }
        }
    }
}

@Composable
private fun StrategyRow(
    id: String, cfg: Config, update: (Config) -> Unit, tc: TradeConfig, updateTc: (TradeConfig) -> Unit,
    sc: StratConfig, setSc: (StratConfig) -> Unit
) {
    when (id) {
        "scan" -> ScanStrategyCard(tc, updateTc)
        "rank" -> RankStrategyCard(sc, setSc, cfg, tc)
        "lab" -> LabCard(cfg, update)
        else -> BarrierCard("TOK3")
    }
}

/**
 * Accès rapide : le filtre de barrière BTC (qui ouvre ou ferme la porte), les stratégies qui travaillent sous ce filtre,
 * celles qui travaillent hors filtre, et les outils de données et de backtest.
 */
@Composable
fun QuickAccessScreen(cfg: Config, update: (Config) -> Unit, tc: TradeConfig, updateTc: (TradeConfig) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val ctx = LocalContext.current
    var sc by remember { mutableStateOf(StratPrefs.load(ctx)) }
    val setSc: (StratConfig) -> Unit = {
        sc = it
        StratPrefs.save(ctx, it)
    }
    // une stratégie est « sous filtre » si le chef d'orchestre est actif ou si elle a sa propre case « sous la barrière »
    val under = ArrayList<String>()
    val outside = ArrayList<String>()
    if (tc.condOn || tc.scanGateOn) under.add("scan") else outside.add("scan")
    if (tc.condOn || sc.rankGateOn) under.add("rank") else outside.add("rank")
    if (tc.condOn) under.add("lab") else outside.add("lab")
    outside.add("tok")
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(OutIcons.Back, contentDescription = "Fermer") }
                Text("Accès rapide", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            }
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MarketToggle(tc, updateTc)
                Text("Filtre de barrière flux BTC", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = MaterialTheme.colorScheme.primary)
                Muted("Les barrières ne sont pas des stratégies : ce sont des filtres. Elles ne tradent pas, elles ouvrent ou ferment la porte, et les stratégies travaillent sous ce filtre.")
                ConductorCard(tc, updateTc)
                BarrierCards(cfg, tc)

                Text("Stratégies actives sous filtre de barrière", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = MaterialTheme.colorScheme.primary)
                if (under.isEmpty()) {
                    Muted("Aucune stratégie sous filtre. Activez le chef d'orchestre, ou la case « Fonctionner sous la barrière » d'une stratégie : elle apparaît alors ici.")
                }
                for (id in under) StrategyRow(id, cfg, update, tc, updateTc, sc, setSc)

                Text("Stratégies hors filtre de barrière", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = MaterialTheme.colorScheme.primary)
                if (outside.isEmpty()) Muted("Aucune stratégie hors filtre.")
                for (id in outside) StrategyRow(id, cfg, update, tc, updateTc, sc, setSc)

                Text("Données et backtests", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = MaterialTheme.colorScheme.primary)
                Accordion("tools-backtest", OutIcons.Science, "Backtest", "Tester les stratégies sur l'historique", wrapCards = true) { BacktestCard(cfg, tc, update, updateTc) }
                Accordion("tools-history", OutIcons.Storage, "Historique des données", "Données téléchargées sur le téléphone", wrapCards = true) { HistoryCard(cfg, tc, update, updateTc) }
            }
        }
    }
}
