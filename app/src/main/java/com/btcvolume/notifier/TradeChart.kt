package com.btcvolume.notifier

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class LevelSpec(val key: String, val label: String, val price: Double, val color: Color, val draggable: Boolean)

/** Graphique en chandeliers avec niveaux glissables verticalement et pastilles de prix. */
@Composable
fun TradeChart(
    candles: List<Candle>,
    livePrice: Double?,
    levels: List<LevelSpec>,
    editable: Boolean,
    onMove: (String, Double) -> Unit
) {
    val measurer = rememberTextMeasurer()
    val up = UpColor
    val down = DownColor
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    var hi0 = candles.maxOfOrNull { it.high } ?: 1.0
    var lo0 = candles.minOfOrNull { it.low } ?: 0.0
    if (livePrice != null) {
        hi0 = max(hi0, livePrice)
        lo0 = min(lo0, livePrice)
    }
    for (l in levels) {
        hi0 = max(hi0, l.price)
        lo0 = min(lo0, l.price)
    }
    val pad = (hi0 - lo0) * 0.06
    val hi = hi0 + pad
    val lo = lo0 - pad
    val range = if (hi - lo > 0) hi - lo else 1.0
    val levelsNow by rememberUpdatedState(levels)
    val hiNow by rememberUpdatedState(hi)
    val rangeNow by rememberUpdatedState(range)
    val moveNow by rememberUpdatedState(onMove)
    val badgeW = 118f

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(320.dp)
            .pointerInput(editable) {
                if (!editable) return@pointerInput
                awaitEachGesture {
                    val down0 = awaitFirstDown(requireUnconsumed = false)
                    val chH = size.height.toFloat()
                    val priceH = chH - chH * 0.2f - 8f
                    var bestKey: String? = null
                    var bestD = 44f
                    for (l in levelsNow) {
                        if (!l.draggable) continue
                        val y = ((hiNow - l.price) / rangeNow * priceH).toFloat()
                        val dd = abs(y - down0.position.y)
                        if (dd < bestD) {
                            bestD = dd
                            bestKey = l.key
                        }
                    }
                    val key = bestKey
                    if (key != null) {
                        down0.consume()
                        drag(down0.id) { change ->
                            change.consume()
                            moveNow(key, hiNow - change.position.y / priceH * rangeNow)
                        }
                    }
                }
            }
    ) {
        val cw = size.width
        val ch = size.height
        val volH = ch * 0.2f
        val priceH = ch - volH - 8f
        val plotW = cw - badgeW
        fun y(p: Double): Float = ((hi - p) / range * priceH).toFloat()

        fun badge(text: String, yy: Float, bg: Color, fg: Color) {
            val tl = measurer.measure(text, TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Bold))
            val w = tl.size.width + 14f
            val h = tl.size.height + 6f
            val top = (yy - h / 2).coerceIn(0f, ch - h)
            drawRoundRect(bg, Offset(plotW + 4f, top), Size(w, h), CornerRadius(8f, 8f))
            drawText(tl, fg, Offset(plotW + 11f, top + 3f))
        }

        if (candles.isNotEmpty()) {
            val maxV = candles.maxOf { it.vol }.let { if (it > 0) it else 1.0 }
            val slot = plotW / candles.size
            val bodyW = slot * 0.7f
            candles.forEachIndexed { i, cd ->
                val x = i * slot + slot / 2
                val col = if (cd.close >= cd.open) up else down
                drawLine(color = col, start = Offset(x, y(cd.high)), end = Offset(x, y(cd.low)), strokeWidth = 2f)
                val top = y(max(cd.open, cd.close))
                val bottom = y(min(cd.open, cd.close))
                drawRect(color = col, topLeft = Offset(x - bodyW / 2, top), size = Size(bodyW, max(bottom - top, 2f)))
                val vh = (cd.vol / maxV * volH).toFloat()
                drawRect(color = col.copy(alpha = 0.4f), topLeft = Offset(x - bodyW / 2, ch - vh), size = Size(bodyW, vh))
            }
        }
        if (livePrice != null) {
            val yy = y(livePrice)
            drawLine(color = primary, start = Offset(0f, yy), end = Offset(plotW, yy), strokeWidth = 1.5f)
            badge(fmtPrice(livePrice), yy, primary, onPrimary)
        }
        for (l in levels) {
            val yy = y(l.price)
            drawLine(
                color = l.color, start = Offset(0f, yy), end = Offset(plotW, yy), strokeWidth = 2.5f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 8f))
            )
            if (l.draggable && editable) drawCircle(l.color, 9f, Offset(plotW - 16f, yy))
            badge(l.label + " " + fmtPrice(l.price), yy, l.color, Color.White)
        }
    }
}

private fun pctFrom(price: Double, entry: Double, dir: Double): Double =
    if (entry > 0.0) (price / entry - 1.0) * 100.0 * dir else 0.0

/**
 * Graphique du jeton avec le plan de sortie : TP1, TP2, TP3 et SL se glissent verticalement.
 * Sans position ouverte : préparer le plan puis ouvrir LONG ou SHORT. Avec une position ouverte en simulation
 * ou sur le Futures Testnet : appliquer les nouveaux niveaux à la position.
 */
@Composable
fun ChartPlanSection(
    symbol: String,
    candles: List<Candle>,
    live: Double?,
    tc: TradeConfig,
    positions: List<Position>
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val open = positions.firstOrNull { it.symbol == symbol && it.mode == tc.env && it.status == "OPEN" }
    val plan = if (open != null) TierPlans.peek(open.id) else null
    var side by remember(symbol) { mutableStateOf("LONG") }
    val sideNow = open?.side ?: side
    val dir = if (sideNow == "SHORT") -1.0 else 1.0
    val tiersOk = tc.env == "SIM" || tc.env == "FTEST"
    val ref = open?.entryPrice ?: live ?: candles.lastOrNull()?.close ?: 0.0
    val init1 = if (open != null) pctFrom(plan?.tps?.get(0) ?: open.tp, open.entryPrice, dir) else if (tiersOk) tc.tp1Pct else tc.tpPct
    val init2 = if (plan != null && plan.n >= 2) pctFrom(plan.tps[1], open!!.entryPrice, dir) else if (open == null && tiersOk) tc.tp2Pct else 0.0
    val init3 = if (plan != null && plan.n >= 3) pctFrom(plan.tps[2], open!!.entryPrice, dir) else if (open == null && tiersOk) tc.tp3Pct else 0.0
    val initSl = if (open != null) -pctFrom(open.sl, open.entryPrice, dir) else tc.slPct
    var p1 by remember(symbol, open?.id, sideNow) { mutableStateOf(init1) }
    var p2 by remember(symbol, open?.id, sideNow) { mutableStateOf(init2) }
    var p3 by remember(symbol, open?.id, sideNow) { mutableStateOf(init3) }
    var sl by remember(symbol, open?.id, sideNow) { mutableStateOf(initSl) }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }

    val editable = if (open == null) true else (open.mode == "SIM" || open.mode == "FTEST")
    val tpCol = UpColor
    val slCol = DownColor
    val levels = ArrayList<LevelSpec>()
    if (open != null) levels.add(LevelSpec("entry", "ENTRÉE", open.entryPrice, MaterialTheme.colorScheme.primary, false))
    if (p1 > 0.0) levels.add(LevelSpec("tp1", "TP1", ref * (1 + dir * p1 / 100.0), tpCol, true))
    if (p2 > 0.0) levels.add(LevelSpec("tp2", "TP2", ref * (1 + dir * p2 / 100.0), tpCol, true))
    if (p3 > 0.0) levels.add(LevelSpec("tp3", "TP3", ref * (1 + dir * p3 / 100.0), tpCol, true))
    levels.add(LevelSpec("sl", "SL", ref * (1 - dir * sl / 100.0), slCol, true))

    TradeChart(candles, live, levels, editable) { key, price ->
        val pct = pctFrom(price, ref, dir)
        when (key) {
            "tp1" -> p1 = max(0.05, pct)
            "tp2" -> p2 = max(0.05, pct)
            "tp3" -> p3 = max(0.05, pct)
            "sl" -> sl = max(0.05, -pct)
        }
    }

    val f1 = if (plan != null) plan.fr[0] else tc.f1
    val f2 = if (plan != null) plan.fr[1] else tc.f2
    Muted(
        "${if (open != null) "Position ${open.side} ouverte" else "Plan $sideNow"} · TP1 ${fmtPct(p1)} (${(f1 * 100).toInt()} %)" +
            (if (p2 > 0) " · TP2 ${fmtPct(p2)} (${(f2 * 100).toInt()} %)" else "") +
            (if (p3 > 0) " · TP3 ${fmtPct(p3)} (${((1 - f1 - f2) * 100).toInt()} %)" else "") +
            " · SL −${fmtNum(Math.round(sl * 100) / 100.0)} %"
    )
    if (open != null) {
        val px = live
        if (px != null) {
            val lat = ExitEngine.latent(open, px)
            Text("Latent ${fmtUsd(lat)}", color = pnlColor(lat), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
    }
    if (editable) Muted("Glissez les lignes TP et SL du graphique avec le doigt pour ajuster le plan.")

    if (open == null) {
        LaunchedEffect(tc.env) { if (tc.env != "FTEST") side = "LONG" }
        ChoiceRow(if (tc.env == "FTEST") listOf("LONG" to "LONG", "SHORT" to "SHORT") else listOf("LONG" to "LONG"), side) { side = it }
        if (!tiersOk) Muted("Au comptant, un seul take-profit (TP1) et un stop-loss sont envoyés à Binance. Les paliers TP2 et TP3 fonctionnent en simulation et sur le Futures Testnet.")
        Button(onClick = { confirm = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text("Ouvrir $side avec ce plan")
        }
    } else if (tiersOk && editable) {
        OutlinedButton(
            onClick = {
                val tps = DoubleArray(3) { k ->
                    val v = if (k == 0) p1 else if (k == 1) p2 else p3
                    if (v > 0.0) open.entryPrice * (1 + dir * v / 100.0) else 0.0
                }
                var n = 0
                for (t in tps) if (t > 0.0) n++
                if (plan != null && n >= 1) {
                    TierPlans.put(ctx, open.id, TierPlan(max(n, plan.hit + 1), tps, plan.fr, plan.hit, plan.remQty, plan.realized, plan.be))
                }
                val tpNow = tps[min(plan?.hit ?: 0, 2)].let { if (it > 0.0) it else tps[0] }
                Positions.upsert(ctx, open.copy(tp = tpNow, sl = open.entryPrice * (1 - dir * sl / 100.0)))
                msg = "Niveaux appliqués à la position."
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Appliquer ces niveaux à la position ouverte") }
    }
    if (msg.isNotEmpty()) Muted(msg)

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Ouvrir $side sur $symbol ?") },
            text = {
                Text(
                    "Mode : ${envLabel(tc.env)}" + (if (tc.env == "REAL") " (ARGENT RÉEL)" else "") +
                        "\nMontant : ${fmtNum(tc.amountUsdt)} USDT" + (if (tc.env == "FTEST") " × levier ${tc.leverage}" else "") +
                        "\nTP1 ${fmtPct(p1)} · SL −${fmtNum(Math.round(sl * 100) / 100.0)} %"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    busy = true
                    scope.launch {
                        val r = withContext(Dispatchers.IO) {
                            if (tiersOk) {
                                TierPlans.pending = PlanDraft(side, doubleArrayOf(p1, p2, p3), sl, doubleArrayOf(tc.f1, tc.f2), tc.beAfterTp1)
                                Trader.buy(ctx, symbol, "MANUAL", null, "", null, null, side)
                            } else {
                                Trader.buy(ctx, symbol, "MANUAL", null, "", p1, sl, side)
                            }
                        }
                        msg = r.message
                        busy = false
                    }
                }) { Text("Ouvrir") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Annuler") } }
        )
    }
}
