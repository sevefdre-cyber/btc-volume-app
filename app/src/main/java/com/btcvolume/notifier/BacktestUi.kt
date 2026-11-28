package com.btcvolume.notifier

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

fun winPct(r: BtResult): Int = if (r.n == 0) 0 else r.wins * 100 / r.n

@Composable
fun BtLine(label: String, r: BtResult) {
    Text(label, fontWeight = FontWeight.SemiBold)
    if (r.n == 0) {
        Muted("Aucun signal sur la période avec ces réglages.")
    } else {
        Text(
            "${r.n} trades · réussite ${winPct(r)} % · total ${fmtPct(r.totalPct)} · ${fmtPct(r.avgPct)} par trade",
            color = pnlColor(r.totalPct), fontSize = 13.sp
        )
        Muted("Gain moyen ${fmtPct(r.avgWinPct)} · perte moyenne ${fmtPct(r.avgLossPct)} · facteur de profit ${fmtPf(r.profitFactor)} · repli max ${fmtPct(-r.maxDdPct)}")
        Muted("Sorties : TP ${r.tpN} · SL ${r.slN} · suiveur ${r.trailN} · durée max ${r.timeN}")
    }
}

fun sweepLabel(r: SweepRow): String {
    val range = if (r.maxR > 0) "${fmtNum(r.minR)}×–${fmtNum(r.maxR)}×" else "≥ ${fmtNum(r.minR)}×"
    val chg = if (r.minChg > 0) " · hausse ≥ ${fmtNum(r.minChg)} %" else ""
    return "${r.interval}$chg · volume $range · TP ${fmtNum(r.tp)} % / SL ${fmtNum(r.sl)} % · tendance ${if (r.trend) "✓" else "–"} · BTC ${if (r.btc) "✓" else "–"}"
}

@Composable
fun SweepRowCard(rank: Int, r: SweepRow, onApply: () -> Unit) {
    val confirmed = r.valid.n >= 15 && r.valid.avgPct > 0 && r.valid.profitFactor > 1.1
    val verdict = when {
        confirmed -> "✓ confirmé hors échantillon"
        r.valid.n < 15 -> "? trop peu de trades en validation"
        else -> "✗ non confirmé hors échantillon"
    }
    AppCard {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("#$rank · ${sweepLabel(r)}", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(
                "Optimisation : ${r.train.n} trades · ${fmtPct(r.train.avgPct)} par trade · PF ${fmtPf(r.train.profitFactor)} · réussite ${winPct(r.train)} %",
                color = pnlColor(r.train.avgPct), fontSize = 12.sp
            )
            Text(
                "Validation : ${r.valid.n} trades · ${fmtPct(r.valid.avgPct)} par trade · PF ${fmtPf(r.valid.profitFactor)} · réussite ${winPct(r.valid)} %",
                color = pnlColor(r.valid.avgPct), fontSize = 12.sp
            )
            Muted("Sorties en validation : TP ${r.valid.tpN} · SL ${r.valid.slN} · durée max ${r.valid.timeN}")
            Text(
                verdict,
                color = if (confirmed) UpColor else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold, fontSize = 12.sp
            )
            TextButton(onClick = onApply) { Text("Appliquer ces réglages") }
        }
    }
}

@Composable
fun BacktestCard(
    cfg: Config,
    tc: TradeConfig,
    update: (Config) -> Unit,
    updateTc: (TradeConfig) -> Unit
) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<Pair<BtResult, BtResult>?>(null) }
    var sweep by remember { mutableStateOf<List<SweepRow>?>(null) }
    var count by remember { mutableStateOf(60.0) }
    var trail by remember { mutableStateOf(2.0) }
    var hold by remember { mutableStateOf(48.0) }

    AppCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { open = !open },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconTitle(OutIcons.Science, "Backtest et balayage", MaterialTheme.colorScheme.primary)
                Icon(if (open) OutIcons.Less else OutIcons.More, contentDescription = null)
            }
            if (open) {
                Muted("Rejoue vos règles (filtres de scan, intervalle de volume, TP, SL, glissement) sur l'historique récent des cryptos les plus échangées de votre sélection. L'historique est court (environ 3 jours en bougies de 5 min, 10 jours en 15 min) : avec peu de trades, le résultat est peu fiable.")
                NumField("Nombre de cryptos testées", count) { count = it }
                NumField("Durée maximale d'un trade (bougies)", hold) { hold = it }

                Text("Test de vos réglages actuels", fontWeight = FontWeight.SemiBold)
                NumField("Stop suiveur (%) activé après le TP", trail) { trail = it }
                Button(
                    onClick = {
                        busy = true
                        result = null
                        scope.launch {
                            try {
                                val r = withContext(Dispatchers.IO) {
                                    Backtester.run(
                                        cfg, tc, count.toInt().coerceIn(5, 200), trail, hold.toInt(),
                                        { status = it }
                                    )
                                }
                                DebugLog.logAB(cfg, tc, trail, r.first, r.second)
                                result = r
                                status = "Terminé."
                            } catch (e: Exception) {
                                status = "Échec : ${e.message}"
                            }
                            busy = false
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (busy) "Calcul en cours…" else "Lancer le backtest") }
                val r = result
                if (r != null) {
                    BtLine("A · TP fixe +${fmtNum(tc.tpPct)} % / SL −${fmtNum(tc.slPct)} %", r.first)
                    BtLine("B · Stop suiveur ${fmtNum(trail)} % après le TP", r.second)
                }

                Text("Balayage automatique des réglages", fontWeight = FontWeight.SemiBold)
                Muted("Teste environ 380 combinaisons (bougies 5 et 15 min, volume minimum et maximum, TP/SL, avec et sans filtre de tendance, avec et sans filtre BTC) avec sortie à TP fixe. Les 60 % les plus anciens de la période servent à choisir, les 40 % les plus récents à vérifier. Seule la validation compte.")
                Button(
                    onClick = {
                        busy = true
                        sweep = null
                        scope.launch {
                            try {
                                val rows = withContext(Dispatchers.IO) {
                                    Backtester.sweep(cfg, tc, count.toInt().coerceIn(5, 200), hold.toInt()) { status = it }
                                }
                                DebugLog.logSweep("balayage volume (API, bougies récentes)", cfg, tc, rows)
                                sweep = rows
                                status = "Terminé."
                            } catch (e: Exception) {
                                status = "Échec : ${e.message}"
                            }
                            busy = false
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (busy) "Calcul en cours…" else "Lancer le balayage") }
                Text("Balayage « explosion de prix »", fontWeight = FontWeight.SemiBold)
                Muted("Cherche les hausses brutales d'une seule bougie (1 min et 5 min), avec un volume minimal, et compare TP/SL, filtre de tendance et filtre BTC. Même validation hors échantillon. Historique : environ 2 jours en 1 min, 7 jours en 5 min. Le téléchargement est plus long.")
                Button(
                    onClick = {
                        busy = true
                        sweep = null
                        scope.launch {
                            try {
                                val rows = withContext(Dispatchers.IO) {
                                    Backtester.sweepExplosion(cfg, tc, count.toInt().coerceIn(5, 200), hold.toInt()) { status = it }
                                }
                                DebugLog.logSweep("balayage explosion de prix (API, bougies récentes)", cfg, tc, rows)
                                sweep = rows
                                status = "Terminé."
                            } catch (e: Exception) {
                                status = "Échec : ${e.message}"
                            }
                            busy = false
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (busy) "Calcul en cours…" else "Lancer le balayage explosion") }
                if (status.isNotEmpty()) Muted(status)

                val rows = sweep
                if (rows != null) {
                    val eligible = rows.filter { it.train.n >= 30 }
                    val ranked = eligible.sortedByDescending { it.train.avgPct }.take(5)
                    val holdUp = eligible.count { it.train.avgPct > 0 && it.valid.n >= 15 && it.valid.avgPct > 0 }
                    val positiveTrain = eligible.count { it.train.avgPct > 0 }
                    Muted("${rows.size} combinaisons testées · ${eligible.size} avec au moins 30 trades en optimisation · $holdUp restent positives en validation sur $positiveTrain positives en optimisation.")
                    fun avgValid(sel: (SweepRow) -> Boolean): String {
                        val l = rows.filter { sel(it) && it.valid.n >= 10 }
                        return if (l.isEmpty()) "–" else fmtPct(l.map { it.valid.avgPct }.average())
                    }
                    Muted("Effet des filtres (rendement moyen par trade en validation, moyenne des combinaisons) · tendance : avec ${avgValid { it.trend }} / sans ${avgValid { !it.trend }} · BTC : avec ${avgValid { it.btc }} / sans ${avgValid { !it.btc }}")
                    if (ranked.isEmpty()) {
                        Muted("Aucune combinaison avec au moins 30 trades en optimisation : augmentez le nombre de cryptos ou assouplissez les filtres.")
                    }
                    ranked.forEachIndexed { idx, row ->
                        SweepRowCard(idx + 1, row) {
                            update(cfg.copy(interval = row.interval, volThreshold = row.minR, volMax = row.maxR, trendFilter = row.trend, btcFilter = row.btc, explosionMin = row.minChg))
                            updateTc(tc.copy(tpPct = row.tp, slPct = row.sl, autoMinRatio = row.minR))
                            status = "Réglages appliqués : ${sweepLabel(row)}"
                        }
                    }
                    Muted("Avec autant de combinaisons, certaines paraissent bonnes par pur hasard. Une combinaison n'est crédible que si elle reste positive en validation, avec assez de trades, et idéalement si vous la retestez plus tard sur une nouvelle période.")
                }
                Muted("Hypothèses : signal à la clôture de la bougie, entrée à l'ouverture suivante, frais 0,2 % aller-retour, glissement ${fmtNum(tc.simSlippagePct)} %, SL supposé touché avant le TP dans une même bougie. Limite de positions, filtre Bitcoin et profondeur du carnet d'ordres non simulés.")
            }
        }
    }
}


// ---------------------------------------------------------------- Historique local et backtest hors ligne

fun comboLabel(c: Combo): String {
    val range = if (c.maxR > 0) "${fmtNum(c.minR)}×–${fmtNum(c.maxR)}×" else "≥ ${fmtNum(c.minR)}×"
    val chg = if (c.minChg > 0) " · hausse ≥ ${fmtNum(c.minChg)} %" else ""
    return "${c.interval}$chg · volume $range · TP ${fmtNum(c.tp)} % / SL ${fmtNum(c.sl)} % · tendance ${if (c.trend) "✓" else "–"} · BTC ${if (c.btc) "✓" else "–"}"
}

fun aggLine(a: Agg): String =
    "${a.n} trades · ${fmtPct(a.avg)} par trade · PF ${fmtPf(a.pf)} · réussite ${a.winPct} %"

fun fmtEff(d: Double): String = if (d.isNaN()) "–" else fmtPct(d)

@Composable
fun OfflineResultCard(
    r: OffResult,
    cfg: Config,
    tc: TradeConfig,
    update: (Config) -> Unit,
    updateTc: (TradeConfig) -> Unit
) {
    Muted("${r.combos} combinaisons · ${r.symbols} cryptos${r.note}")
    Text("Walk-forward : optimiser, puis vérifier sur la période suivante", fontWeight = FontWeight.SemiBold)
    r.folds.forEachIndexed { i, f ->
        val ch = f.chosen
        val tr = f.train
        val va = f.valid
        if (ch == null || tr == null || va == null) {
            Muted("Période ${i + 1} : aucune combinaison avec assez de trades.")
        } else {
            Text("Période ${i + 1} · ${comboLabel(ch)}", fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Muted("Optimisation : ${aggLine(tr)}")
            Text("Validation : ${aggLine(va)}", color = pnlColor(va.avg), fontSize = 12.sp)
        }
    }
    val p = r.pooled
    if (p.n > 0) {
        Text("Total validé : ${aggLine(p)}", color = pnlColor(p.avg), fontWeight = FontWeight.Bold)
        Muted("Sorties : TP ${p.tp} · SL ${p.sl} · durée max ${p.dur}")
        val verdict = when {
            p.n < 100 -> "? trop peu de trades validés pour conclure"
            p.avg > 0 && p.pf > 1.1 -> "✓ la méthode reste positive hors échantillon"
            else -> "✗ la méthode « optimiser puis trader » n'est pas rentable hors échantillon"
        }
        Text(verdict, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    }

    Muted("Effet des filtres (rendement moyen par trade, moyenne des combinaisons) · tendance : avec ${fmtEff(r.effect[0])} / sans ${fmtEff(r.effect[1])} · BTC : avec ${fmtEff(r.effect[2])} / sans ${fmtEff(r.effect[3])}")

    Text("Meilleures combinaisons sur toute la période", fontWeight = FontWeight.SemiBold)
    if (r.tops.isEmpty()) Muted("Aucune combinaison avec au moins 200 trades.")
    r.tops.forEachIndexed { i, t ->
        AppCard {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("#${i + 1} · ${comboLabel(t.combo)}", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(aggLine(t.all), color = pnlColor(t.all.avg), fontSize = 12.sp)
                Muted("Tranches positives : ${t.posBuckets}/${t.usedBuckets} · sorties TP ${t.all.tp} · SL ${t.all.sl} · durée max ${t.all.dur}")
                TextButton(onClick = {
                    val c = t.combo
                    update(cfg.copy(interval = c.interval, volThreshold = c.minR, volMax = c.maxR, trendFilter = c.trend, btcFilter = c.btc, explosionMin = c.minChg))
                    updateTc(tc.copy(tpPct = c.tp, slPct = c.sl, autoMinRatio = c.minR))
                }) { Text("Appliquer ces réglages") }
            }
        }
    }
    Muted("Limites : biais de survie (seules les cryptos encore cotées sont testées, les jetons effondrés puis retirés manquent), filtres de prix et de volume 24 h non appliqués historiquement, glissement uniforme, SL supposé touché avant le TP dans une même bougie. Un résultat n'est crédible que s'il reste positif en validation et sur la majorité des tranches.")
}

@Composable
fun HistoryCard(
    cfg: Config,
    tc: TradeConfig,
    update: (Config) -> Unit,
    updateTc: (TradeConfig) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var count by remember { mutableStateOf(300.0) }
    var wifiOnly by remember { mutableStateOf(true) }
    var confirmDelete by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var hold by remember { mutableStateOf(48.0) }
    var nSym by remember { mutableStateOf(300.0) }
    var result by remember { mutableStateOf<OffResult?>(null) }
    var evRes by remember { mutableStateOf<EvResult?>(null) }
    val running by HistState.running.collectAsState()
    val hStatus by HistState.status.collectAsState()
    val done by HistState.done.collectAsState()
    val total by HistState.total.collectAsState()
    val errors by HistState.errors.collectAsState()
    val info by HistState.info.collectAsState()
    val lastErr by HistState.lastError.collectAsState()

    LaunchedEffect(running) {
        withContext(Dispatchers.IO) { HistState.refresh(ctx) }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Supprimer l'historique ?") },
            text = { Text("Les bougies téléchargées seront effacées du téléphone. Vous pourrez les télécharger à nouveau.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    HistoryStore.clear(ctx)
                    HistState.refresh(ctx)
                    HistState.status.value = ""
                }) { Text("Supprimer", color = DownColor) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Annuler") } }
        )
    }

    val runBt: (List<Combo>) -> Unit = { combos ->
        busy = true
        result = null
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) {
                    OfflineBacktest.run(ctx, cfg, tc, combos, nSym.toInt().coerceIn(5, 500), hold.toInt(), 90) { status = it }
                }
                DebugLog.logOffline(if (combos.any { it.minChg > 0 }) "balayage explosion de prix (historique local)" else "balayage volume (historique local)", cfg, tc, r)
                result = r
                status = "Terminé."
            } catch (e: Exception) {
                status = "Échec : ${e.message}"
            }
            busy = false
        }
    }

    val progressTxt = if (total > 0) {
        " · $done/$total" + (if (errors > 0) " · $errors erreur(s)" else "")
    } else ""

    AppCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { open = !open },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconTitle(OutIcons.Storage, "Historique local et backtest 12 mois", MaterialTheme.colorScheme.primary)
                Icon(if (open) OutIcons.Less else OutIcons.More, contentDescription = null)
            }
            if (open) {
                Muted("Télécharge une fois l'historique des cryptos les plus échangées : 12 mois en bougies de 15 min et 1 h, 3 mois en 5 min, et en 3 min pour BTC (12 mois) et les 100 premières cryptos (3 mois). Ensuite, les backtests tournent sans réseau et sur une bien plus longue période.")
                Text("1. Historique sur le téléphone", fontWeight = FontWeight.SemiBold)
                Muted(if (info.isEmpty()) "Aucun historique téléchargé." else info)
                NumField("Nombre de cryptos (les plus liquides)", count) { count = it }
                SwitchRow(
                    "Wi-Fi seulement",
                    "Le téléchargement représente de l'ordre de 0,5 Go. Il continue en arrière-plan et reprend s'il est interrompu.",
                    wifiOnly
                ) { wifiOnly = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { HistoryService.start(ctx, count.toInt().coerceIn(20, 500), wifiOnly, 3) },
                        enabled = !running,
                        modifier = Modifier.weight(1f)
                    ) { Text("Télécharger") }
                    OutlinedButton(
                        onClick = { HistoryService.stop(ctx) },
                        enabled = running,
                        modifier = Modifier.weight(1f)
                    ) { Text("Arrêter") }
                }
                if (hStatus.isNotEmpty()) Muted(hStatus + progressTxt)
                if (errors > 0) {
                    Muted("Une erreur correspond à un fichier (une crypto dans une taille de bougie) qui n'a pas pu être téléchargé. Quelques erreurs sont normales (cryptos retirées de la cote) ; beaucoup d'erreurs signalent un problème de connexion.")
                }
                if (lastErr.isNotEmpty()) Muted("Dernière erreur : $lastErr")
                OutlinedButton(
                    onClick = { confirmDelete = true },
                    enabled = !running,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Supprimer l'historique") }

                Text("2. Backtest sur l'historique local", fontWeight = FontWeight.SemiBold)
                Muted("Méthode « walk-forward » : la meilleure combinaison est choisie sur la période passée, puis jugée sur la période suivante, trois fois de suite. C'est la mesure la plus honnête de ce que donnerait « optimiser puis trader ».")
                NumField("Nombre de cryptos testées", nSym) { nSym = it }
                NumField("Durée maximale d'un trade (bougies)", hold) { hold = it }
                Button(
                    onClick = { runBt(OfflineBacktest.volumeCombos()) },
                    enabled = !busy && !running,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (busy) "Calcul en cours…" else "Balayage volume (12 mois)") }
                OutlinedButton(
                    onClick = { runBt(OfflineBacktest.explosionCombos()) },
                    enabled = !busy && !running,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Balayage explosion de prix (12 mois)") }
                Muted("Balayage étendu : repère les hausses brutales (de 2 à 10 %) une seule fois, puis évalue environ 90 000 combinaisons de filtres, de TP/SL et de durées. Affiche un seuil de hasard pour ne pas se laisser tromper par le grand nombre d'essais.")
                OutlinedButton(
                    onClick = {
                        busy = true
                        evRes = null
                        scope.launch {
                            try {
                                val r = withContext(Dispatchers.IO) {
                                    EventSweep.run(ctx, cfg, tc, nSym.toInt().coerceIn(5, 500)) { status = it }
                                }
                                DebugLog.logEvents(cfg, tc, r)
                                evRes = r
                                status = "Terminé."
                            } catch (e: Exception) {
                                status = "Échec : ${e.message}"
                            }
                            busy = false
                        }
                    },
                    enabled = !busy && !running,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Balayage étendu par événements (~90 000)") }
                if (status.isNotEmpty()) Muted(status)
                val r = result
                if (r != null) OfflineResultCard(r, cfg, tc, update, updateTc)
                val ev = evRes
                if (ev != null) EvResultCard(ev, cfg, tc, update, updateTc)
            }
        }
    }
}
