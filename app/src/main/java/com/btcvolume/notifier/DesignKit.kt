package com.btcvolume.notifier

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Puce arrondie teintée. */
@Composable
fun Pill(text: String, color: Color) {
    Text(
        text, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
        modifier = Modifier.background(color.copy(alpha = 0.14f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp)
    )
}

/** État de la surveillance : point de couleur et libellé dans une pilule. */
@Composable
fun StatusPill(running: Boolean) {
    val c = if (running) UpColor else DownColor
    Row(
        Modifier.background(c.copy(alpha = 0.14f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(8.dp).background(c, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(if (running) "Surveillance active" else "Arrêtée", color = c, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    }
}

/** Variation en pourcentage dans une pilule verte ou rouge. */
@Composable
fun ChangePill(pct: Double) {
    val c = if (pct >= 0) UpColor else DownColor
    Text(
        fmtPct(pct), color = c, fontWeight = FontWeight.Bold, fontSize = 12.sp,
        modifier = Modifier.background(c.copy(alpha = 0.14f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

/** Rangée de puces à défilement horizontal. */
@Composable
fun PillRow(items: List<String>, color: Color) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (t in items) Pill(t, color)
    }
}

/** Encadré en retrait : regroupe des informations secondaires dans une carte. */
@Composable
fun InsetBox(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background.copy(alpha = 0.55f), RoundedCornerShape(14.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content
    )
}

/** Deux boutons sous un résultat de backtest : enregistrer dans Téléchargements/VolumeScanner ou partager directement. */
@Composable
fun ShareResultsRow(fileName: String, title: String, body: () -> String) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var msg by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    fun full(): String = ResultExport.header(ctx, title) + body()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        androidx.compose.material3.Button(
            onClick = {
                msg = try {
                    ResultExport.saveText(ctx, fileName, full())
                } catch (e: Exception) {
                    "Échec : ${e.message}"
                }
            },
            modifier = Modifier.weight(1f)
        ) {
            androidx.compose.material3.Icon(OutIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Télécharger", maxLines = 1)
        }
        androidx.compose.material3.OutlinedButton(
            onClick = {
                try {
                    ResultExport.share(ctx, title, full())
                } catch (e: Exception) {
                    msg = "Échec : ${e.message}"
                }
            },
            modifier = Modifier.weight(1f)
        ) {
            androidx.compose.material3.Icon(OutIcons.Share, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Partager", maxLines = 1)
        }
    }
    if (msg.isNotEmpty()) Muted(msg)
}
