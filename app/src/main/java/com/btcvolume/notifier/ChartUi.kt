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
fun CandleChart(candles: List<Candle>, lines: List<Pair<Double, Color>>) {
    val up = UpColor
    val down = DownColor
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(260.dp)
    ) {
        if (candles.isEmpty()) return@Canvas
        val cw = size.width
        val ch = size.height
        val volH = ch * 0.2f
        val priceH = ch - volH - 8f
        var hi = candles.maxOf { it.high }
        var lo = candles.minOf { it.low }
        for (l in lines) {
            hi = max(hi, l.first)
            lo = min(lo, l.first)
        }
        val range = if (hi - lo > 0) hi - lo else 1.0
        val maxV = candles.maxOf { it.vol }.let { if (it > 0) it else 1.0 }
        val slot = cw / candles.size
        val bodyW = slot * 0.7f

        fun y(p: Double): Float = ((hi - p) / range * priceH).toFloat()

        candles.forEachIndexed { i, cd ->
            val x = i * slot + slot / 2
            val col = if (cd.close >= cd.open) up else down
            drawLine(color = col, start = Offset(x, y(cd.high)), end = Offset(x, y(cd.low)), strokeWidth = 2f)
            val top = y(max(cd.open, cd.close))
            val bottom = y(min(cd.open, cd.close))
            drawRect(
                color = col,
                topLeft = Offset(x - bodyW / 2, top),
                size = Size(bodyW, max(bottom - top, 2f))
            )
            val vh = (cd.vol / maxV * volH).toFloat()
            drawRect(
                color = col.copy(alpha = 0.4f),
                topLeft = Offset(x - bodyW / 2, ch - vh),
                size = Size(bodyW, vh)
            )
        }
        for (l in lines) {
            val yy = y(l.first)
            drawLine(
                color = l.second, start = Offset(0f, yy), end = Offset(cw, yy), strokeWidth = 2f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))
            )
        }
    }
}

// ---------------------------------------------------------------- cartes de position

@Composable
fun TokenDetail(
    symbol: String,
    tc: TradeConfig,
    prices: Map<String, Double>,
    positions: List<Position>,
    onBack: () -> Unit,
    onClose: (Position) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var interval by remember { mutableStateOf("5m") }
    var candles by remember(symbol, interval) { mutableStateOf<List<Candle>>(emptyList()) }
    var err by remember(symbol, interval) { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    val pair = symbol + "USDT"

    LaunchedEffect(symbol, interval) {
        while (true) {
            try {
                candles = withContext(Dispatchers.IO) { Binance.candles(pair, interval, 80) }
                err = null
            } catch (e: Exception) {
                err = e.message
            }
            delay(15_000)
        }
    }

    val mine = positions.filter { it.symbol == symbol && it.mode == tc.env }
    val openPos = mine.filter { it.status == "OPEN" }
    val lines = ArrayList<Pair<Double, Color>>()
    for (p in openPos) {
        lines.add(Pair(p.entryPrice, MaterialTheme.colorScheme.primary))
        lines.add(Pair(p.tp, UpColor))
        lines.add(Pair(p.sl, DownColor))
    }
    val live = prices[pair] ?: candles.lastOrNull()?.close

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Confirmer l'achat") },
            text = {
                Text(
                    "Mode : ${envLabel(tc.env)}" + (if (tc.env == "REAL") " (ARGENT RÉEL)" else "") +
                        "\nAchat au marché de ${fmtNum(tc.amountUsdt)} USDT de $symbol" +
                        "\nTake-profit +${fmtNum(tc.tpPct)} % · Stop-loss −${fmtNum(tc.slPct)} %"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    busy = true
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { Trader.buy(ctx, symbol, "MANUAL") }
                        msg = r.message
                        busy = false
                    }
                }) { Text("Acheter") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Annuler") } }
        )
    }

    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) {
                Icon(OutIcons.Back, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Retour")
            }
            EnvBadge(tc.env)
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TokenLink(symbol, 22.sp, "/USDT", chartLink = false)
            if (live != null) Text(fmtPrice(live), fontWeight = FontWeight.Bold, fontSize = 20.sp)
        }

        ChoiceRow(
            listOf("1m" to "1 min", "5m" to "5 min", "15m" to "15 min", "1h" to "1 h"),
            interval
        ) { interval = it }

        AppCard {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (candles.isEmpty()) {
                    Muted(err ?: "Chargement du graphique…")
                } else {
                    ChartPlanSection(symbol, liveCandles(candles, live, interval), live, tc, positions)
                    val hi = candles.maxOf { it.high }
                    val lo = candles.minOf { it.low }
                    Muted("Haut ${fmtPrice(hi)} · Bas ${fmtPrice(lo)} · ${candles.size} bougies · données publiques Binance")
                    if (openPos.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("– – Entrée", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
                            Text("– – TP", color = UpColor, fontSize = 12.sp)
                            Text("– – SL", color = DownColor, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        AppCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Acheter", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                Muted("${fmtNum(tc.amountUsdt)} USDT · TP +${fmtNum(tc.tpPct)} % · SL −${fmtNum(tc.slPct)} % · ${envLabel(tc.env)}")
                if (!tc.enabled) Muted("Le trading est désactivé : activez l'interrupteur général dans l'onglet Trade.")
                Button(
                    onClick = { confirm = true },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (busy) "Envoi en cours…" else "Acheter ${fmtNum(tc.amountUsdt)} USDT de $symbol") }
                if (msg.isNotEmpty()) Muted(msg)
            }
        }

        Text("Opérations sur $symbol", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        if (mine.isEmpty()) Muted("Aucune opération pour ce jeton dans ce mode.")
        for (p in mine) {
            PositionCard(p, live, if (p.status == "OPEN") ({ onClose(p) }) else null)
        }
    }
}

// ---------------------------------------------------------------- Réglages : API Binance

/** Met à jour la dernière bougie du graphique avec le prix en direct (si elle est encore en cours). */
fun liveCandles(cs: List<Candle>, price: Double?, interval: String): List<Candle> {
    if (price == null || cs.isEmpty()) return cs
    val last = cs.last()
    if (System.currentTimeMillis() >= last.time + VolumeService.intervalMs(interval)) return cs
    val updated = last.copy(
        close = price,
        high = if (price > last.high) price else last.high,
        low = if (price < last.low) price else last.low
    )
    return cs.dropLast(1) + updated
}
