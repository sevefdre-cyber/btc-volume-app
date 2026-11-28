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

@Composable
fun BucketBlock(title: String, rows: List<Bucket>) {
    if (rows.isEmpty()) return
    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    for (b in rows) {
        Muted("${b.label} : ${b.n} trade(s) · ${b.winPct} % gagnants · moyenne ${fmtUsd(b.avgPnl)}")
    }
}

@Composable
fun JournalCard(closed: List<Position>, tc: TradeConfig) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val st = Journal.stats(closed)

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Réinitialiser le journal ?") },
            text = {
                Text("Supprime les opérations clôturées du mode ${envLabel(tc.env)} (statistiques et profit total). Les positions ouvertes sont conservées.")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    Positions.clearClosed(ctx, tc.env)
                }) { Text("Réinitialiser", color = DownColor) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Annuler") } }
        )
    }

    AppCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { open = !open },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconTitle(OutIcons.Assess, "Journal & statistiques", MaterialTheme.colorScheme.primary)
                Icon(if (open) OutIcons.Less else OutIcons.More, contentDescription = null)
            }
            if (open) {
                if (st == null) {
                    Muted("Pas encore d'opération clôturée dans ce mode.")
                } else {
                    Muted("${st.n} trades · réussite ${st.wins * 100 / st.n} % · espérance ${fmtUsd(st.expectancy)} par trade")
                    Muted("Gain moyen ${fmtUsd(st.avgWin)} · perte moyenne ${fmtUsd(st.avgLoss)} · facteur de profit ${fmtPf(st.profitFactor)}")
                    Muted("Repli maximal ${fmtUsd(-st.maxDd)} · glissement moyen à l'entrée ${fmtPct(st.avgSlip)}")
                    val mm = Journal.valid(closed).filter { it.mfePct != 0.0 || it.maePct != 0.0 }
                    if (mm.isNotEmpty()) {
                        Muted("Plus haut atteint en moyenne ${fmtPct(mm.map { it.mfePct }.average())} · plus bas ${fmtPct(mm.map { it.maePct }.average())} (sur ${mm.size} trades suivis)")
                    }
                    BucketBlock("Par ratio de volume", Journal.buckets(closed, { it.sigRatio }, listOf(5.0, 10.0), "×"))
                    BucketBlock("Par mèche haute de la bougie", Journal.buckets(closed, { it.sigWick }, listOf(20.0, 40.0), " %"))
                    BucketBlock("Par hausse sur 24 h", Journal.buckets(closed, { it.sigChg24 }, listOf(10.0, 30.0), " %"))
                    BucketBlock("Par variation de la bougie", Journal.buckets(closed, { it.sigChange }, listOf(2.0, 5.0), " %"))
                    BucketBlock("Par type de sortie", Journal.byReason(closed))
                    BucketBlock("Par stratégie", Journal.byStrategy(closed))
                }
                Muted("Les tranches ne comptent que les achats issus d'une alerte (automatique ou semi-auto). Avec moins de 30 trades, les chiffres restent peu fiables.")
                OutlinedButton(onClick = { confirm = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Réinitialiser le journal")
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Backtest et balayage
