package com.btcvolume.notifier

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** État du filtre de barrière BTC pour la pastille du bouton : 1 = LONG ouvert, −1 = SHORT ouvert, 0 = fermé ou aucun filtre. */
private fun filterState(c: Context): Pair<Int, String> {
    val on = listOf("BAR3", "BAR15", "BAR60").filter { BarPrefs.load(c, it).on }
    if (on.isEmpty()) return Pair(0, "Aucun filtre actif")
    val mask = on.fold(0) { a, id -> a or BarrierGate.bit(id) }
    return when {
        BarrierGate.allowsDir(mask, 1) -> Pair(1, "Filtre BTC · LONG ouvert")
        BarrierGate.allowsDir(mask, -1) -> Pair(-1, "Filtre BTC · SHORT ouvert")
        else -> Pair(0, "Filtre BTC · fermé")
    }
}

/**
 * Bouton d'accès rapide : carte flottante arrondie avec ombre, pastille d'icône et état du filtre de barrière en direct
 * (point vert LONG ouvert, rouge SHORT ouvert, gris fermé).
 */
@Composable
fun QuickAccessButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val tick = rememberTick(3000L)
    val state = remember(tick) { filterState(ctx) }
    val shape = RoundedCornerShape(20.dp)
    val dot = when (state.first) {
        1 -> UpColor
        -1 -> DownColor
        else -> MaterialTheme.colorScheme.outline
    }
    Box(
        modifier
            .shadow(10.dp, shape)
            .background(MaterialTheme.colorScheme.surface, shape)
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)), shape)
            .clip(shape)
            .clickable { onClick() }
    ) {
        Row(Modifier.padding(start = 10.dp, end = 18.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(13.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(OutIcons.Quick, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(11.dp))
            Column {
                Text("Accès rapide", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).background(dot, CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text(state.second, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private val SpotColor = Color(0xFF0EA5A4)      // turquoise
private val FuturesColor = Color(0xFF7C3AED)   // violet

@Composable
private fun Segment(label: String, active: Boolean, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(50))
            .background(if (active) color else Color.Transparent)
            .clickable { onClick() }
            .padding(vertical = 11.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (active) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            fontSize = 13.sp
        )
    }
}

/**
 * Bascule entre le marché spot (simulation, testnet spot, réel) et le marché futures (Futures Testnet).
 * Comme tout changement d'environnement, la bascule désactive le trading jusqu'à sa réactivation volontaire.
 * Le retour au mode réel demande une confirmation.
 */
@Composable
fun MarketToggle(tc: TradeConfig, updateTc: (TradeConfig) -> Unit) {
    val ctx = LocalContext.current
    var askReal by remember { mutableStateOf(false) }
    val futures = tc.env == "FTEST"
    val back = if (tc.lastSpotEnv == "FTEST") "SIM" else tc.lastSpotEnv

    if (askReal) {
        AlertDialog(
            onDismissRequest = { askReal = false },
            title = { Text("Revenir au mode réel ?") },
            text = { Text("Les ordres seront envoyés sur votre compte Binance avec de l'argent réel. Le trading restera désactivé jusqu'à ce que vous le réactiviez.") },
            confirmButton = {
                TextButton(onClick = {
                    updateTc(tc.copy(env = "REAL", enabled = false))
                    askReal = false
                }) { Text("Oui, mode réel") }
            },
            dismissButton = { TextButton(onClick = { askReal = false }) { Text("Annuler") } }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline), RoundedCornerShape(50))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Segment("SPOT", !futures, SpotColor, Modifier.weight(1f)) {
                if (futures) {
                    if (back == "REAL") askReal = true else updateTc(tc.copy(env = back, enabled = false))
                }
            }
            Segment("FUTURES", futures, FuturesColor, Modifier.weight(1f)) {
                if (!futures) updateTc(tc.copy(env = "FTEST", enabled = false, lastSpotEnv = tc.env))
            }
        }
        val keysMissing = futures && Secrets.pair(ctx, "FTEST") == null
        Text(
            if (futures) "Futures Testnet · positions LONG et SHORT · levier ${tc.leverage}× · marge isolée"
            else "Spot · " + envLabel(tc.env) + " · pas de SHORT en spot",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (keysMissing) {
            Text("Clés Futures Testnet manquantes : ajoutez-les dans Réglages > API Binance.", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
        } else if (!tc.enabled) {
            Text("Trading désactivé : réactivez-le pour ce marché.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (futures) Text("Le Futures réel n'est pas disponible dans cette version.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Petit bouton de l'écran Trade : ouvre la page de bulles des positions ouvertes. */
@Composable
fun BubblesButton(count: Int, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(cs.primary.copy(alpha = 0.14f))
            .border(1.dp, cs.primary.copy(alpha = 0.5f), RoundedCornerShape(50))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(OutIcons.Bubbles, contentDescription = null, tint = cs.primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Positions · $count", color = cs.primary, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
    }
}
