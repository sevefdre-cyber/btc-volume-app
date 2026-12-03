package com.btcvolume.notifier

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun r1(x: Double): Double = Math.round(x * 10) / 10.0

@Composable
private fun StudyRowView(r: EventStudy.Row) {
    AppCard {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(r.label, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            if (r.n == 0) {
                Muted("Aucun événement.")
            } else {
                Muted("${r.n} événements · ${fmtNum(r1(r.perMonth))} par mois · ${r.clusters} groupes de 30 min")
                Text(
                    "Atteint +5 % avant −2 % : ${fmtNum(r1(r.hit5))} % · +10 % : ${fmtNum(r1(r.hit10))} % · gain potentiel médian ${fmtPct(r.mfeMed)}",
                    fontSize = 12.sp
                )
                Text(
                    "TP 5 % / SL 2 % : ${fmtPct(r.fixed)} par trade (t par groupes ${fmtNum(Math.round(r.fixedT * 100) / 100.0)})",
                    color = pnlColor(r.fixed), fontSize = 12.sp
                )
                Text(
                    "Sortie suiveuse EMA(7) : ${fmtPct(r.tr7)} · PF ${fmtPf(r.tr7Pf)} · EMA(25) : ${fmtPct(r.tr25)}",
                    color = pnlColor(r.tr7), fontSize = 12.sp
                )
            }
        }
    }
}

/** Étude d'événements : ne trade pas, mesure sur l'historique ce que valent les explosions après compression. */
@Composable
fun EventStudyCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var res by remember { mutableStateOf<EventStudy.Result?>(null) }
    var tf by remember { mutableStateOf("3m") }
    Accordion(
        key = "study-explosion", icon = OutIcons.Science, title = "Étude d'événements · compression puis explosion",
        summary = "Sans trader : mesure sur l'historique (3 min, 5 min ou 15 min)"
    ) {
        Muted(
            "Repère toutes les grosses bougies vertes (corps de 1 % et plus) de l'historique et mesure ce qui se passe ensuite. Les historiques 5 min et 15 min donnent bien plus d'événements que le 3 min. " +
                "Elle ajoute un à un les filtres du profil des captures : première ou deuxième bougie de la séquence, calme avant, volume, " +
                "EMA 7 > 25 > 99, DIF au-dessus du DEA, mèche haute faible. Elle compare à l'entrée au hasard et ne passe aucun ordre."
        )
        ChoiceRow(listOf("3m" to "3 min", "5m" to "5 min", "15m" to "15 min"), tf) {
            tf = it
            res = null
            msg = ""
        }
        val pp = EventStudy.params(tf)
        OutlinedButton(
            onClick = {
                busy = true
                res = null
                msg = "En attente du calcul (un seul calcul lourd à la fois)…"
                scope.launch {
                    try {
                        val r = withContext(BarrierSweep.dispatcher) { EventStudy.run(ctx, tf) { msg = it } }
                        DebugLog.logStudy(r)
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
        ) { Text(if (busy) "Calcul en cours…" else "Lancer l'étude (${if (tf == "15m") "15 min" else if (tf == "5m") "5 min" else "3 min"} · ${pp.nTok} cryptos · ${if (pp.days >= 365) "12 mois" else "90 jours"})") }
        if (msg.isNotEmpty()) Muted(msg)
        val r = res
        if (r != null) {
            Muted("${r.tokens} cryptos analysées · ${r.candidates} grosses bougies.")
            ShareResultsRow("etude-explosion-" + r.tf, "Étude d'événements compression puis explosion (" + r.tf + ")") { DebugLog.studyLines(r).joinToString("\n") }
            SectionLabel("Filtres ajoutés un à un")
            for (row in r.rows) StudyRowView(row)
            Text(EventStudy.verdict(r.rows.last(), r.rows.first()), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            SectionLabel("Profil complet, par taille de corps")
            for (row in r.bands) StudyRowView(row)
            if (r.hours.isNotEmpty()) {
                SectionLabel("Heures locales du profil complet")
                Muted(r.hours.joinToString(" · ") { "${it.first} h : ${it.second}" })
            }
            Muted(r.note)
        }
    }
}

@Composable
private fun BreakoutBlockView(b: BreakoutStudy.Block) {
    AppCard {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(b.title, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Muted("${b.n} événements · ${fmtNum(r1(b.perMonth))} par mois · ${b.clusters} groupes de 30 min")
            if (b.extra.isNotEmpty()) Muted(b.extra)
            for (si in 0 until BreakoutStudy.NS) {
                val parts = (0 until BreakoutStudy.NX).joinToString(" · ") { xi ->
                    val i = si * BreakoutStudy.NX + xi
                    (if (xi < 3) "TP ${fmtNum(BreakoutStudy.TPS[xi])} %" else "EMA25") + " " + fmtPct(b.means[i]) + " (t " + fmtNum(Math.round(b.ts[i] * 10) / 10.0) + ")"
                }
                Text("Stop ${fmtNum(BreakoutStudy.STOPS[si])} % : $parts", fontSize = 11.sp, color = pnlColor(b.means[si * BreakoutStudy.NX + 1]))
            }
        }
    }
}

@Composable
private fun BreakoutSplitView(s: BreakoutStudy.Split) {
    Muted("${s.label} · ${s.n} événements · stop 3 % TP 5 % : ${fmtPct(s.ref)} (t ${fmtNum(Math.round(s.refT * 10) / 10.0)}) · EMA25 : ${fmtPct(s.trail)} (t ${fmtNum(Math.round(s.trailT * 10) / 10.0)})")
}

/** Étude « cassure du calme » : entrée au niveau de cassure de la boîte du calme, sans trader. */
@Composable
fun BreakoutStudyCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var res by remember { mutableStateOf<BreakoutStudy.Result?>(null) }
    var tf by remember { mutableStateOf("15m") }
    Accordion(
        key = "study-breakout", icon = OutIcons.Science, title = "Étude · cassure du calme",
        summary = "Sans trader : entrée au niveau de cassure de la boîte du calme"
    ) {
        Muted(
            "Quand les 20 dernières bougies d'un jeton sont calmes, on trace leur boîte ; la première bougie qui la perce de 0,3 % est un événement. " +
                "L'entrée est simulée au niveau de cassure (pas après la grosse bougie), avec 12 schémas de sortie, comparés à une entrée au hasard. " +
                "Les cassures vers le bas servent à juger les shorts en Futures."
        )
        ChoiceRow(listOf("3m" to "3 min", "5m" to "5 min", "15m" to "15 min"), tf) {
            tf = it
            res = null
            msg = ""
        }
        val pp = EventStudy.params(tf)
        OutlinedButton(
            onClick = {
                busy = true
                res = null
                msg = "En attente du calcul (un seul calcul lourd à la fois)…"
                scope.launch {
                    try {
                        val r = withContext(BarrierSweep.dispatcher) { BreakoutStudy.run(ctx, tf) { msg = it } }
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
        ) { Text(if (busy) "Calcul en cours…" else "Lancer l'étude (${if (tf == "15m") "15 min" else if (tf == "5m") "5 min" else "3 min"} · ${pp.nTok} cryptos · ${if (pp.days >= 365) "12 mois" else "90 jours"})") }
        if (msg.isNotEmpty()) Muted(msg)
        val r = res
        if (r != null) {
            Muted("${r.tokens} cryptos analysées · ${r.ambiguous} cassures ambiguës ignorées.")
            ShareResultsRow("cassure-calme-" + r.tf, "Étude cassure du calme (" + r.tf + ")") { BreakoutStudy.reportLines(r).joinToString("\n") }
            BreakoutBlockView(r.up)
            BreakoutBlockView(r.upBase)
            Text(BreakoutStudy.verdict(r.up, r.upBase), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            SectionLabel("Achats : selon le calme et le volume")
            for (s in r.splitsUp) BreakoutSplitView(s)
            BreakoutBlockView(r.down)
            BreakoutBlockView(r.downBase)
            SectionLabel("Shorts : selon le calme et le volume")
            for (s in r.splitsDown) BreakoutSplitView(s)
            Muted(r.note)
        }
    }
}
