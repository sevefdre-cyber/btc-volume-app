package com.btcvolume.notifier

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BarrierCards(cfg: Config, tc: TradeConfig) {
    Accordion(key = "bar-help", icon = OutIcons.Assess, title = "Filtres de barrière BTC · principe", summary = "Comment un filtre s'ouvre") {
        Muted(
            "Un filtre de barrière lit les bougies fermées de Bitcoin. Ordre : 1) on attend une bougie d'au moins ±x %. " +
                "2) Si le croisement du MACD (DIF contre DEA) arrive avant la bougie, on attend une autre bougie de +x % (croisement haussier) " +
                "ou de −x % (croisement baissier) ; le filtre s'ouvre à la fermeture de cette bougie. " +
                "Si la bougie vient d'abord, on attend le croisement dans le même sens. " +
                "Priorité au sens : dès que les conditions du sens inverse sont remplies, le filtre inverse s'ouvre tout de suite, " +
                "même si la durée d'ouverture du précédent n'est pas écoulée. " +
                "Un filtre ne ferme jamais une position : les sorties restent TP, SL, rang ou durée. " +
                "Le balayage 3 min demande l'historique 3 minutes : relancez son téléchargement."
        )
    }
    for (id in listOf("BAR3", "BAR15", "BAR60")) BarrierCard(id)
}

/** Chef d'orchestre : applique le filtre de barrière à toutes les entrées (sauf mode jeton seul). */
@Composable
fun ConductorCard(tc: TradeConfig, updateTc: (TradeConfig) -> Unit) {
    val tick = rememberTick()
    Accordion(
        key = "strat-conductor", icon = OutIcons.Block, title = "Chef d'orchestre · filtre sur toutes les entrées",
        summary = if (tick >= 0) conductorSummary(tc) else "",
        switch = tc.condOn, onSwitch = { updateTc(tc.copy(condOn = it)) }
    ) {
        Muted(
            "Actif, il ne laisse passer aucune entrée (scan, classement, laboratoire, achats manuels) tant qu'un filtre choisi " +
                "n'est pas ouvert dans le sens de l'entrée : filtre LONG pour acheter, filtre SHORT pour vendre à découvert. " +
                "Seul le mode jeton seul reste indépendant de Bitcoin. Les sorties (TP, SL, durée, arrêt d'urgence) ne sont jamais bloquées. " +
                "Les filtres choisis doivent être activés."
        )
        BarrierMaskRows(tc.condMask) { updateTc(tc.copy(condMask = it)) }
    }
}

private fun combosLabel(id: String): String = when (id) {
    "TOK3", "TOK15", "TOK60" -> "~10 000 combinaisons"
    else -> "~63 000 combinaisons"
}

@Composable
fun BarrierCard(id: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var bc by remember { mutableStateOf(BarPrefs.load(ctx, id)) }
    val set: (BarCfg) -> Unit = {
        bc = it
        BarPrefs.save(ctx, id, it)
    }
    val statuses by BarrierEngine.status.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var res by remember { mutableStateOf<BResult?>(null) }
    val token = BarPrefs.isToken(id)
    val tick = rememberTick()
    Accordion(
        key = "strat-$id", icon = if (token) OutIcons.Science else OutIcons.Assess, title = BarPrefs.title(id),
        summary = if (!bc.on) "Arrêtée"
        else if (token) (statuses[id] ?: ("À l'écoute des bougies de " + BarPrefs.tfLabel(id))).take(90)
        else (if (tick >= 0) "Porte : " + BarrierGate.describe(id) else ""),
        switch = bc.on, onSwitch = { set(bc.copy(on = it)) }
    ) {
            Muted(
                if (token) {
                    "Même règle (bougie puis MACD) sur la bougie de ${BarPrefs.tfLabel(id)} de chaque jeton actif, sans attendre Bitcoin. Les 25 jetons les plus mobiles sont analysés à chaque clôture."
                } else {
                    "Filtre sur les bougies de ${BarPrefs.tf(id)} de Bitcoin, analysées à chaque clôture. Il n'ouvre aucune position : il ouvre ou ferme la porte aux stratégies (voir le chef d'orchestre et la case « Fonctionner sous la barrière » des stratégies)."
                }
            )
            NumField("Corps de bougie minimal (%)", bc.thr) { set(bc.copy(thr = it.coerceAtLeast(0.0))) }
            NumField("Corps de bougie maximal (%, 100 = sans limite)", bc.thrMax) { set(bc.copy(thrMax = it.coerceAtLeast(0.05))) }
            Muted("La bougie qualifie si son corps (clôture contre ouverture) est dans l'intervalle [minimal ; maximal[. Le balayage étendu teste des intervalles de 0 à 9 %.")
            if (!token) {
                NumField("Durée d'ouverture pour le scan et le classement (minutes)", bc.openMin.toDouble()) { set(bc.copy(openMin = it.toInt().coerceIn(1, 1440))) }
                SwitchRow(
                    "Test du filtre : ouvrir des positions d'essai",
                    "Désactivé (normal) : le filtre ne trade pas. Activé, il ouvre quelques positions d'essai sur les jetons les plus actifs, uniquement pour mesurer son effet.",
                    bc.trade
                ) { set(bc.copy(trade = it)) }
            }
            Text("MACD (DIF contre DEA)", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            ChoiceRow(
                listOf("0" to "Sans", "1" to "12/26/9", "2" to "8/17/9", "3" to "5/13/5"),
                bc.macd.toString()
            ) { set(bc.copy(macd = it.toInt())) }
            if (bc.macd > 0) {
                NumField("Bougie d'abord : attendre le croisement (bougies)", bc.waitCross.toDouble()) { set(bc.copy(waitCross = it.toInt().coerceIn(1, 20))) }
                NumField("Croisement d'abord : attendre la bougie (bougies, 0 = sans limite)", bc.waitCandle.toDouble()) { set(bc.copy(waitCandle = it.toInt().coerceIn(0, 100))) }
            }
            if (token || bc.trade) {
            NumField(
                if (token) "Entrées maximales par bougie" else "Jetons ouverts à chaque déclenchement",
                bc.k.toDouble()
            ) { set(bc.copy(k = it.toInt().coerceIn(1, 10))) }
            NumField("Take-profit (%)", bc.tp) { set(bc.copy(tp = it)) }
            NumField("Stop-loss obligatoire (%)", bc.sl) { set(bc.copy(sl = it)) }
            NumField("Durée maximale d'une position (minutes)", bc.holdMin.toDouble()) { set(bc.copy(holdMin = it.toInt().coerceAtLeast(1))) }
            SwitchRow("Sens LONG", "Bougie haussière et DIF au-dessus du DEA.", bc.longOn) { set(bc.copy(longOn = it)) }
            SwitchRow(
                "Sens SHORT",
                "Bougie baissière et DIF sous le DEA. Possible en mode Futures seulement : en spot (simulation, testnet, réel) aucun short n'est exécuté. Le journal du 23/11 montrait des shorts perdants.",
                bc.shortOn
            ) { set(bc.copy(shortOn = it)) }
            }
            val st = statuses[id]
            if (!st.isNullOrEmpty()) Muted(st)
            if (!token) Muted("Porte pour le scan et le classement : " + BarrierGate.describe(id))
            OutlinedButton(
                onClick = {
                    busy = true
                    res = null
                    msg = "En attente du calcul (un seul balayage à la fois)…"
                    scope.launch {
                        try {
                            val r = withContext(BarrierSweep.dispatcher) {
                                if (token) BarrierSweep.runTokens(ctx, 60, BarPrefs.tf(id)) { msg = it }
                                else BarrierSweep.runBtc(ctx, BarPrefs.tf(id), if (id == "BAR3") 80 else 100) { msg = it }
                            }
                            DebugLog.logBarrier(r)
                            res = r
                            msg = "Terminé."
                        } catch (e: Exception) {
                            msg = "Échec : ${e.message}"
                        }
                        busy = false
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (busy) "Calcul en cours…" else (if (token) "Balayage étendu (${combosLabel(id)})" else "Balayage étendu du filtre (${combosLabel(id)})")) }
            if (msg.isNotEmpty()) Muted(msg)
            val r = res
            if (r != null) BarrierResultView(r) { set(it(bc)) }
    }
}

private fun r2(x: Double): Double = Math.round(x * 100) / 100.0

@Composable
fun BarrierResultView(r: BResult, onApply: ((BarCfg) -> BarCfg) -> Unit) {
    ShareResultsRow("balayage-" + r.title, "Balayage étendu : " + r.title) { DebugLog.barrierLines(r).joinToString("\n") }
    Muted("${r.combos} combinaisons testées · ${r.events} ${r.unit} · ${r.trades} signaux simulés sur ${r.tokens} cryptos.")
    Text(
        "Seuil de hasard : t ≥ ${fmtNum(r2(r.threshold))} · ${r.above} combinaison(s) le dépassent",
        fontWeight = FontWeight.SemiBold, fontSize = 13.sp
    )
    Muted("Avec autant d'essais, une règle sans avantage réel atteindrait environ ce seuil par hasard. Seules les combinaisons au-dessus, et positives en validation, sont crédibles. ${r.note}")
    Text("Walk-forward : choisir sur le passé, juger sur la période suivante", fontWeight = FontWeight.SemiBold)
    r.folds.forEachIndexed { i, f ->
        if (f == null) {
            Muted("Période ${i + 1} : pas assez d'événements pour choisir.")
        } else {
            Text("Période ${i + 1} · ${f.label}", fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Muted("Optimisation : ${f.trainN} ${r.unit} · ${fmtPct(f.trainAvg)} par événement")
            Text("Validation : ${f.validN} ${r.unit} · ${fmtPct(f.validAvg)} par événement", color = pnlColor(f.validAvg), fontSize = 12.sp)
        }
    }
    if (r.pooledN > 0) {
        Text(
            "Total validé : ${r.pooledN} ${r.unit} · ${fmtPct(r.pooledAvg)} par événement · PF ${fmtPf(r.pooledPf)} · réussite ${r.pooledWin} %",
            color = pnlColor(r.pooledAvg), fontWeight = FontWeight.Bold
        )
        val verdict = when {
            r.pooledN < 15 -> "? trop peu d'événements validés pour conclure"
            r.pooledAvg > 0 && r.pooledPf > 1.1 -> "✓ reste positif hors échantillon"
            else -> "✗ pas rentable hors échantillon"
        }
        Text(verdict, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    }
    Text("Meilleures combinaisons (par statistique t sur les événements)", fontWeight = FontWeight.SemiBold)
    if (r.top.isEmpty()) Muted("Aucune combinaison avec assez d'événements.")
    r.top.take(5).forEachIndexed { i, t ->
        AppCard {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("#${i + 1} · ${t.label}", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Text(
                    "${t.n} ${r.unit} · ${fmtPct(t.avg)} par événement · PF ${fmtPf(t.pf)} · réussite ${t.winPct} %",
                    color = pnlColor(t.avg), fontSize = 12.sp
                )
                Muted("t = ${fmtNum(r2(t.t))} (seuil ${fmtNum(r2(r.threshold))})")
                TextButton(onClick = { onApply(t.apply) }) { Text("Appliquer ces réglages") }
            }
        }
    }
    Muted("Biais de survie, frais fixes de 0,2 %, SL supposé touché avant le TP dans une même bougie, entrée à l'ouverture de la bougie suivante.")
}

/**
 * « Fonctionner sous la barrière » : la stratégie n'ouvre une position que si l'une des barrières choisies est ouverte
 * (barrière LONG, durée réglable, fermée plus tôt par un signal contraire).
 */
@Composable
fun GateSection(on: Boolean, mask: Int, onChange: (Boolean, Int) -> Unit) {
    val ctx = LocalContext.current
    SwitchRow(
        "Fonctionner sous la barrière",
        "Les entrées de cette stratégie ne sont permises que lorsqu'une des barrières BTC choisies est ouverte en LONG. Les sorties ne changent pas.",
        on
    ) { onChange(it, mask) }
    if (on) {
        for ((bit, id, label) in listOf(Triple(1, "BAR3", "Barrière 3 min"), Triple(2, "BAR15", "Barrière 15 min"), Triple(4, "BAR60", "Barrière 1 h"))) {
            val active = BarPrefs.load(ctx, id).on
            SwitchRow(
                label,
                if (active) "Porte : " + BarrierGate.describe(id) else "Cette barrière est désactivée : activez-la plus bas, sinon elle ne s'ouvrira jamais.",
                mask and bit != 0
            ) { onChange(true, if (it) mask or bit else mask and bit.inv()) }
        }
        if (mask == 0) Muted("Aucune barrière choisie : la stratégie n'entrera jamais.")
    }
}

/** Choix des barrières retenues (3 min, 15 min, 1 h) : sert au chef d'orchestre. */
@Composable
fun BarrierMaskRows(mask: Int, onChange: (Int) -> Unit) {
    val ctx = LocalContext.current
    for ((bit, id, label) in listOf(Triple(1, "BAR3", "Barrière 3 min"), Triple(2, "BAR15", "Barrière 15 min"), Triple(4, "BAR60", "Barrière 1 h"))) {
        val active = BarPrefs.load(ctx, id).on
        SwitchRow(
            label,
            if (active) "Porte : " + BarrierGate.describe(id) else "Cette barrière est désactivée : activez-la dans sa ligne, sinon elle ne s'ouvrira jamais.",
            mask and bit != 0
        ) { onChange(if (it) mask or bit else mask and bit.inv()) }
    }
    if (mask == 0) Muted("Aucune barrière choisie : aucune entrée ne sera permise.")
}
