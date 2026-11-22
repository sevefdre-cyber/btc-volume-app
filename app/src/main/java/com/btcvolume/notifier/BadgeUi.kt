package com.btcvolume.notifier

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Pastille LONG (vert) / SHORT (rouge) / NEUTRE selon le score combiné. */
@Composable
fun SideBadge(score: Double?) {
    if (score == null) return
    val long = score >= 25.0
    val short = score <= -25.0
    val bg = if (long) UpColor else if (short) DownColor else MaterialTheme.colorScheme.secondaryContainer
    val fg = if (long || short) Color.White else MaterialTheme.colorScheme.onSecondaryContainer
    val label = if (long) "LONG" else if (short) "SHORT" else "NEUTRE"
    Surface(shape = RoundedCornerShape(6.dp), color = bg) {
        Text(
            "$label ${score.toInt()}",
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            color = fg, fontWeight = FontWeight.Bold, fontSize = 11.sp
        )
    }
}

/** Pastille du côté d'une position. */
@Composable
fun SideTag(side: String) {
    val short = side == "SHORT"
    Surface(shape = RoundedCornerShape(6.dp), color = if (short) DownColor else UpColor) {
        Text(
            side,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp
        )
    }
}
