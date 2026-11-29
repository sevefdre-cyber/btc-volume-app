package com.btcvolume.notifier

import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.height
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.AnimatedVisibility
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Quand c'est vrai, [AppCard] se dessine sans cadre : on peut ainsi ranger une ancienne carte dans un déroulant sans double bordure. */
val LocalFlatCards = compositionLocalOf { false }

/** Valeur qui change toutes les [ms] millisecondes : sert à rafraîchir des états qui ne sont pas observables (porte d'une barrière). */
@Composable
fun rememberTick(ms: Long = 5000L): Int {
    var t by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(ms)
            t++
        }
    }
    return t
}

/**
 * Ligne repliable : un appui sur l'en-tête développe ou replie les réglages avec une animation. L'en-tête garde, toujours visibles,
 * la pastille d'icône, le titre, un résumé d'état et, si [switch] est fourni, l'interrupteur marche / arrêt.
 */
@Composable
fun Accordion(
    key: String,
    icon: ImageVector?,
    title: String,
    summary: String = "",
    switch: Boolean? = null,
    onSwitch: ((Boolean) -> Unit)? = null,
    startOpen: Boolean = false,
    wrapCards: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    var open by rememberSaveable(key) { mutableStateOf(startOpen) }
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "chevron")
    val cs = MaterialTheme.colorScheme
    AppCard {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { open = !open }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (icon != null) {
                    Box(
                        Modifier.size(38.dp).background(cs.primary.copy(alpha = 0.14f), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(icon, contentDescription = null, tint = cs.primary, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                    if (summary.isNotEmpty()) {
                        Text(summary, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2)
                    }
                }
                if (switch != null && onSwitch != null) {
                    Switch(checked = switch, onCheckedChange = onSwitch)
                    Spacer(Modifier.width(4.dp))
                }
                Icon(OutIcons.More, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.rotate(turn))
            }
            AnimatedVisibility(visible = open, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                Column {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(cs.outline.copy(alpha = 0.5f)))
                    Column(
                        Modifier.padding(top = 12.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (wrapCards) {
                            CompositionLocalProvider(LocalFlatCards provides true) { content() }
                        } else {
                            content()
                        }
                    }
                }
            }
        }
    }
}

/** Titre de rubrique : petites capitales espacées dans la couleur d'accent. */
@Composable
fun SectionLabel(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)
    )
}

fun scanSummary(tc: TradeConfig): String {
    val mode = when (tc.trigger) {
        "SEMI" -> "semi-auto"
        "AUTO" -> "automatique"
        else -> "manuel"
    }
    val gate = if (tc.scanGateOn) " · sous barrière " + BarrierGate.names(tc.scanGateMask) else ""
    return (if (tc.scanOn) "En marche · $mode" else "Arrêté") + gate
}

/** Nom lisible des stratégies actuellement en marche, pour la carte « Surveillance active ». */
fun activeStrategies(c: Context, cfg: Config): String {
    val tc = TradePrefs.load(c)
    if (!tc.enabled) return "aucune (interrupteur général de trading désactivé)"
    val sc = StratPrefs.load(c)
    val out = ArrayList<String>()
    if (tc.scanOn) out.add("Scan de volume (" + (if (tc.trigger == "AUTO") "automatique" else if (tc.trigger == "SEMI") "semi-auto" else "manuel") + ")")
    if (sc.rankOn) out.add(if (sc.rankShortOn) "Classement long + short" else "Classement long")
    for (id in BarPrefs.IDS) if (BarPrefs.isToken(id) && BarPrefs.load(c, id).on) out.add("Mode jeton " + BarPrefs.tfLabel(id))
    if (cfg.labOn) out.add("Laboratoire")
    if (cfg.detOn) out.add("Détecteur")
    return if (out.isEmpty()) "aucune" else out.joinToString(" · ")
}

/** Stratégies en marche, une par puce (écran Scanner). */
fun activeStrategyList(c: Context, cfg: Config): List<String> {
    val tc = TradePrefs.load(c)
    if (!tc.enabled) return listOf("Trading désactivé")
    val sc = StratPrefs.load(c)
    val out = ArrayList<String>()
    if (tc.scanOn) out.add("Scan " + (if (tc.trigger == "AUTO") "auto" else if (tc.trigger == "SEMI") "semi-auto" else "manuel"))
    if (sc.rankOn) out.add(if (sc.rankShortOn) "Classement long + short" else "Classement long")
    for (id in BarPrefs.IDS) if (BarPrefs.isToken(id) && BarPrefs.load(c, id).on) out.add("Jetons " + BarPrefs.tfLabel(id))
    if (cfg.labOn) out.add("Laboratoire")
    if (cfg.detOn) out.add("Détecteur")
    return out
}

fun conductorSummary(tc: TradeConfig): String {
    if (!tc.condOn) return "Inactif : les stratégies ne dépendent pas du flux BTC"
    val parts = ArrayList<String>()
    for ((bit, id, label) in listOf(Triple(1, "BAR3", "3 min"), Triple(2, "BAR15", "15 min"), Triple(4, "BAR60", "1 h"))) {
        if (tc.condMask and bit != 0) parts.add(label + " : " + BarrierGate.describe(id).substringBefore(" jusqu"))
    }
    return "Actif · " + if (parts.isEmpty()) "aucune barrière choisie" else parts.joinToString(" · ")
}

private fun shortName(id: String): String = when (id) {
    "BAR3" -> "BTC 3 min"
    "BAR15" -> "BTC 15 min"
    "BAR60" -> "BTC 1 h"
    "TOK15" -> "Jetons 15 min"
    "TOK60" -> "Jetons 1 h"
    else -> "Jetons 3 min"
}

/** Flux de barrière actifs, affichés dans la carte « Surveillance active » de l'écran de scan. */
@Composable
fun BarrierFlowLines(statuses: Map<String, String>, tick: Int) {
    val ctx = LocalContext.current
    val tc = TradePrefs.load(ctx)
    val on = BarPrefs.IDS.filter { BarPrefs.load(ctx, it).on }
    if (tc.condOn) {
        val chosenOn = on.any { BarrierGate.bit(it) and tc.condMask != 0 }
        Text(
            "Chef d'orchestre actif · filtre BTC " + BarrierGate.names(tc.condMask),
            fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary
        )
        Muted(
            if (chosenOn) "Aucune entrée hors de ce flux (sauf mode jeton seul) ; les sorties restent actives."
            else "Aucun filtre choisi n'est activé : aucune entrée ne se fera. Activez-le depuis « Accès rapide »."
        )
    }
    if (on.isEmpty()) {
        Muted("Filtres de barrière BTC : aucun activé (bouton « Accès rapide »).")
        return
    }
    Text("Filtres de barrière BTC actifs", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    for (id in on) {
        val gate = if (BarPrefs.isToken(id)) "à l'écoute des bougies de " + BarPrefs.tfLabel(id) else BarrierGate.describe(id)
        val open = gate.startsWith("ouverte")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(if (open) UpColor else MaterialTheme.colorScheme.outline, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(shortName(id), fontWeight = FontWeight.Medium, fontSize = 13.sp)
            Spacer(Modifier.width(8.dp))
            Text(gate, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val st = statuses[id]
        if (!st.isNullOrEmpty() && tick >= 0) Muted(st)
    }
}
