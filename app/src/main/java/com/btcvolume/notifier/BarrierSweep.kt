package com.btcvolume.notifier

import android.content.Context
import android.os.Process
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors
import java.io.IOException
import java.util.Arrays
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

class BRow(
    val label: String, val n: Int, val avg: Double, val winPct: Int, val pf: Double, val t: Double,
    val apply: (BarCfg) -> BarCfg
)

class BFold(val label: String, val trainN: Int, val trainAvg: Double, val validN: Int, val validAvg: Double)

class BResult(
    val title: String, val unit: String, val top: List<BRow>, val folds: List<BFold?>,
    val pooledN: Int, val pooledAvg: Double, val pooledPf: Double, val pooledWin: Int,
    val combos: Int, val threshold: Double, val above: Int,
    val events: Int, val trades: Int, val tokens: Int, val note: String
)

/** Grille testée pour une taille de bougie. Pour les barrières BTC et pour le mode jeton (grille plus petite). */
internal class BGrid(val tf: String, token: Boolean) {
    val barMin: Int = when (tf) {
        "15m" -> 15
        "1h" -> 60
        else -> 3
    }
    /** Bornes testées du corps de bougie, de 0 à 9 % : chaque paire (min, max) forme un intervalle, plus « min et au-delà ». */
    val edges: DoubleArray = if (token) {
        doubleArrayOf(0.0, 0.5, 1.0, 2.0, 4.0, 9.0)
    } else {
        doubleArrayOf(0.0, 0.3, 0.65, 1.0, 1.5, 2.0, 3.0, 5.0, 9.0)
    }
    val bands: List<DoubleArray> = buildBands()

    private fun buildBands(): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        for (i in edges.indices) {
            for (j in i + 1 until edges.size) out.add(doubleArrayOf(edges[i], edges[j]))
            out.add(doubleArrayOf(edges[i], Double.POSITIVE_INFINITY))
        }
        return out
    }

    fun lo(b: Int): Double = bands[b][0]
    fun hi(b: Int): Double = bands[b][1]
    val tpsl: Array<DoubleArray> = when (tf) {
        "15m" -> arrayOf(doubleArrayOf(1.5, 1.0), doubleArrayOf(2.5, 1.5), doubleArrayOf(4.0, 2.0), doubleArrayOf(6.0, 3.0))
        "1h" -> arrayOf(doubleArrayOf(2.0, 1.5), doubleArrayOf(3.0, 2.0), doubleArrayOf(5.0, 3.0), doubleArrayOf(8.0, 4.0))
        else -> arrayOf(doubleArrayOf(1.0, 0.7), doubleArrayOf(1.5, 1.0), doubleArrayOf(2.5, 1.5), doubleArrayOf(4.0, 2.0))
    }
    val holdMin: IntArray = when (tf) {
        "15m" -> intArrayOf(120, 360, 1440)
        "1h" -> intArrayOf(360, 1440, 4320)
        else -> intArrayOf(30, 90, 240)
    }
    val wcs: IntArray = intArrayOf(1, 3)
    val wcds: IntArray = intArrayOf(0, 6)
    val ne: Int = tpsl.size * holdMin.size

    /** Chaque jeu : [indice de l'intervalle de corps, MACD (0 à 3), attente du croisement, attente de la bougie]. */
    val sets: List<IntArray> = buildSets()

    private fun buildSets(): List<IntArray> {
        val out = ArrayList<IntArray>()
        for (ti in bands.indices) {
            out.add(intArrayOf(ti, 0, 0, 0))
            for (m in 1..3) for (wc in wcs) for (wcd in wcds) out.add(intArrayOf(ti, m, wc, wcd))
        }
        return out
    }

    fun holdBars(h: Int): Int = max(1, holdMin[h] / barMin)

    fun exitTp(e: Int): Double = tpsl[e / holdMin.size][0]
    fun exitSl(e: Int): Double = tpsl[e / holdMin.size][1]
    fun exitHold(e: Int): Int = e % holdMin.size

    fun label(set: IntArray, side: Int, k: Int, e: Int): String {
        val sb = StringBuilder()
        if (hi(set[0]).isInfinite()) {
            sb.append("corps de bougie ≥ ").append(fmtNum(lo(set[0]))).append(" %")
        } else {
            sb.append("corps de bougie de ").append(fmtNum(lo(set[0]))).append(" à ").append(fmtNum(hi(set[0]))).append(" %")
        }
        sb.append(" · ").append(BarrierLogic.macdName(set[1]))
        if (set[1] > 0) {
            sb.append(" · croisement ≤").append(set[2]).append(" bougie(s) après la bougie")
            sb.append(" · bougie ").append(if (set[3] == 0) "sans limite" else "≤${set[3]} bougie(s) après le croisement")
        }
        if (k > 0) sb.append(" · ").append(k).append(" jeton(s)")
        sb.append(" · TP ").append(fmtNum(exitTp(e))).append(" / SL ").append(fmtNum(exitSl(e)))
        sb.append(" · ").append(holdMin[exitHold(e)]).append(" min · ")
        sb.append(if (side == 0) "LONG" else if (side == 1) "SHORT" else "LONG + SHORT")
        return sb.toString()
    }

    fun applier(set: IntArray, side: Int, k: Int, e: Int): (BarCfg) -> BarCfg = { b ->
        b.copy(
            thr = lo(set[0]), thrMax = if (hi(set[0]).isInfinite()) 100.0 else hi(set[0]), macd = set[1],
            waitCross = if (set[1] == 0) b.waitCross else set[2],
            waitCandle = if (set[1] == 0) b.waitCandle else set[3],
            k = if (k > 0) k else b.k,
            tp = exitTp(e), sl = exitSl(e), holdMin = holdMin[exitHold(e)],
            longOn = side != 1, shortOn = side != 0
        )
    }
}

internal class Series(val t: LongArray, val o: FloatArray, val h: FloatArray, val l: FloatArray, val c: FloatArray)

private class St(val n: Int, val w: Int, val s: Double, val q: Double, val sw: Double, val sl: Double) {
    val avg: Double get() = if (n == 0) 0.0 else s / n
    val pf: Double get() = if (sl < 0) sw / -sl else if (sw > 0) Double.POSITIVE_INFINITY else 0.0
    val winPct: Int get() = if (n == 0) 0 else w * 100 / n

    fun t(): Double {
        if (n < 2) return 0.0
        val m = s / n
        val v = (q - n * m * m) / (n - 1)
        return if (v <= 0.0) 0.0 else m / sqrt(v / n)
    }

    fun plus(o: St) = St(n + o.n, w + o.w, s + o.s, q + o.q, sw + o.sw, sl + o.sl)
}

private const val NB = 12

private class VAcc(val v: Int) {
    val n = IntArray(v * NB)
    val w = IntArray(v * NB)
    val s = DoubleArray(v * NB)
    val q = DoubleArray(v * NB)
    val sw = DoubleArray(v * NB)
    val sl = DoubleArray(v * NB)

    fun add(k: Int, b: Int, p: Double) {
        val i = k * NB + b
        n[i]++
        s[i] += p
        q[i] += p * p
        if (p > 0) {
            w[i]++
            sw[i] += p
        } else {
            sl[i] += p
        }
    }

    fun range(k: Int, from: Int, to: Int): St {
        var nn = 0
        var ww = 0
        var ss = 0.0
        var qq = 0.0
        var a = 0.0
        var b = 0.0
        for (x in from until to) {
            val i = k * NB + x
            nn += n[i]
            ww += w[i]
            ss += s[i]
            qq += q[i]
            a += sw[i]
            b += sl[i]
        }
        return St(nn, ww, ss, qq, a, b)
    }
}

object BarrierSweep {
    private const val FEE = 0.2          // frais aller-retour, en %
    private const val STOP_EXTRA = 0.1   // glissement supplémentaire quand le stop est touché
    private val KS = intArrayOf(1, 3, 5)
    private val NK = KS.size

    private fun load(c: Context, tf: String, base: String): Series? {
        val a = HistoryStore.readArrays(c, tf, base) ?: return null
        if (a.t.size < 200) return null
        return Series(a.t, a.o, a.h, a.l, a.c)
    }

    /** Fil unique à basse priorité : le calcul ne gêne ni l'interface ni les autres tâches, et deux balayages ne se cumulent pas. */
    val dispatcher: CoroutineDispatcher by lazy {
        Executors.newSingleThreadExecutor { r ->
            Thread {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                r.run()
            }
        }.asCoroutineDispatcher()
    }

    /** Résultat net (en %) d'une position ouverte à l'ouverture de la bougie [start] : stop avant take-profit dans une même bougie. */
    internal fun simExit(s: Series, start: Int, dir: Int, tp: Double, sl: Double, hold: Int): Double {
        val n = s.c.size
        if (start >= n) return Double.NaN
        val entry = s.o[start].toDouble()
        if (entry <= 0.0) return Double.NaN
        val tpP = if (dir > 0) entry * (1 + tp / 100) else entry * (1 - tp / 100)
        val slP = if (dir > 0) entry * (1 - sl / 100) else entry * (1 + sl / 100)
        val last = minOf(n - 1, start + hold - 1)
        var exit = s.c[last].toDouble()
        var stop = false
        for (j in start..last) {
            if (dir > 0) {
                if (s.l[j] <= slP) {
                    exit = slP
                    stop = true
                    break
                }
                if (s.h[j] >= tpP) {
                    exit = tpP
                    break
                }
            } else {
                if (s.h[j] >= slP) {
                    exit = slP
                    stop = true
                    break
                }
                if (s.l[j] <= tpP) {
                    exit = tpP
                    break
                }
            }
        }
        return dir * (exit / entry - 1.0) * 100.0 - FEE - (if (stop) STOP_EXTRA else 0.0)
    }

    private fun finish(
        title: String, unit: String, acc: VAcc, v: Int, minTrain: Int, minTop: Int,
        label: (Int) -> String, applier: (Int) -> (BarCfg) -> BarCfg,
        events: Int, trades: Int, tokens: Int, note: String
    ): BResult {
        val threshold = sqrt(2.0 * ln(v.toDouble()))
        val trainEnds = intArrayOf(6, 8, 10)
        val validEnds = intArrayOf(8, 10, 12)
        val folds = ArrayList<BFold?>()
        var pooled = St(0, 0, 0.0, 0.0, 0.0, 0.0)
        for (fi in 0 until 3) {
            var best = -1
            var bestAvg = -1e9
            for (k in 0 until v) {
                val r = acc.range(k, 0, trainEnds[fi])
                if (r.n >= minTrain && r.avg > bestAvg) {
                    bestAvg = r.avg
                    best = k
                }
            }
            if (best < 0) {
                folds.add(null)
            } else {
                val tr = acc.range(best, 0, trainEnds[fi])
                val va = acc.range(best, trainEnds[fi], validEnds[fi])
                folds.add(BFold(label(best), tr.n, tr.avg, va.n, va.avg))
                pooled = pooled.plus(va)
            }
        }
        val scored = ArrayList<Pair<Int, Double>>()
        for (k in 0 until v) {
            val r = acc.range(k, 0, NB)
            if (r.n >= minTop) scored.add(Pair(k, r.t()))
        }
        scored.sortByDescending { it.second }
        val above = scored.count { it.second >= threshold }
        val top = ArrayList<BRow>()
        for (p in scored.take(8)) {
            val r = acc.range(p.first, 0, NB)
            top.add(BRow(label(p.first), r.n, r.avg, r.winPct, r.pf, p.second, applier(p.first)))
        }
        return BResult(
            title, unit, top, folds, pooled.n, pooled.avg, pooled.pf, pooled.winPct,
            v, threshold, above, events, trades, tokens, note
        )
    }

    // ================================================================ barrière BTC

    fun runBtc(c: Context, tf: String, nTok: Int, progress: (String) -> Unit): BResult {
        val g = BGrid(tf, false)
        val btc = HistoryStore.read(c, tf, "BTC")
            ?: throw IOException("Historique BTC $tf absent : lancez le téléchargement de l'historique (Trade > Historique).")
        val n = btc.size
        if (n < 500) throw IOException("Historique BTC $tf trop court ($n bougies).")
        val ms = VolumeService.intervalMs(tf)
        val months = if (tf == "3m") 3 else 12
        val startTime = btc.last().time - (months * 30.4375 * 86_400_000L).toLong()
        var startIdx = 0
        while (startIdx < n && btc[startIdx].time < startTime) startIdx++
        startIdx = max(startIdx, BarrierLogic.WARMUP)
        val span = max(1, n - startIdx)

        val ret = DoubleArray(n) { (btc[it].close / btc[it].open - 1.0) * 100.0 }
        val close = DoubleArray(n) { btc[it].close }
        val lines = arrayOfNulls<Array<DoubleArray>>(4)
        for (m in 1..3) lines[m] = BarrierLogic.lines(close, m)

        progress("Barrière $tf : recherche des déclenchements de Bitcoin…")
        val s = g.sets.size
        val fireL = ArrayList<IntArray>()
        val fireS = ArrayList<IntArray>()
        for (set in g.sets) {
            val ln = if (set[1] == 0) null else lines[set[1]]
            val dif = ln?.get(0)
            val dea = ln?.get(1)
            fireL.add(BarrierLogic.fires(ret, dif, dea, g.lo(set[0]), set[2], set[3], 1, g.hi(set[0])).filter { it >= startIdx }.toIntArray())
            fireS.add(BarrierLogic.fires(ret, dif, dea, g.lo(set[0]), set[2], set[3], -1, g.hi(set[0])).filter { it >= startIdx }.toIntArray())
        }
        // couples (bougie, sens) distincts
        val uMap = HashMap<Int, Int>()
        val uBar = ArrayList<Int>()
        val uDir = ArrayList<Int>()
        val fbMap = HashMap<Int, Int>()
        val fbBars = ArrayList<Int>()
        for (si in 0 until s) {
            for (dirIdx in 0..1) {
                for (b in (if (dirIdx == 0) fireL[si] else fireS[si])) {
                    val key = b * 2 + dirIdx
                    if (!uMap.containsKey(key)) {
                        uMap[key] = uBar.size
                        uBar.add(b)
                        uDir.add(if (dirIdx == 0) 1 else -1)
                    }
                    if (!fbMap.containsKey(b)) {
                        fbMap[b] = fbBars.size
                        fbBars.add(b)
                    }
                }
            }
        }
        val nu = uBar.size
        val nf = fbBars.size
        if (nu == 0) throw IOException("Aucun déclenchement de la barrière sur la période : baissez les seuils.")

        val syms = HistoryStore.symbols(c).filter { it != "BTC" }.take(nTok)
        val nt = syms.size
        if (nt < 10) throw IOException("Pas assez de cryptos dans l'historique ($nt) : relancez le téléchargement.")
        val tfRet = FloatArray(nt * nf) { Float.NaN }

        // passe 1 : variation de chaque jeton sur les bougies de déclenchement
        for ((ti, sym) in syms.withIndex()) {
            val se = load(c, tf, sym) ?: continue
            for (fi in 0 until nf) {
                val tb = btc[fbBars[fi]].time
                val ix = Arrays.binarySearch(se.t, tb)
                if (ix >= 0 && se.o[ix] > 0f) tfRet[ti * nf + fi] = (se.c[ix] / se.o[ix] - 1f) * 100f
            }
            if (ti % 5 == 0) progress("Barrière $tf : lecture des jetons (1/2) ${ti + 1}/$nt…")
        }

        // classement des jetons les plus actifs dans le sens du déclenchement (10 premiers)
        val top = IntArray(nu * 10) { -1 }
        val bv = FloatArray(10)
        for (u in 0 until nu) {
            val fi = fbMap[uBar[u]]!!
            val dir = uDir[u]
            var cnt = 0
            for (ti in 0 until nt) {
                val r = tfRet[ti * nf + fi]
                if (r.isNaN()) continue
                val x = dir * r
                if (x <= 0f) continue
                if (cnt < 10 || x > bv[cnt - 1]) {
                    var p = if (cnt < 10) cnt else 9
                    while (p > 0 && bv[p - 1] < x) {
                        bv[p] = bv[p - 1]
                        top[u * 10 + p] = top[u * 10 + p - 1]
                        p--
                    }
                    bv[p] = x
                    top[u * 10 + p] = ti
                    if (cnt < 10) cnt++
                }
            }
        }
        val byTok = Array(nt) { ArrayList<Int>() }
        for (u in 0 until nu) for (sl in 0 until 10) {
            val ti = top[u * 10 + sl]
            if (ti >= 0) byTok[ti].add(u * 10 + sl)
        }

        // passe 2 : résultat de chaque sortie pour chaque couple (déclenchement, jeton)
        val ne = g.ne
        val res = FloatArray(nu * 10 * ne) { Float.NaN }
        var trades = 0
        for ((ti, sym) in syms.withIndex()) {
            val list = byTok[ti]
            if (list.isEmpty()) continue
            val se = load(c, tf, sym) ?: continue
            for (code in list) {
                val u = code / 10
                val tb = btc[uBar[u]].time
                val ix = Arrays.binarySearch(se.t, tb + ms)
                if (ix < 0) continue
                trades++
                for (e in 0 until ne) {
                    val r = simExit(se, ix, uDir[u], g.exitTp(e), g.exitSl(e), g.holdBars(g.exitHold(e)))
                    if (!r.isNaN()) res[code * ne + e] = r.toFloat()
                }
            }
            if (ti % 5 == 0) progress("Barrière $tf : simulation des sorties (2/2) ${ti + 1}/$nt…")
        }

        // évaluation de toutes les variantes : un événement = un déclenchement (moyenne des K jetons)
        progress("Barrière $tf : évaluation des combinaisons…")
        val v = s * 3 * NK * ne
        val acc = VAcc(v)
        for (si in 0 until s) {
            for (side in 0..2) {
                for (ki in 0 until NK) {
                    val k = KS[ki]
                    for (e in 0 until ne) {
                        val vi = ((si * 3 + side) * NK + ki) * ne + e
                        for (dirIdx in 0..1) {
                            if (side == 0 && dirIdx == 1) continue
                            if (side == 1 && dirIdx == 0) continue
                            val fl = if (dirIdx == 0) fireL[si] else fireS[si]
                            for (b in fl) {
                                val u = uMap[b * 2 + dirIdx]!!
                                var sum = 0.0
                                var cnt = 0
                                for (sl in 0 until k) {
                                    val x = res[(u * 10 + sl) * ne + e]
                                    if (!x.isNaN()) {
                                        sum += x
                                        cnt++
                                    }
                                }
                                if (cnt > 0) {
                                    val bucket = ((b - startIdx).toLong() * NB / span).toInt().coerceIn(0, NB - 1)
                                    acc.add(vi, bucket, sum / cnt)
                                }
                            }
                        }
                    }
                }
            }
        }
        val setOf = { vi: Int -> g.sets[vi / (3 * NK * ne)] }
        val sideOf = { vi: Int -> (vi / (NK * ne)) % 3 }
        val kOf = { vi: Int -> KS[(vi / ne) % NK] }
        val eOf = { vi: Int -> vi % ne }
        return finish(
            "Barrière BTC $tf", "déclenchement(s)", acc, v, 5, 8,
            { vi -> g.label(setOf(vi), sideOf(vi), kOf(vi), eOf(vi)) },
            { vi -> g.applier(setOf(vi), sideOf(vi), kOf(vi), eOf(vi)) },
            nu, trades, nt,
            "Un événement = un déclenchement de la barrière (moyenne des jetons ouverts). Entrée à l'ouverture de la bougie suivante, " +
                "$months mois d'historique, ${fbBars.size} bougies de déclenchement distinctes, frais 0,2 % + 0,1 % de glissement sur les stops."
        )
    }

    // ================================================================ mode jeton seul (bougies de 3 min)

    fun runTokens(c: Context, nTok: Int, tf: String, progress: (String) -> Unit): BResult {
        val g = BGrid(tf, true)
        val tfName = when (tf) {
            "15m" -> "15 min"
            "1h" -> "1 h"
            else -> "3 min"
        }
        val btc = HistoryStore.read(c, tf, "BTC")
            ?: throw IOException("Historique $tfName absent : lancez le téléchargement de l'historique (Trade > Historique).")
        val endT = btc.last().time
        val days = if (tf == "3m") 90 else 365
        val startT = endT - days * 86_400_000L
        val clMs = when (tf) {
            "15m" -> 12L * 3_600_000L
            "1h" -> 24L * 3_600_000L
            else -> 3L * 3_600_000L
        }
        val clH = clMs / 3_600_000L
        val nc = (days * 86_400_000L / clMs).toInt() + 1
        val ne = g.ne
        val s = g.sets.size
        val v = s * 3 * ne
        val csum = FloatArray(v * nc)
        val ccnt = ShortArray(v * nc)
        val syms = HistoryStore.symbols(c).filter { it != "BTC" }.take(nTok)
        if (syms.size < 10) throw IOException("Pas assez de cryptos dans l'historique : relancez le téléchargement.")
        var trades = 0
        var used = 0
        for ((ti, sym) in syms.withIndex()) {
            val se = load(c, tf, sym) ?: continue
            used++
            val n = se.c.size
            val ret = DoubleArray(n) { if (se.o[it] > 0f) (se.c[it] / se.o[it] - 1.0) * 100.0 else 0.0 }
            val close = DoubleArray(n) { se.c[it].toDouble() }
            val lines = arrayOfNulls<Array<DoubleArray>>(4)
            for (m in 1..3) lines[m] = BarrierLogic.lines(close, m)
            val cache = HashMap<Int, FloatArray>()
            for ((si, set) in g.sets.withIndex()) {
                val ln = if (set[1] == 0) null else lines[set[1]]
                val dif = ln?.get(0)
                val dea = ln?.get(1)
                for (dirIdx in 0..1) {
                    val dir = if (dirIdx == 0) 1 else -1
                    val fl = BarrierLogic.fires(ret, dif, dea, g.lo(set[0]), set[2], set[3], dir, g.hi(set[0]))
                    for (b in fl) {
                        if (b + 1 >= n || se.t[b] < startT) continue
                        val key = b * 2 + dirIdx
                        val rr = cache.getOrPut(key) {
                            trades++
                            FloatArray(ne) { e -> simExit(se, b + 1, dir, g.exitTp(e), g.exitSl(e), g.holdBars(g.exitHold(e))).toFloat() }
                        }
                        val cl = ((se.t[b] - startT) / clMs).toInt().coerceIn(0, nc - 1)
                        for (e in 0 until ne) {
                            val x = rr[e]
                            if (x.isNaN()) continue
                            val v1 = (si * 3 + dirIdx) * ne + e
                            val v2 = (si * 3 + 2) * ne + e
                            csum[v1 * nc + cl] += x
                            if (ccnt[v1 * nc + cl] < 32000) ccnt[v1 * nc + cl] = (ccnt[v1 * nc + cl] + 1).toShort()
                            csum[v2 * nc + cl] += x
                            if (ccnt[v2 * nc + cl] < 32000) ccnt[v2 * nc + cl] = (ccnt[v2 * nc + cl] + 1).toShort()
                        }
                    }
                }
            }
            if (ti % 3 == 0) progress("Mode jeton $tfName : ${ti + 1}/${syms.size} cryptos, $trades signaux…")
        }
        progress("Mode jeton $tfName : regroupement par tranches de $clH h…")
        val acc = VAcc(v)
        var clusters = 0
        for (vi in 0 until v) {
            for (cl in 0 until nc) {
                val cnt = ccnt[vi * nc + cl].toInt()
                if (cnt > 0) {
                    acc.add(vi, (cl * NB / nc).coerceIn(0, NB - 1), (csum[vi * nc + cl] / cnt).toDouble())
                    clusters++
                }
            }
        }
        val setOf = { vi: Int -> g.sets[vi / (3 * ne)] }
        val sideOf = { vi: Int -> (vi / ne) % 3 }
        val eOf = { vi: Int -> vi % ne }
        return finish(
            "Mode jeton seul $tfName", "tranche(s) de $clH h", acc, v, 10, 15,
            { vi -> g.label(setOf(vi), sideOf(vi), 0, eOf(vi)) },
            { vi -> g.applier(setOf(vi), sideOf(vi), 0, eOf(vi)) },
            clusters, trades, used,
            "Les jetons bougent ensemble : les signaux sont regroupés par tranches de $clH heures (un événement = la moyenne d'une tranche) " +
                "pour ne pas gonfler la statistique. $days jours, entrée à l'ouverture de la bougie suivante, frais 0,2 % + 0,1 % sur les stops."
        )
    }
}
