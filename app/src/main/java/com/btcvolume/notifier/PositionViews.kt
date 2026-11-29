package com.btcvolume.notifier

import kotlin.math.sqrt
import kotlin.math.sin
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.animateColorAsState
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------- états d'une position (texte pur, testé)

/** Famille d'état : OPEN, TP, SL, RANG, DUREE, MANUEL ou AUTRE. */
fun statusKind(open: Boolean, reason: String): String = if (open) "OPEN" else when (reason) {
    "TP" -> "TP"
    "SL" -> "SL"
    "RANG" -> "RANG"
    "DUREE" -> "DUREE"
    "MANUEL", "MANUAL" -> "MANUEL"
    else -> "AUTRE"
}

val STATUS_KINDS = listOf("OPEN", "TP", "SL", "RANG", "DUREE", "MANUEL", "AUTRE")

fun statusText(kind: String): String = when (kind) {
    "OPEN" -> "Position ouverte"
    "TP" -> "Take-profit atteint"
    "SL" -> "Stop-loss touché"
    "RANG" -> "Sortie par le classement"
    "DUREE" -> "Durée maximale atteinte"
    "MANUEL" -> "Clôture manuelle"
    else -> "Autre motif de clôture"
}

fun statusExplanation(kind: String): String = when (kind) {
    "OPEN" -> "Le trade est en cours : le prix évolue entre le stop-loss et les objectifs de gain."
    "TP" -> "Le prix a atteint l'objectif de gain : la position a été clôturée avec profit."
    "SL" -> "Le prix a touché le stop-loss : la position a été clôturée pour limiter la perte."
    "RANG" -> "Le classement s'est dégradé (position long) ou la chute attendue est faite (position short) : sortie automatique."
    "DUREE" -> "La durée maximale réglée pour la stratégie est écoulée : sortie automatique."
    "MANUEL" -> "Vous avez clôturé la position vous-même (bouton Clôturer ou arrêt d'urgence)."
    else -> "Clôture pour un motif non classé (par exemple position fermée côté Binance)."
}

/** Règles de sortie automatiques d'une position ouverte, selon la stratégie qui l'a ouverte. */
fun exitRulesText(strategy: String): String = when {
    strategy == "RANK" -> "Elle sera clôturée au take-profit, au stop-loss, quand son rang se dégrade (long) ou que la chute est faite (short), ou à la durée maximale."
    strategy == "SCAN" -> "Elle sera clôturée au take-profit, au stop-loss ou à la durée maximale du scan si elle est réglée."
    strategy.startsWith("TOK") || strategy.startsWith("BAR") -> "Elle sera clôturée au take-profit, au stop-loss ou à la durée maximale de la stratégie."
    strategy.startsWith("LAB") -> "Elle sera clôturée au take-profit, au stop-loss ou à la durée maximale du laboratoire."
    else -> "Elle sera clôturée au take-profit, au stop-loss, ou quand vous la clôturez."
}

fun statusIcon(kind: String): ImageVector = when (kind) {
    "OPEN" -> OutIcons.StOpen
    "TP" -> OutIcons.StTp
    "SL" -> OutIcons.StSl
    "RANG" -> OutIcons.StRank
    "DUREE" -> OutIcons.StTime
    "MANUEL" -> OutIcons.StHand
    else -> OutIcons.StFlag
}

@Composable
fun statusColor(kind: String): Color = when (kind) {
    "OPEN", "TP" -> UpColor
    "SL" -> DownColor
    "RANG" -> Color(0xFF3B82F6)
    "DUREE" -> Color(0xFFF59E0B)
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** Pastille d'état moderne (icône teintée dans un rond). Un appui ouvre l'explication de la position. */
@Composable
fun StatusIcon(kind: String, size: Dp = 34.dp, onClick: (() -> Unit)? = null) {
    val c = statusColor(kind)
    val base = Modifier.size(size).clip(CircleShape).background(c.copy(alpha = 0.16f))
    Box(if (onClick != null) base.clickable { onClick() } else base, contentAlignment = Alignment.Center) {
        Icon(statusIcon(kind), contentDescription = statusText(kind), tint = c, modifier = Modifier.size(size * 0.58f))
    }
}

/** Fenêtre d'explication d'une position : son état, qui l'a ouverte, ses niveaux et la signification de toutes les icônes. */
@Composable
fun PositionInfoDialog(p: Position, price: Double?, onDismiss: () -> Unit) {
    val open = p.status == "OPEN"
    val kind = statusKind(open, p.closeReason)
    val fmt = remember { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusIcon(kind, 40.dp)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("${p.side} ${p.symbol}/USDT", fontWeight = FontWeight.Bold)
                    Text(statusText(kind), style = MaterialTheme.typography.bodySmall, color = statusColor(kind))
                }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(statusExplanation(kind))
                Muted("Ouverte le ${fmt.format(Date(p.openTime))} par ${Notifier.stratLabel(p.strategy)} · ${envLabel(p.mode)}")
                Muted("Entrée ${fmtPrice(p.entryPrice)} · TP ${fmtPrice(p.tp)} · SL ${fmtPrice(p.sl)} · coût ${fmtNum(Math.round(p.cost * 100) / 100.0)} USDT")
                if (open) {
                    if (price != null) {
                        val l = ExitEngine.latent(p, price)
                        Text("Latent ${fmtUsd(l)} (${fmtPct(if (p.cost > 0) l / p.cost * 100.0 else 0.0)})", color = pnlColor(l), fontWeight = FontWeight.SemiBold)
                    }
                    Muted(exitRulesText(p.strategy))
                } else {
                    Text("Résultat ${fmtUsd(p.pnl)} · sortie ${fmtPrice(p.exitPrice)}", color = pnlColor(p.pnl), fontWeight = FontWeight.SemiBold)
                    if (p.closeTime > 0) Muted("Clôturée le ${fmt.format(Date(p.closeTime))}")
                    if (p.mfePct != 0.0 || p.maePct != 0.0) Muted("Plus haut ${fmtPct(p.mfePct)} · plus bas ${fmtPct(p.maePct)}")
                }
                Text("Signification des icônes", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                for (k in STATUS_KINDS) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusIcon(k, 28.dp)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(statusText(k), fontWeight = FontWeight.Medium, fontSize = 13.sp)
                            Text(statusExplanation(k), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    )
}

// ---------------------------------------------------------------- barre de progression SL | ENTRÉE | TP1 | TP2 | TP3

/** Positions relatives sur la barre : 0 = stop-loss, 1 = dernier objectif, toujours dans le sens du gain (long ou short). */
class ProgressGeo(val entryX: Double, val tpX: List<Double>, val markerX: Double?)

fun progressGeo(entry: Double, sl: Double, tps: List<Double>, price: Double?, short: Boolean): ProgressGeo {
    val dir = if (short) -1.0 else 1.0
    fun f(l: Double): Double = dir * (l - entry) / entry
    var lo = f(sl)
    var hi = if (tps.isEmpty()) 0.0 else f(tps.last())
    if (lo >= 0.0) lo = -0.01
    if (hi <= 0.0) hi = 0.01
    val range = hi - lo
    fun x(l: Double): Double = (f(l) - lo) / range
    return ProgressGeo(x(entry), tps.map { x(it) }, price?.let { x(it) })
}

private fun tiersOf(p: Position): Pair<List<Double>, Int> {
    val plan = try {
        TierPlans.peek(p.id)
    } catch (e: Exception) {
        null
    }
    return if (plan != null && plan.n > 1) Pair((0 until plan.n).map { plan.tps[it] }, plan.hit) else Pair(listOf(p.tp), 0)
}

/** Petite barre graduée sous une position ouverte : où en est le prix entre le stop-loss, l'entrée et les objectifs. */
@Composable
fun PositionProgressBar(p: Position, price: Double?) {
    val (tps, hit) = tiersOf(p)
    val labels = if (tps.size > 1) tps.indices.map { "TP${it + 1}" } else listOf("TP")
    val geo = progressGeo(p.entryPrice, p.sl, tps, price, p.side == "SHORT")
    val measurer = rememberTextMeasurer()
    val cs = MaterialTheme.colorScheme
    val up = UpColor
    val down = DownColor
    val labelStyle = TextStyle(fontSize = 9.sp, fontWeight = FontWeight.Medium)
    val textColor = cs.onSurfaceVariant
    val track = cs.outline.copy(alpha = 0.35f)
    Canvas(Modifier.fillMaxWidth().height(42.dp)) {
        val w = size.width
        val barTop = 9.dp.toPx()
        val barH = 9.dp.toPx()
        val r = barH / 2f
        val ex = (geo.entryX.coerceIn(0.0, 1.0) * w).toFloat()
        val clip = Path().apply { addRoundRect(RoundRect(0f, barTop, w, barTop + barH, CornerRadius(r, r))) }
        clipPath(clip) {
            drawRect(track, Offset(0f, barTop), androidx.compose.ui.geometry.Size(w, barH))
            drawRect(
                Brush.horizontalGradient(listOf(down.copy(alpha = 0.50f), down.copy(alpha = 0.10f)), 0f, ex.coerceAtLeast(1f)),
                Offset(0f, barTop), androidx.compose.ui.geometry.Size(ex, barH)
            )
            drawRect(
                Brush.horizontalGradient(listOf(up.copy(alpha = 0.10f), up.copy(alpha = 0.50f)), ex, w),
                Offset(ex, barTop), androidx.compose.ui.geometry.Size(w - ex, barH)
            )
            val mk = geo.markerX
            if (mk != null) {
                val mx = (mk.coerceIn(0.0, 1.0) * w).toFloat()
                val left = minOf(ex, mx)
                val right = maxOf(ex, mx)
                drawRect(
                    if (mx >= ex) up else down,
                    Offset(left, barTop), androidx.compose.ui.geometry.Size(right - left, barH)
                )
            }
        }
        fun tick(xp: Double, label: String, done: Boolean) {
            val x = (xp.coerceIn(0.0, 1.0) * w).toFloat()
            drawLine(textColor.copy(alpha = 0.8f), Offset(x, barTop - 3.dp.toPx()), Offset(x, barTop + barH + 3.dp.toPx()), strokeWidth = 1.5.dp.toPx())
            if (done) drawCircle(up, 3.dp.toPx(), Offset(x, barTop + barH / 2f))
            val tl = measurer.measure(label, labelStyle)
            val tx = (x - tl.size.width / 2f).coerceIn(0f, w - tl.size.width)
            drawText(tl, textColor, Offset(tx, barTop + barH + 6.dp.toPx()))
        }
        tick(0.0, "SL", false)
        tick(geo.entryX, "ENT.", false)
        for (i in geo.tpX.indices) tick(geo.tpX[i], labels[i], i < hit)
        val mk = geo.markerX
        if (mk != null) {
            val mx = (mk.coerceIn(0.0, 1.0) * w).toFloat()
            val c = if (mk >= geo.entryX) up else down
            drawCircle(Color.White, 7.dp.toPx(), Offset(mx, barTop + barH / 2f))
            drawCircle(c, 7.dp.toPx(), Offset(mx, barTop + barH / 2f), style = Stroke(2.5.dp.toPx()))
        }
    }
}

// ---------------------------------------------------------------- bulles : toutes les positions en un coup d'œil

private class Bubble(val p: Position, val x: Double, val entryX: Double, val pct: Double)

/** Rouge au stop-loss, ambre à l'entrée, vert à TP3. */
private fun bubbleColor(x: Double, entryX: Double, up: Color, down: Color): Color {
    val amber = Color(0xFFF0B90B)
    val e = entryX.coerceIn(0.05, 0.95)
    return if (x < e) lerp(down, amber, (x / e).toFloat().coerceIn(0f, 1f))
    else lerp(amber, up, ((x - e) / (1 - e)).toFloat().coerceIn(0f, 1f))
}

/**
 * Page de bulles : une bulle par position ouverte, avec l'icône et le nom du jeton. La taille et la couleur suivent l'avancement
 * entre le stop-loss (petite bulle rouge) et le dernier objectif (grande bulle verte). Un appui ouvre le graphique.
 */
@Composable
fun BubblesScreen(open: List<Position>, prices: Map<String, Double>, onOpen: (String) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val up = UpColor
    val down = DownColor
    val cs = MaterialTheme.colorScheme
    val items = open.map { p ->
        val (tps, _) = tiersOf(p)
        val price = prices[p.symbol + "USDT"]
        val geo = progressGeo(p.entryPrice, p.sl, tps, price, p.side == "SHORT")
        val pct = if (price != null && p.cost > 0) ExitEngine.latent(p, price) / p.cost * 100.0 else 0.0
        Bubble(p, (geo.markerX ?: geo.entryX).coerceIn(0.0, 1.0), geo.entryX, pct)
    }.sortedByDescending { it.x }
    val gaining = items.count { it.x >= it.entryX && it.pct >= 0 }
    val totalLatent = open.sumOf { p -> prices[p.symbol + "USDT"]?.let { ExitEngine.latent(p, it) } ?: 0.0 }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(OutIcons.Back, contentDescription = "Fermer") }
            Text("Positions en un coup d'œil", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill("${items.size} position(s)", cs.primary)
                Pill("$gaining en gain", up)
                Pill("${items.size - gaining} en perte", down)
                Pill(fmtUsd(totalLatent), if (totalLatent >= 0) up else down)
            }
            // légende : dégradé du stop-loss au dernier objectif
            Box(
                Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50))
                    .background(Brush.horizontalGradient(listOf(down, Color(0xFFF0B90B), up)))
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Muted("SL · petite bulle")
                Muted("Entrée")
                Muted("dernier TP · grande bulle")
            }
        }
        if (items.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Muted("Aucune position ouverte.") }
        } else {
            Box(Modifier.weight(1f).fillMaxWidth()) { WaterBubbles(items, up, down, onOpen) }
        }
    }
}

// ---------------------------------------------------------------- bulles « dans l'eau »

/** Plan de grille : nombre de colonnes et taille de cellule qui laissent le plus de place à [n] bulles dans une zone w × h. */
class GridPlan(val cols: Int, val rows: Int, val cell: Float)

fun gridPlan(n: Int, w: Float, h: Float, maxCell: Float): GridPlan {
    var bestC = 1
    var best = 0f
    for (c in 1..maxOf(1, n)) {
        val rows = (n + c - 1) / c
        val cell = minOf(w / c, h / maxOf(1, rows))
        if (cell > best) {
            best = cell
            bestC = c
        }
    }
    return GridPlan(bestC, (n + bestC - 1) / bestC, minOf(best, maxCell))
}

/** Poids de l'effet du doigt sur une bulle : 1 sous le doigt, 0 au-delà du rayon. */
fun fingerWeight(dist: Float, radius: Float): Float {
    if (dist >= radius) return 0f
    val k = 1f - dist / radius
    return k * k
}

/**
 * Petite physique de l'eau : chaque bulle est rappelée vers sa place par un ressort peu amorti (elle oscille quelques fois),
 * flotte doucement en continu, est poussée par le doigt qui glisse et s'écarte de ses voisines.
 */
private class Water(val n: Int) {
    val ox = FloatArray(n)
    val oy = FloatArray(n)
    val vx = FloatArray(n)
    val vy = FloatArray(n)
    val hx = FloatArray(n)      // centre de la place d'origine, en pixels
    val hy = FloatArray(n)
    val rr = FloatArray(n)      // diamètre, en pixels
    val tx = List(n) { mutableFloatStateOf(0f) }
    val ty = List(n) { mutableFloatStateOf(0f) }
    val rot = List(n) { mutableFloatStateOf(0f) }
    var cell = 100f

    fun poke(fx: Float, fy: Float, fvx: Float, fvy: Float, radius: Float, push: Float) {
        for (i in 0 until n) {
            val dx = hx[i] + ox[i] - fx
            val dy = hy[i] + oy[i] - fy
            val dist = sqrt(dx * dx + dy * dy)
            val w = fingerWeight(dist, radius)
            if (w <= 0f) continue
            val nx = if (dist > 1f) dx / dist else 0f
            val ny = if (dist > 1f) dy / dist else 0f
            vx[i] = (vx[i] + fvx * w * 0.30f + nx * push * w).coerceIn(-2500f, 2500f)
            vy[i] = (vy[i] + fvy * w * 0.30f + ny * push * w).coerceIn(-2500f, 2500f)
        }
    }

    fun step(dt: Float, t: Float) {
        val k = 26f
        val c = 4.2f
        val amp = cell * 0.035f
        for (i in 0 until n) {
            val ph = i * 1.7f
            val bx = amp * sin(t * 0.8f + ph)
            val by = amp * 1.2f * sin(t * 1.0f + ph * 1.3f)
            vx[i] += (-k * (ox[i] - bx) - c * vx[i]) * dt
            vy[i] += (-k * (oy[i] - by) - c * vy[i]) * dt
            ox[i] += vx[i] * dt
            oy[i] += vy[i] * dt
        }
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                val dx = hx[i] + ox[i] - (hx[j] + ox[j])
                val dy = hy[i] + oy[i] - (hy[j] + oy[j])
                val dist = sqrt(dx * dx + dy * dy)
                val minD = (rr[i] + rr[j]) * 0.5f * 0.97f
                if (dist < minD && dist > 0.01f) {
                    val push = (minD - dist) * 0.5f
                    val nx = dx / dist
                    val ny = dy / dist
                    ox[i] += nx * push
                    oy[i] += ny * push
                    ox[j] -= nx * push
                    oy[j] -= ny * push
                }
            }
        }
        for (i in 0 until n) {
            tx[i].floatValue = ox[i]
            ty[i].floatValue = oy[i]
            rot[i].floatValue = (vx[i] * 0.02f).coerceIn(-10f, 10f)
        }
    }
}

@Composable
private fun WaterBubbles(items: List<Bubble>, up: Color, down: Color, onOpen: (String) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val n = items.size
        val plan = gridPlan(n, wPx, hPx, with(density) { 220.dp.toPx() })
        val water = remember(n) { Water(n) }
        water.cell = plan.cell
        val x0 = (wPx - plan.cols * plan.cell) / 2f
        val y0 = (hPx - plan.rows * plan.cell) / 2f
        val minD = with(density) { 52.dp.toPx() }
        for ((i, b) in items.withIndex()) {
            val col = i % plan.cols
            val row = i / plan.cols
            val inRow = minOf(plan.cols, n - row * plan.cols)
            val rowShift = (plan.cols - inRow) * plan.cell / 2f
            val h = b.p.symbol.hashCode()
            val jx = (((h and 0xff) / 255f) - 0.5f) * plan.cell * 0.10f
            val jy = ((((h shr 8) and 0xff) / 255f) - 0.5f) * plan.cell * 0.10f
            water.hx[i] = x0 + rowShift + (col + 0.5f) * plan.cell + jx
            water.hy[i] = y0 + (row + 0.5f) * plan.cell + jy
            water.rr[i] = maxOf(minD, plan.cell * (0.50f + 0.42f * b.x.toFloat()))
        }
        LaunchedEffect(water) {
            var last = withFrameNanos { it }
            var t = 0f
            while (true) {
                val now = withFrameNanos { it }
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0.001f, 0.033f)
                last = now
                t += dt
                water.step(dt, t)
            }
        }
        Box(
            Modifier.fillMaxSize().pointerInput(water) {
                // le doigt qui glisse agite l'eau ; les événements ne sont pas consommés, un appui sur une bulle l'ouvre toujours
                awaitPointerEventScope {
                    var lastPos: Offset? = null
                    var lastT = 0L
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        val ch = ev.changes.firstOrNull()
                        if (ch == null || !ch.pressed) {
                            lastPos = null
                            continue
                        }
                        val pos = ch.position
                        val tt = ch.uptimeMillis
                        val lp = lastPos
                        val radius = water.cell * 0.9f
                        if (lp == null) {
                            water.poke(pos.x, pos.y, 0f, 0f, radius, 260f)
                        } else if (tt > lastT) {
                            val dtS = (tt - lastT) / 1000f
                            water.poke(pos.x, pos.y, (pos.x - lp.x) / dtS, (pos.y - lp.y) / dtS, radius, 60f)
                        }
                        lastPos = pos
                        lastT = tt
                    }
                }
            }
        ) {
            for ((i, b) in items.withIndex()) {
                key(b.p.id) {
                    val dTarget = with(density) { water.rr[i].toDp() }
                    val dDp by animateDpAsState(dTarget, tween(700), label = "bubbleSize")
                    val color by animateColorAsState(bubbleColor(b.x, b.entryX, up, down), tween(700), label = "bubbleColor")
                    val cx = with(density) { water.hx[i].toDp() }
                    val cy = with(density) { water.hy[i].toDp() }
                    Column(
                        Modifier
                            .offset(x = cx - dDp / 2, y = cy - dDp / 2)
                            .size(dDp)
                            .graphicsLayer {
                                translationX = water.tx[i].floatValue
                                translationY = water.ty[i].floatValue
                                rotationZ = water.rot[i].floatValue
                            }
                            .clip(CircleShape)
                            .background(color.copy(alpha = 0.22f))
                            .border(2.dp, color, CircleShape)
                            .clickable { onOpen(b.p.symbol) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        TokenIcon(b.p.symbol, (dDp.value * 0.30f).dp)
                        Text(b.p.symbol, fontWeight = FontWeight.Bold, fontSize = (dDp.value * 0.14f).sp, maxLines = 1)
                        Text(fmtPct(b.pct), fontSize = (dDp.value * 0.115f).sp, color = color, fontWeight = FontWeight.SemiBold)
                        if (b.p.side == "SHORT") Text("SHORT", fontSize = 8.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
