package com.btcvolume.notifier

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LabCard(cfg: Config, update: (Config) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    val status by Lab.status.collectAsState()
    val stats by Lab.stats.collectAsState()
    val promo by Lab.promo.collectAsState()
    val signals by Lab.signals.collectAsState()
    var msg by remember { mutableStateOf("") }
    var report by remember { mutableStateOf<List<String>>(emptyList()) }

    AppCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { open = !open },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconTitle(OutIcons.Science, "Laboratoire (tests en arrière-plan)", MaterialTheme.colorScheme.primary)
                Icon(if (open) OutIcons.Less else OutIcons.More, contentDescription = null)
            }
            if (open) {
                Muted("Depuis la v16, seules les variantes « mouvement brusque » et « rang » en LONG tournent : le score et les shorts étaient significativement négatifs dans le journal du 23/11. Les variantes ouvrent des positions FANTÔMES (aucun ordre) sur les jetons les mieux scorés, avec les coûts estimés par jeton. Le rapport dit lesquelles se comportent le mieux ; vous pouvez ensuite en ouvrir une en position visible : manuelle, semi-automatique (notification avec bouton) ou automatique. Nécessite le flux en direct.")
                SwitchRow("Laboratoire actif", "Tourne tant que le flux en direct est ouvert (service démarré ou écran visible).", cfg.labOn) {
                    update(cfg.copy(labOn = it))
                }
                NumField("Jetons suivis (les mieux scorés)", cfg.labTop.toDouble()) { update(cfg.copy(labTop = it.toInt().coerceIn(5, 60))) }
                Muted(status)

                if (signals.isNotEmpty()) {
                    Text("Signaux à ouvrir (variantes en mode manuel)", fontWeight = FontWeight.SemiBold)
                    for (s in signals.take(6)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SideTag(s.side)
                            Spacer(Modifier.width(8.dp))
                            Text("${s.symbol} · ${fmtPrice(s.price)}", modifier = Modifier.weight(1f), fontSize = 13.sp)
                            TextButton(onClick = {
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) { Lab.openSignal(ctx, s) }
                                    msg = r.message
                                }
                            }) { Text("Ouvrir") }
                        }
                    }
                }

                Text("Variantes triées par statistique t · seuil de hasard t ≥ ${DebugLog.f(Lab.threshold())}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                val rows = stats.filter { it.n > 0 }.sortedByDescending { it.t }.take(10)
                if (rows.isEmpty()) Muted("Aucun trade clôturé pour le moment.")
                for (s in rows) {
                    val v = Lab.variants[s.v]
                    val mode = promo[v.id]
                    Text(v.label, fontWeight = FontWeight.Medium, fontSize = 12.sp)
                    Text(
                        "n=${s.n} · moyenne ${fmtPct(s.avg)} · PF ${fmtPf(s.pf)} · t=${DebugLog.f(s.t)} · long ${s.nLong} (${fmtPct(s.avgLong)}) · short ${s.nShort} (${fmtPct(s.avgShort)})",
                        color = pnlColor(s.avg), fontSize = 12.sp
                    )
                    Row {
                        for ((m, label) in listOf("MANUAL" to "Manuel", "SEMI" to "Semi", "AUTO" to "Auto")) {
                            TextButton(onClick = { Lab.setPromo(ctx, v.id, if (mode == m) null else m) }) {
                                Text(if (mode == m) "● $label" else label, fontSize = 12.sp)
                            }
                        }
                    }
                }

                OutlinedButton(onClick = { report = Lab.reportLines() }, modifier = Modifier.fillMaxWidth()) { Text("Rapport détaillé") }
                for (l in report) Muted(l)
                OutlinedButton(onClick = { Lab.reset(ctx); report = emptyList(); msg = "Laboratoire réinitialisé." }, modifier = Modifier.fillMaxWidth()) {
                    Text("Réinitialiser les résultats")
                }
                if (msg.isNotEmpty()) Muted(msg)
            }
        }
    }
}
