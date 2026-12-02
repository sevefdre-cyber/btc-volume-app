package com.btcvolume.notifier

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun GResultCard(res: GResult, builders: List<GBuilder>, onApply: (StratConfig) -> Unit, sc: StratConfig) {
    ShareResultsRow("balayage-" + res.title, "Balayage étendu : " + res.title) { DebugLog.genericLines(res).joinToString("\n") }
    Muted("${res.total} combinaisons testées sur ${res.events} événements.")
    Text(
        "Seuil de hasard : t ≥ ${fmtNum(Math.round(res.threshold * 100) / 100.0)} · ${res.above} combinaison(s) le dépassent",
        fontWeight = FontWeight.SemiBold, fontSize = 13.sp
    )
    Muted("Avec autant d'essais, le meilleur résultat d'une stratégie sans avantage réel atteindrait environ ce seuil par hasard. Seules les combinaisons au-dessus, et positives en validation, sont crédibles.")
    Text("Walk-forward : choisir sur le passé, juger sur la période suivante", fontWeight = FontWeight.SemiBold)
    res.folds.forEachIndexed { i, f ->
        val row = f.row
        val tr = f.train
        val va = f.valid
        if (row == null || tr == null || va == null) {
            Muted("Période ${i + 1} : aucune combinaison avec assez de trades.")
        } else {
            Text("Période ${i + 1} · ${row.label}", fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Muted("Optimisation : ${aggLine(tr)}")
            Text("Validation : ${aggLine(va)}", color = pnlColor(va.avg), fontSize = 12.sp)
        }
    }
    val p = res.pooled
    if (p.n > 0) {
        Text("Total validé : ${aggLine(p)}", color = pnlColor(p.avg), fontWeight = FontWeight.Bold)
        val verdict = when {
            p.n < 100 -> "? trop peu de trades validés pour conclure"
            p.avg > 0 && p.pf > 1.1 -> "✓ reste positif hors échantillon"
            else -> "✗ pas rentable hors échantillon"
        }
        Text(verdict, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    }
    Text("Meilleures combinaisons (par statistique t, au moins 100 trades)", fontWeight = FontWeight.SemiBold)
    if (res.top.isEmpty()) Muted("Aucune combinaison avec au moins 100 trades.")
    res.top.take(5).forEachIndexed { i, t ->
        AppCard {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("#${i + 1} · ${t.label}", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Text(aggLine(t.all), color = pnlColor(t.all.avg), fontSize = 12.sp)
                Muted("t = ${fmtNum(Math.round(t.t * 100) / 100.0)} (seuil ${fmtNum(Math.round(res.threshold * 100) / 100.0)})")
                TextButton(onClick = {
                    val b = builders.getOrNull(t.tag)
                    if (b != null) onApply(b.apply(sc, t.ix, t.exit))
                }) { Text("Appliquer ces réglages") }
            }
        }
    }
    Muted("Coûts du mode choisi (par jeton ou fixe), biais de survie, SL supposé touché avant le TP dans une même bougie.")
}

/** Bouton + résultat d'un balayage étendu pour une stratégie. [make] construit les passes à exécuter. */
@Composable
fun ExtendedSweepBlock(
    label: String,
    sc: StratConfig,
    onApply: (StratConfig) -> Unit,
    make: (android.content.Context, (String) -> Unit) -> List<GBuilder>,
    title: String
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var res by remember { mutableStateOf<GResult?>(null) }
    var builders by remember { mutableStateOf<List<GBuilder>>(emptyList()) }
    OutlinedButton(
        onClick = {
            busy = true
            res = null
            scope.launch {
                try {
                    val r = withContext(Dispatchers.IO) {
                        val bs = make(ctx) { status = it }
                        val rr = GenericSweep.run(title, bs) { status = it }
                        for (b in bs) b.release()
                        builders = bs
                        rr
                    }
                    DebugLog.logGeneric(r)
                    res = r
                    status = "Terminé."
                } catch (e: Exception) {
                    status = "Échec : ${e.message}"
                }
                busy = false
            }
        },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth()
    ) { Text(if (busy) "Calcul en cours…" else label) }
    if (status.isNotEmpty()) Muted(status)
    val r = res
    if (r != null) GResultCard(r, builders, onApply, sc)
}
