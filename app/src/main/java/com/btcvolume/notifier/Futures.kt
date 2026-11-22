package com.btcvolume.notifier

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.math.BigDecimal

/**
 * Futures USDT-M sur le TESTNET (argent fictif). Les entrées sont des ordres au marché ; les sorties (stop, take-profit,
 * paliers) sont surveillées par l'application et exécutées par des ordres au marché « reduce-only ».
 */
object FuturesTrader {
    private class FF(val step: BigDecimal, val minQty: BigDecimal, val minNotional: BigDecimal)

    private val cache = HashMap<String, FF>()
    private var cacheAt = 0L

    private fun keys(c: Context): Pair<String, String> =
        Secrets.pair(c, "FTEST") ?: throw IOException("Clé API Futures Testnet non enregistrée (Réglages).")

    private fun loadFilters() {
        if (cache.isNotEmpty() && System.currentTimeMillis() - cacheAt < 3_600_000L) return
        val o = JSONObject(Binance.publicGet("FTEST", "/fapi/v1/exchangeInfo"))
        val arr = o.getJSONArray("symbols")
        cache.clear()
        for (i in 0 until arr.length()) {
            val s = arr.getJSONObject(i)
            if (s.optString("status") != "TRADING") continue
            if (s.optString("contractType") != "PERPETUAL") continue
            var step = BigDecimal("0.001")
            var minQty = BigDecimal("0.001")
            var minN = BigDecimal("5")
            val fs = s.getJSONArray("filters")
            for (j in 0 until fs.length()) {
                val f = fs.getJSONObject(j)
                when (f.getString("filterType")) {
                    "LOT_SIZE" -> {
                        step = BigDecimal(f.getString("stepSize"))
                        minQty = BigDecimal(f.getString("minQty"))
                    }
                    "MARKET_LOT_SIZE" -> {
                        step = BigDecimal(f.getString("stepSize"))
                        minQty = BigDecimal(f.getString("minQty"))
                    }
                    "MIN_NOTIONAL" -> minN = BigDecimal(f.optString("notional", "5"))
                }
            }
            cache[s.getString("symbol")] = FF(step, minQty, minN)
        }
        cacheAt = System.currentTimeMillis()
    }

    private fun price(pair: String): Double =
        JSONObject(Binance.publicGet("FTEST", "/fapi/v1/ticker/price", mapOf("symbol" to pair))).getString("price").toDouble()

    private fun order(c: Context, pair: String, side: String, qty: String, reduce: Boolean): Double {
        val k = keys(c)
        val params = linkedMapOf("symbol" to pair, "side" to side, "type" to "MARKET", "quantity" to qty, "newOrderRespType" to "RESULT")
        if (reduce) params["reduceOnly"] = "true"
        val r = JSONObject(Binance.signed("FTEST", "POST", "/fapi/v1/order", params, k.first, k.second))
        val st = r.optString("status")
        if (st != "FILLED") throw IOException("ordre non exécuté (statut $st)")
        val avg = r.optString("avgPrice").toDoubleOrNull() ?: 0.0
        return if (avg > 0.0) avg else price(pair)
    }

    /** Ouvre une position (long ou short) au marché. [amountUsdt] est la marge, la position vaut marge × levier. */
    fun open(c: Context, tc: TradeConfig, base: String, side: String): Position {
        val k = keys(c)
        loadFilters()
        val pair = base + "USDT"
        val ff = cache[pair] ?: throw IOException("$pair n'est pas disponible sur le Futures Testnet.")
        val lev = tc.leverage.coerceIn(1, 10)
        try {
            Binance.signed("FTEST", "POST", "/fapi/v1/marginType", linkedMapOf("symbol" to pair, "marginType" to "ISOLATED"), k.first, k.second)
        } catch (e: Exception) {
            // déjà en marge isolée
        }
        Binance.signed("FTEST", "POST", "/fapi/v1/leverage", linkedMapOf("symbol" to pair, "leverage" to lev.toString()), k.first, k.second)
        val px = price(pair)
        val qtyBd = Binance.floorTo(tc.amountUsdt * lev / px, ff.step)
        if (qtyBd < ff.minQty || qtyBd.multiply(BigDecimal(px.toString())) < ff.minNotional) {
            throw IOException("Position trop petite pour ce contrat (minimum ${ff.minNotional.toPlainString()} USDT de position) : augmentez le montant ou le levier.")
        }
        val dir = if (side == "SHORT") -1.0 else 1.0
        val entry = order(c, pair, if (side == "SHORT") "SELL" else "BUY", Binance.plain(qtyBd), false)
        val now = System.currentTimeMillis()
        val p = Position(
            id = now, symbol = base, mode = "FTEST", entryPrice = entry, qty = qtyBd.toDouble(), cost = tc.amountUsdt,
            tp = entry * (1 + dir * tc.tpPct / 100.0), sl = entry * (1 - dir * tc.slPct / 100.0), orderListId = -1L,
            status = "OPEN", exitPrice = 0.0, pnl = 0.0, closeReason = "", openTime = now, closeTime = 0L, side = side
        )
        Positions.upsert(c, p)
        return p
    }

    private fun fillFor(c: Context, p: Position): (Double, Double, Boolean) -> Double = { q, _, _ ->
        loadFilters()
        val ff = cache[p.symbol + "USDT"]
        val qty = if (ff != null) Binance.plain(Binance.floorTo(q, ff.step)) else q.toString()
        order(c, p.symbol + "USDT", if (p.side == "SHORT") "BUY" else "SELL", qty, true)
    }

    /** Surveille les positions ouvertes sur le Futures Testnet et exécute leurs sorties. */
    fun monitor(c: Context) {
        val open = Positions.items.value.filter { it.status == "OPEN" && it.mode == "FTEST" }
        if (open.isEmpty()) return
        val arr = JSONArray(Binance.publicGet("FTEST", "/fapi/v1/ticker/price"))
        val prices = HashMap<String, Double>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val v = o.optString("price").toDoubleOrNull()
            if (v != null) prices[o.getString("symbol")] = v
        }
        for (p in open) {
            val px = prices[p.symbol + "USDT"] ?: continue
            DebugLog.trackPrice(p.id, p.entryPrice, px)
            try {
                val closed = ExitEngine.check(c, p, px, fillFor(c, p))
                if (closed != null) {
                    Notifier.post(c, "${closed.symbol} ${closed.side} clôturé (${closed.closeReason})", "Résultat estimé : ${fmtUsd(closed.pnl)} · Futures Testnet")
                }
            } catch (e: Exception) {
                DebugLog.log("ERREUR", "Futures Testnet ${p.symbol} : ${e.message}")
            }
        }
    }

    fun closeNow(c: Context, p: Position, reason: String): TradeResult {
        return try {
            val px = price(p.symbol + "USDT")
            val q = ExitEngine.closeAll(c, p, TierPlans.get(c, p.id), px, reason, false, fillFor(c, p))
            TradeResult(true, "${p.symbol} clôturé : ${fmtUsd(q.pnl)}")
        } catch (e: Exception) {
            TradeResult(false, "Clôture de ${p.symbol} échouée : ${e.message}")
        }
    }

    fun test(c: Context): TradeResult {
        return try {
            val k = keys(c)
            val o = JSONObject(Binance.signed("FTEST", "GET", "/fapi/v2/balance", emptyMap(), k.first, k.second).let { "{\"b\":$it}" })
            val arr = o.getJSONArray("b")
            var usdt = "0"
            for (i in 0 until arr.length()) {
                val b = arr.getJSONObject(i)
                if (b.optString("asset") == "USDT") usdt = b.optString("availableBalance")
            }
            TradeResult(true, "Connexion Futures Testnet OK · USDT disponible : $usdt")
        } catch (e: Exception) {
            TradeResult(false, "Échec : ${e.message}")
        }
    }
}
