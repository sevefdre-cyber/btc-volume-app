package com.btcvolume.notifier

import android.content.Context
import java.io.IOException
import java.util.TimeZone
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private fun pctOf(entry: Double, exit: Double): Double = (exit / entry - 1) * 100 - 0.2   // 0,2 % de frais aller-retour

// ---------------------------------------------------------------- 1 : classement (bougies de 5 min, 90 jours)

class RankBtRow(val topN: Int, val gain: Int, val train: BtResult, val valid: BtResult)

object RankBacktest {
    fun run(
        c: Context, cfg: Config, tc: TradeConfig, sc: StratConfig, nSym: Int,
        progress: (String) -> Unit
    ): List<RankBtRow> {
        val syms = HistoryStore.symbols(c).take(nSym)
        if (syms.isEmpty()) throw IOException("Aucun historique local : téléchargez-le d'abord.")
        val ms = 300_000L
        val now = System.currentTimeMillis()
        val gridStart = (now - 90L * 86_400_000L) / ms * ms
        val steps = 90 * 288
        val back24 = 288
        val w = max(1, sc.rankWindowMin / 5)

        // 1) prix de clôture alignés sur une grille commune
        val closes = ArrayList<FloatArray>()
        val keep = ArrayList<String>()
        for ((k, b) in syms.withIndex()) {
            val cs = HistoryStore.read(c, "5m", b) ?: continue
            if (cs.size < 600) continue
            val arr = FloatArray(steps) { Float.NaN }
            for (x in cs) {
                val i = ((x.time - gridStart) / ms).toInt()
                if (i in 0 until steps) arr[i] = x.close.toFloat()
            }
            closes.add(arr)
            keep.add(b)
            if (k % 25 == 0) progress("Lecture des historiques $k/${syms.size}…")
        }
        val n = closes.size
        if (n < 20) throw IOException("Pas assez de cryptos avec un historique de 5 min : téléchargez-le d'abord.")

        // 2) classement par variation sur 24 h glissantes, à chaque bougie
        progress("Calcul des classements ($n cryptos)…")
        val ranks = Array(n) { ShortArray(steps) }
        val v = FloatArray(n)
        val idx = ArrayList<Int>(n)
        for (t in back24 until steps) {
            idx.clear()
            for (s in 0 until n) {
                val c0 = closes[s][t - back24]
                val c1 = closes[s][t]
                if (c0 > 0f && c1 > 0f) {
                    v[s] = (c1 - c0) / c0 * 100f
                    idx.add(s)
                }
            }
            idx.sortByDescending { v[it] }
            for ((pos, s) in idx.withIndex()) ranks[s][t] = (pos + 1).toShort()
        }

        // 3) simulation des entrées et des sorties
        val combos = ArrayList<Pair<Int, Int>>()
        for (tn in listOf(5, 10, 20)) for (g in listOf(3, 5, 10)) combos.add(Pair(tn, g))
        val results = Array(combos.size) { ArrayList<Pair<Long, BtExit>>() }
        val slip = tc.simSlippagePct
        val holdSteps = max(1, sc.rankMaxHoldMin / 5)
        val cdSteps = max(1, cfg.cooldownMin / 5)
        val op = FloatArray(steps)
        val hi = FloatArray(steps)
        val lo = FloatArray(steps)
        for ((s, b) in keep.withIndex()) {
            val cs = HistoryStore.read(c, "5m", b) ?: continue
            val slip = if (tc.costMode == "TIER") CostModel.forSeries(cs, ms) else tc.simSlippagePct
            java.util.Arrays.fill(op, Float.NaN)
            java.util.Arrays.fill(hi, Float.NaN)
            java.util.Arrays.fill(lo, Float.NaN)
            for (x in cs) {
                val i = ((x.time - gridStart) / ms).toInt()
                if (i in 0 until steps) {
                    op[i] = x.open.toFloat()
                    hi[i] = x.high.toFloat()
                    lo[i] = x.low.toFloat()
                }
            }
            val rk = ranks[s]
            val cl = closes[s]
            for ((ci, cb) in combos.withIndex()) {
                var blocked = -1
                var t = back24 + w
                while (t < steps - 2) {
                    val r = rk[t].toInt()
                    if (r in 1..cb.first && t > blocked && !op[t + 1].isNaN()) {
                        val prev = rk[t - w].toInt()
                        val c0 = cl[t - back24]
                        val vv = if (c0 > 0f) (cl[t] - c0) / c0 * 100f else Float.NaN
                        if (prev > 0 && prev - r >= cb.second && vv >= sc.rankVarMin && vv <= sc.rankVarMax) {
                            val entry = op[t + 1].toDouble() * (1 + slip / 100)
                            val tp = entry * (1 + sc.rankTp / 100)
                            val stop = entry * (1 - sc.rankSl / 100)
                            val last = min(steps - 1, t + holdSteps)
                            var best = r
                            var ex: BtExit? = null
                            var j = t + 1
                            while (j <= last) {
                                if (lo[j].isNaN()) {
                                    j++
                                    continue
                                }
                                if (lo[j] <= stop) {
                                    val px = (if (op[j] < stop) op[j].toDouble() else stop) * (1 - slip / 100)
                                    ex = BtExit(pctOf(entry, px), j, "SL")
                                    break
                                }
                                if (hi[j] >= tp) {
                                    ex = BtExit(pctOf(entry, tp), j, "TP")
                                    break
                                }
                                val rj = rk[j].toInt()
                                if (rj == 0) {
                                    j++
                                    continue
                                }
                                best = min(best, rj)
                                if (rj > sc.rankExitBelow || rj - best >= sc.rankExitDrop) {
                                    ex = BtExit(pctOf(entry, cl[j].toDouble() * (1 - slip / 100)), j, "RANG")
                                    break
                                }
                                j++
                            }
                            if (ex == null && !cl[last].isNaN()) {
                                ex = BtExit(pctOf(entry, cl[last].toDouble() * (1 - slip / 100)), last, "DUREE")
                            }
                            if (ex != null) {
                                results[ci].add(Pair(gridStart + (t + 1) * ms, ex))
                                blocked = ex.idx + cdSteps
                            }
                        }
                    }
                    t++
                }
            }
            if (s % 25 == 0) progress("Simulation $s/$n…")
        }
        val cut = gridStart + (0.6 * steps * ms).toLong()
        val rows = ArrayList<RankBtRow>()
        for ((ci, cb) in combos.withIndex()) {
            rows.add(
                RankBtRow(
                    cb.first, cb.second,
                    Backtester.aggregate(results[ci].filter { it.first < cut }),
                    Backtester.aggregate(results[ci].filter { it.first >= cut })
                )
            )
        }
        return rows.sortedByDescending { it.train.avgPct }
    }
}
