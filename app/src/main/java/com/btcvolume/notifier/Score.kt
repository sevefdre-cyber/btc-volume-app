package com.btcvolume.notifier

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Score de -100 (SHORT) à +100 (LONG) pour chaque jeton :
 * 40 % flux (volume acheté moins volume vendu sur 5 min, via les bougies de 1 min de Binance),
 * 35 % momentum (variation du prix sur 5 et 15 min), 25 % rang (places gagnées ou perdues sur 15 min, tête ou queue du classement).
 * Sans flux disponible, le score est calculé avec le momentum et le rang seulement.
 */
object ScoreEngine {
    val scores = MutableStateFlow<Map<String, Double>>(emptyMap())
    val flows = ConcurrentHashMap<String, Double>()
    private val busy = AtomicBoolean(false)
    private var lastFlow = 0L

    private fun clamp(x: Double): Double = if (x > 1.0) 1.0 else if (x < -1.0) -1.0 else x

    fun tick(c: Context) {
        val rows = RankEngine.latest
        if (rows.isEmpty()) return
        val v5 = RankEngine.varsOver(5)
        val v15 = RankEngine.varsOver(15)
        val n = rows.size
        val out = HashMap<String, Double>(n * 2)
        for (r in rows) {
            val mom = 0.6 * clamp((v5[r.symbol] ?: 0.0) / 2.0) + 0.4 * clamp((v15[r.symbol] ?: 0.0) / 4.0)
            val rk = 0.7 * clamp(r.d15 / 20.0) + (if (r.rank <= 10) 0.3 else if (r.rank > n - 10) -0.3 else 0.0)
            val fl = flows[r.symbol]
            out[r.symbol] = if (fl != null) 100.0 * (0.4 * fl + 0.35 * mom + 0.25 * rk) else 100.0 * (0.35 * mom + 0.25 * rk) / 0.6
        }
        scores.value = out
        refreshFlows(rows)
    }

    private fun refreshFlows(rows: List<RankRow>) {
        val now = System.currentTimeMillis()
        if (now - lastFlow < 20_000L || !busy.compareAndSet(false, true)) return
        lastFlow = now
        val watch = LinkedHashSet<String>()
        for (r in rows.take(20)) watch.add(r.symbol)
        for (x in scores.value.entries.sortedByDescending { abs(it.value) }.take(25)) watch.add(x.key)
        for (a in Detector.active.value.take(10)) watch.add(a.symbol)
        for (p in Positions.items.value) if (p.status == "OPEN") watch.add(p.symbol)
        val list = watch.toList()
        Thread {
            try {
                fetchFlows(list)
            } catch (e: Exception) { DebugLog.warn("Score:56", e);
                // le prochain cycle réessaiera
            } finally {
                busy.set(false)
            }
        }.start()
    }

    private fun fetchFlows(list: List<String>) {
        val pool = Executors.newFixedThreadPool(6)
        try {
            val fs = list.map { b ->
                pool.submit(Callable<Pair<String, Double>?> {
                    try {
                        val arr = JSONArray(
                            Binance.publicGet(
                                "REAL", "/api/v3/klines",
                                mapOf("symbol" to b + "USDT", "interval" to "1m", "limit" to "6")
                            )
                        )
                        var vol = 0.0
                        var taker = 0.0
                        for (i in 0 until arr.length()) {
                            val k = arr.getJSONArray(i)
                            vol += k.getString(5).toDouble()
                            taker += k.getString(9).toDouble()
                        }
                        if (vol > 0.0) Pair(b, (2.0 * taker - vol) / vol) else null
                    } catch (e: Exception) { DebugLog.warn("Score:84", e);
                        null
                    }
                })
            }
            for (f in fs) {
                val r = f.get()
                if (r != null) flows[r.first] = r.second
            }
        } finally {
            pool.shutdownNow()
        }
    }
}
