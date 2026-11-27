package com.btcvolume.notifier

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

@Composable
fun StratHeader(icon: ImageVector, title: String, on: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        IconTitle(icon, title, MaterialTheme.colorScheme.primary)
        Switch(checked = on, onCheckedChange = onToggle)
    }
}

/** Le classement et les barrières BTC, intégrés au menu « Stratégie & configuration spot ». */
@Composable
fun StrategyPack(cfg: Config, update: (Config) -> Unit, tc: TradeConfig) {
    val ctx = LocalContext.current
    var sc by remember { mutableStateOf(StratPrefs.load(ctx)) }
    val set: (StratConfig) -> Unit = {
        sc = it
        StratPrefs.save(ctx, it)
    }
    RankStrategyCard(sc, set, cfg, tc)
    BarrierCards(cfg, tc)
    LabCard(cfg, update)
}

@Composable
fun RankStrategyCard(sc: StratConfig, set: (StratConfig) -> Unit, cfg: Config, tc: TradeConfig) {
    val status by StrategyRunner.rankStatus.collectAsState()
    val tick = rememberTick()
    Accordion(
        key = "strat-rank", icon = OutIcons.Trade, title = "Classement · long et short",
        summary = (if (sc.rankOn) status.ifEmpty { "En marche" }.take(80) else "Arrêtée") +
            (if (sc.rankGateOn && tick >= 0) " · sous barrière " + BarrierGate.names(sc.rankGateMask) else ""),
        switch = sc.rankOn, onSwitch = { set(sc.copy(rankOn = it)) }
    ) {
        GateSection(sc.rankGateOn, sc.rankGateMask) { on, m -> set(sc.copy(rankGateOn = on, rankGateMask = m)) }
        Muted(
            "Le classement trie les jetons par variation sur 24 h glissantes. Les jetons du haut du classement sont excités et se préparent à la baisse : " +
                "en LONG on les laisse de côté et on suit ceux qui montent depuis le bas, en ne gardant que les plus actifs à la hausse sur 5 minutes. " +
                "En SHORT on surveille au contraire les jetons du haut qui commencent à chuter, en ne gardant que les plus actifs à la baisse. " +
                "Le SHORT n'existe qu'en simulation et sur le Futures Testnet."
        )
        Text("LONG · jetons qui montent depuis le bas", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        NumField("Zone excitée exclue : rangs 1 à (N)", sc.rankTopZone.toDouble()) { set(sc.copy(rankTopZone = it.toInt().coerceAtLeast(0))) }
        NumField("Rang maximal surveillé", sc.rankWatchMax.toDouble()) { set(sc.copy(rankWatchMax = it.toInt().coerceAtLeast(2))) }
        NumField("A gagné au moins (places)", sc.rankGain.toDouble()) { set(sc.copy(rankGain = it.toInt().coerceAtLeast(1))) }
        NumField("… sur la fenêtre (minutes)", sc.rankWindowMin.toDouble()) { set(sc.copy(rankWindowMin = it.toInt().coerceIn(1, 60))) }
        NumField("Hausse minimale sur 5 minutes (%)", sc.rankMoveMin) { set(sc.copy(rankMoveMin = it)) }
        NumField("Jetons les plus actifs à la hausse retenus à chaque passage", sc.rankActiveN.toDouble()) { set(sc.copy(rankActiveN = it.toInt().coerceIn(1, 50))) }
        NumField("Variation 24 h minimale (%)", sc.rankVarMin) { set(sc.copy(rankVarMin = it)) }
        NumField("Variation 24 h maximale (%, évite de courir après)", sc.rankVarMax) { set(sc.copy(rankVarMax = it)) }
        NumField("Sortir si le rang dépasse", sc.rankExitBelow.toDouble()) { set(sc.copy(rankExitBelow = it.toInt().coerceAtLeast(1))) }
        NumField("Sortir si le rang recule de (places depuis le meilleur)", sc.rankExitDrop.toDouble()) { set(sc.copy(rankExitDrop = it.toInt().coerceAtLeast(1))) }
        NumField("Durée maximale (minutes)", sc.rankMaxHoldMin.toDouble()) { set(sc.copy(rankMaxHoldMin = it.toInt().coerceAtLeast(1))) }
        NumField("Take-profit de sécurité (%)", sc.rankTp) { set(sc.copy(rankTp = it)) }
        NumField("Stop-loss obligatoire (%)", sc.rankSl) { set(sc.copy(rankSl = it)) }
        SwitchRow(
            "SHORT sur les jetons excités du haut",
            "Simulation ou Futures Testnet seulement. Le journal du 23/11 montrait des shorts perdants : testez d'abord avec le balayage étendu.",
            sc.rankShortOn
        ) { set(sc.copy(rankShortOn = it)) }
        if (sc.rankShortOn) {
            Text("SHORT · jetons du haut qui chutent", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            NumField("Zone surveillée : rangs 1 à (N)", sc.rankShortZone.toDouble()) { set(sc.copy(rankShortZone = it.toInt().coerceAtLeast(1))) }
            NumField("Variation 24 h minimale du jeton excité (%)", sc.rankShortVarMin) { set(sc.copy(rankShortVarMin = it)) }
            NumField("Baisse minimale sur 5 minutes (%)", sc.rankShortMove) { set(sc.copy(rankShortMove = it)) }
            NumField("Jetons les plus actifs à la baisse retenus à chaque passage", sc.rankShortN.toDouble()) { set(sc.copy(rankShortN = it.toInt().coerceIn(1, 50))) }
            NumField("Places perdues au minimum (sur la fenêtre)", sc.rankShortLost.toDouble()) { set(sc.copy(rankShortLost = it.toInt().coerceAtLeast(0))) }
            NumField("Sortir si le rang dépasse (la chute est faite)", sc.rankShortExitBelow.toDouble()) { set(sc.copy(rankShortExitBelow = it.toInt().coerceAtLeast(1))) }
            NumField("Sortir si le jeton remonte de (places depuis son pire rang)", sc.rankShortExitRebound.toDouble()) { set(sc.copy(rankShortExitRebound = it.toInt().coerceAtLeast(1))) }
            NumField("Durée maximale (minutes)", sc.rankShortHoldMin.toDouble()) { set(sc.copy(rankShortHoldMin = it.toInt().coerceAtLeast(1))) }
            NumField("Take-profit (%)", sc.rankShortTp) { set(sc.copy(rankShortTp = it)) }
            NumField("Stop-loss obligatoire (%)", sc.rankShortSl) { set(sc.copy(rankShortSl = it)) }
        }
        if (status.isNotEmpty()) Muted(status)
        ExtendedSweepBlock(
            label = "Balayage étendu du classement, long et short (~20 000 combinaisons)",
            sc = sc, onApply = { set(it) }, title = "Classement",
            make = { c, p ->
                val data = RankDataLoader.load(c, 200, p)
                listOf(3, 6, 12).flatMap { w ->
                    listOf<GBuilder>(RankBuilder(c, data, tc, w, false), RankBuilder(c, data, tc, w, true))
                }
            }
        )
        Muted("Classement reconstitué toutes les 5 minutes à partir de l'historique local : les mouvements plus rapides que 5 minutes ne sont pas visibles. Biais de survie et glissement uniforme.")
    }
}

// ---------------------------------------------------------------- vue « Classement live »

@Composable
fun RankDelta(d: Int) {
    if (d == 0) {
        Muted("=")
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (d > 0) OutIcons.Up else OutIcons.Down,
                contentDescription = null,
                tint = if (d > 0) UpColor else DownColor,
                modifier = Modifier.size(20.dp)
            )
            Text(
                "${abs(d)}",
                color = if (d > 0) UpColor else DownColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun RankingScreen(onView: (String) -> Unit) {
    val rows by RankEngine.rows.collectAsState()
    val status by LiveState.status.collectAsState()
    val micros by RankEngine.calcMicros.collectAsState()
    val warm by RankEngine.warmMin.collectAsState()
    val alerts by History.items.collectAsState()
    val scores by ScoreEngine.scores.collectAsState()
    var onlyScan by remember { mutableStateOf(false) }
    val recent = alerts.filter { System.currentTimeMillis() - it.time < 3_600_000L }.map { it.symbol }.toSet()
    val shown = (if (onlyScan) rows.filter { it.symbol in recent } else rows).take(60)
    val calc = if (micros < 1000) "$micros µs" else String.format(java.util.Locale.US, "%.1f ms", micros / 1000.0)

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { Title("Volume Scanner") }
        item { ChoiceRow(listOf("SCAN" to "Scan par bougie", "RANK" to "Classement live", "ACT" to "Plus actifs"), "RANK") { onView(it) } }
        item {
            AppCard {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(status, fontWeight = FontWeight.SemiBold)
                    Muted("${rows.size} jetons classés en $calc · historique de classement : $warm min")
                    Muted("Variation = (prix actuel − prix d'ouverture 24 h) / prix d'ouverture × 100. Les flèches montrent les places gagnées ou perdues sur 15 minutes.")
                }
            }
        }
        item {
            ChoiceRow(
                listOf("ALL" to "Tous les jetons", "SCAN" to "Retenus par le scan (1 h)"),
                if (onlyScan) "SCAN" else "ALL"
            ) { onlyScan = it == "SCAN" }
        }
        if (shown.isEmpty()) item { Muted("Aucun jeton à afficher pour le moment. Le flux en direct doit être activé (Réglages > Données en direct).") }
        items(shown, key = { it.symbol }) { r ->
            AppCard {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("#${r.rank}", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(48.dp))
                    Column(Modifier.weight(1f)) {
                        TokenLink(r.symbol)
                        SideBadge(scores[r.symbol])
                        Muted("${fmtPrice(r.price)} USDT" + if (!r.v5.isNaN()) " · 5 min ${fmtPct(r.v5)}" else "")
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(fmtPct(r.varPct), color = pnlColor(r.varPct), fontWeight = FontWeight.Bold)
                        RankDelta(r.d15)
                    }
                }
            }
        }
    }
}
