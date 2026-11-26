package com.btcvolume.notifier

import android.content.Context
import java.io.IOException
import java.util.TimeZone
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sqrt

/** Dimension de filtre : feat >= v (op 0), feat <= v (op 1) ou v <= feat < aux (op 2). */
class GDim(val feat: Int, val op: Int, val values: DoubleArray, val aux: DoubleArray? = null)

class GEvent(
    val feats: DoubleArray, val pct: DoubleArray, val idx: IntArray,
    val time: Long, val bucket: Int, val candle: Int
)

class GRow(val label: String, val all: Agg, val t: Double, val ix: IntArray, val exit: Int, val tag: Int)
class GFold(val row: GRow?, val train: Agg?, val valid: Agg?)
class GResult(
    val title: String, val top: List<GRow>, val folds: List<GFold>, val pooled: Agg,
    val total: Int, val threshold: Double, val above: Int, val events: Int
)

interface GBuilder {
    val title: String
    val dims: List<GDim>
    val nExit: Int
    val nSym: Int
    fun events(si: Int): List<GEvent>
    fun label(ix: IntArray, exit: Int): String
    fun apply(sc: StratConfig, ix: IntArray, exit: Int): StratConfig
    fun release()
}

private fun gPct(entry: Double, exit: Double): Double = (exit / entry - 1) * 100 - 0.2

object GenericSweep {
    private const val B = 12
    private const val MIN_TRAIN = 60

    private class Rng(val n: Int, val wins: Int, val sum: Double, val sumSq: Double, val sumWin: Double, val sumLoss: Double) {
        val avg: Double get() = if (n == 0) 0.0 else sum / n
        fun agg(): Agg = Agg(n, wins, sum, sumWin, sumLoss, 0, 0, 0)
        fun t(): Double {
            if (n < 2) return 0.0
            val m = sum / n
            val v = (sumSq - n * m * m) / (n - 1)
            return if (v <= 0.0) 0.0 else m / sqrt(v / n)
        }
    }

    private class Acc(c: Int) {
        val n = IntArray(c * B)
        val wins = IntArray(c * B)
        val sum = DoubleArray(c * B)
        val sumSq = DoubleArray(c * B)
        val sumWin = DoubleArray(c * B)
        val sumLoss = DoubleArray(c * B)

        fun rng(k: Int, from: Int, to: Int): Rng {
            var nn = 0
            var w = 0
            var s = 0.0
            var q = 0.0
            var sw = 0.0
            var sl = 0.0
            for (b in from until to) {
                val i = k * B + b
                nn += n[i]
                w += wins[i]
                s += sum[i]
                q += sumSq[i]
                sw += sumWin[i]
                sl += sumLoss[i]
            }
            return Rng(nn, w, s, q, sw, sl)
        }
    }

    fun run(title: String, builders: List<GBuilder>, progress: (String) -> Unit): GResult {
        val trainEnds = intArrayOf(6, 8, 10)
        val validEnds = intArrayOf(8, 10, 12)
        var totalCombos = 0
        for (b in builders) {
            var ne = 1
            for (d in b.dims) ne *= d.values.size
            totalCombos += ne * b.nExit
        }
        val threshold = sqrt(2.0 * ln(totalCombos.toDouble()))
        val tops = ArrayList<GRow>()
        val foldBest = arrayOfNulls<GFold>(3)
        val foldBestAvg = DoubleArray(3) { -1e9 }
        var above = 0
        var events = 0

        for ((tag, b) in builders.withIndex()) {
            val dims = b.dims
            val dn = dims.size
            var nEntry = 1
            for (d in dims) nEntry *= d.values.size
            val nExit = b.nExit
            val c = nEntry * nExit
            val dv = IntArray(nEntry * dn)
            for (e in 0 until nEntry) {
                var x = e
                for (d in 0 until dn) {
                    val s = dims[d].values.size
                    dv[e * dn + d] = x % s
                    x /= s
                }
            }
            val acc = Acc(c)
            for (si in 0 until b.nSym) {
                val evs = b.events(si)
                if (evs.isEmpty()) continue
                events += evs.size
                val blocked = IntArray(c) { -1 }
                for (ev in evs) {
                    for (e in 0 until nEntry) {
                        var ok = true
                        var d = 0
                        while (d < dn) {
                            val dm = dims[d]
                            val vi = dv[e * dn + d]
                            val f = ev.feats[dm.feat]
                            val pass = when (dm.op) {
                                0 -> f >= dm.values[vi]
                                1 -> f <= dm.values[vi]
                                else -> f >= dm.values[vi] && f < dm.aux!![vi]
                            }
                            if (!pass) {
                                ok = false
                                break
                            }
                            d++
                        }
                        if (!ok) continue
                        val base = e * nExit
                        for (x in 0 until nExit) {
                            val k = base + x
                            if (ev.candle <= blocked[k]) continue
                            blocked[k] = ev.idx[x]
                            val p = ev.pct[x]
                            val i = k * B + ev.bucket
                            acc.n[i]++
                            acc.sum[i] += p
                            acc.sumSq[i] += p * p
                            if (p > 0) {
                                acc.wins[i]++
                                acc.sumWin[i] += p
                            } else {
                                acc.sumLoss[i] += p
                            }
                        }
                    }
                }
                if (si % 10 == 0) progress("${b.title} : ${si + 1}/${b.nSym} cryptos, $events événements…")
            }
            progress("${b.title} : sélection des meilleures combinaisons…")

            fun rowOf(k: Int): GRow {
                val e = k / nExit
                val x = k % nExit
                val ix = IntArray(dn) { dv[e * dn + it] }
                val r = acc.rng(k, 0, B)
                return GRow(b.title + " · " + b.label(ix, x), r.agg(), r.t(), ix, x, tag)
            }

            for (fi in 0 until 3) {
                var best = -1
                var bestAvg = -1e9
                for (k in 0 until c) {
                    val r = acc.rng(k, 0, trainEnds[fi])
                    if (r.n >= MIN_TRAIN && r.avg > bestAvg) {
                        bestAvg = r.avg
                        best = k
                    }
                }
                if (best >= 0 && bestAvg > foldBestAvg[fi]) {
                    foldBestAvg[fi] = bestAvg
                    foldBest[fi] = GFold(rowOf(best), acc.rng(best, 0, trainEnds[fi]).agg(), acc.rng(best, trainEnds[fi], validEnds[fi]).agg())
                }
            }
            val scored = ArrayList<Pair<Int, Double>>()
            for (k in 0 until c) {
                val r = acc.rng(k, 0, B)
                if (r.n >= 100) scored.add(Pair(k, r.t()))
            }
            scored.sortByDescending { it.second }
            above += scored.count { it.second >= threshold }
            for (p in scored.take(8)) tops.add(rowOf(p.first))
        }
        val folds = foldBest.map { it ?: GFold(null, null, null) }
        var pooled = Agg(0, 0, 0.0, 0.0, 0.0, 0, 0, 0)
        for (fo in folds) {
            val v = fo.valid
            if (v != null) pooled = pooled.plus(v)
        }
        return GResult(title, tops.sortedByDescending { it.t }.take(10), folds, pooled, totalCombos, threshold, above, events)
    }
}

// ================================================================ 1 : classement

class RankData(
    val keep: List<String>, val closes: List<FloatArray>, val ranks: Array<ShortArray>,
    val gridStart: Long, val steps: Int
)

object RankDataLoader {
    fun load(c: Context, nSym: Int, progress: (String) -> Unit): RankData {
        val syms = HistoryStore.symbols(c).take(nSym)
        if (syms.isEmpty()) throw IOException("Aucun historique local : téléchargez-le d'abord.")
        val ms = 300_000L
        val now = System.currentTimeMillis()
        val gridStart = (now - 90L * 86_400_000L) / ms * ms
        val steps = 90 * 288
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
        progress("Calcul des classements ($n cryptos)…")
        val ranks = Array(n) { ShortArray(steps) }
        val v = FloatArray(n)
        val idx = ArrayList<Int>(n)
        for (t in 288 until steps) {
            idx.clear()
            for (s in 0 until n) {
                val c0 = closes[s][t - 288]
                val c1 = closes[s][t]
                if (c0 > 0f && c1 > 0f) {
                    v[s] = (c1 - c0) / c0 * 100f
                    idx.add(s)
                }
            }
            idx.sortByDescending { v[it] }
            for ((pos, s) in idx.withIndex()) ranks[s][t] = (pos + 1).toShort()
        }
        return RankData(keep, closes, ranks, gridStart, steps)
    }
}

class RankBuilder(private val c: Context, private var data: RankData?, private val tc: TradeConfig, private val w: Int) : GBuilder {
    override val title: String = "Classement ${w * 5} min"
    private val topN = doubleArrayOf(3.0, 5.0, 10.0, 20.0)
    private val gain = doubleArrayOf(2.0, 3.0, 5.0, 8.0, 12.0)
    private val vmin = doubleArrayOf(0.0, 2.0, 5.0)
    private val vmax = doubleArrayOf(15.0, 30.0, 1000.0)
    override val dims: List<GDim> = listOf(GDim(0, 1, topN), GDim(1, 0, gain), GDim(2, 0, vmin), GDim(2, 1, vmax))
    private val exB = intArrayOf(20, 40, 100)
    private val exD = intArrayOf(5, 10, 20)
    private val tpsl = arrayOf(doubleArrayOf(3.0, 1.5), doubleArrayOf(6.0, 3.0), doubleArrayOf(10.0, 4.0))
    private val holds = intArrayOf(24, 72)
    override val nExit: Int = exB.size * exD.size * tpsl.size * holds.size
    override val nSym: Int get() = data?.keep?.size ?: 0

    override fun release() {
        data = null
    }

    private fun decode(x: Int): IntArray {
        val hi = x % holds.size
        val pi = (x / holds.size) % tpsl.size
        val di = (x / (holds.size * tpsl.size)) % exD.size
        val bi = x / (holds.size * tpsl.size * exD.size)
        return intArrayOf(bi, di, pi, hi)
    }

    override fun label(ix: IntArray, exit: Int): String {
        val e = decode(exit)
        val vm = vmax[ix[3]]
        return "top ${fmtNum(topN[ix[0]])} · +${fmtNum(gain[ix[1]])} places · variation ${fmtNum(vmin[ix[2]])}–${if (vm >= 1000) "∞" else fmtNum(vm)} % · " +
            "sortie rang>${exB[e[0]]} ou recul ${exD[e[1]]} · TP ${fmtNum(tpsl[e[2]][0])} % / SL ${fmtNum(tpsl[e[2]][1])} % · ${holds[e[3]] * 5} min max"
    }

    override fun apply(sc: StratConfig, ix: IntArray, exit: Int): StratConfig {
        val e = decode(exit)
        val vm = vmax[ix[3]]
        return sc.copy(
            rankOn = sc.rankOn, rankTopN = topN[ix[0]].toInt(), rankGain = gain[ix[1]].toInt(), rankWindowMin = w * 5,
            rankVarMin = vmin[ix[2]], rankVarMax = if (vm >= 1000) 1000.0 else vm, rankExitBelow = exB[e[0]], rankExitDrop = exD[e[1]],
            rankTp = tpsl[e[2]][0], rankSl = tpsl[e[2]][1], rankMaxHoldMin = holds[e[3]] * 5
        )
    }

    private fun simInto(
        rk: ShortArray, cl: FloatArray, opA: FloatArray, hiA: FloatArray, loA: FloatArray, t: Int, r0: Int, entry: Double,
        slip: Double, eb: Int, ed: Int, tp: Double, sl: Double, hold: Int, steps: Int, x: Int, pct: DoubleArray, idx: IntArray
    ) {
        val tpP = entry * (1 + tp / 100)
        val stop = entry * (1 - sl / 100)
        val last = min(steps - 1, t + hold)
        var best = r0
        var j = t + 1
        while (j <= last) {
            if (loA[j].isNaN()) {
                j++
                continue
            }
            if (loA[j] <= stop) {
                val px = (if (opA[j] < stop) opA[j].toDouble() else stop) * (1 - slip / 100)
                pct[x] = gPct(entry, px)
                idx[x] = j
                return
            }
            if (hiA[j] >= tpP) {
                pct[x] = gPct(entry, tpP)
                idx[x] = j
                return
            }
            val rj = rk[j].toInt()
            if (rj > 0) {
                best = min(best, rj)
                if (rj > eb || rj - best >= ed) {
                    pct[x] = gPct(entry, cl[j].toDouble() * (1 - slip / 100))
                    idx[x] = j
                    return
                }
            }
            j++
        }
        val lc = cl[last]
        pct[x] = if (lc.isNaN()) -0.2 else gPct(entry, lc.toDouble() * (1 - slip / 100))
        idx[x] = last
    }

    override fun events(si: Int): List<GEvent> {
        val d = data ?: return emptyList()
        val ms = 300_000L
        val steps = d.steps
        val cs = HistoryStore.read(c, "5m", d.keep[si]) ?: return emptyList()
        val opA = FloatArray(steps) { Float.NaN }
        val hiA = FloatArray(steps) { Float.NaN }
        val loA = FloatArray(steps) { Float.NaN }
        for (x in cs) {
            val i = ((x.time - d.gridStart) / ms).toInt()
            if (i in 0 until steps) {
                opA[i] = x.open.toFloat()
                hiA[i] = x.high.toFloat()
                loA[i] = x.low.toFloat()
            }
        }
        val rk = d.ranks[si]
        val cl = d.closes[si]
        val slip = if (tc.costMode == "TIER") CostModel.forSeries(cs, ms) else tc.simSlippagePct
        val out = ArrayList<GEvent>()
        var t = 288 + w
        while (t < steps - 2) {
            val r = rk[t].toInt()
            if (r in 1..20 && !opA[t + 1].isNaN()) {
                val prev = rk[t - w].toInt()
                val c0 = cl[t - 288]
                if (prev > 0 && prev - r >= 2 && c0 > 0f) {
                    val vv = (cl[t] - c0) / c0 * 100f
                    if (vv >= 0f) {
                        val entry = opA[t + 1].toDouble() * (1 + slip / 100)
                        val pct = DoubleArray(nExit)
                        val idx = IntArray(nExit)
                        var x = 0
                        for (bi in exB.indices) {
                            for (di in exD.indices) {
                                for (pi in tpsl.indices) {
                                    for (hi in holds.indices) {
                                        simInto(rk, cl, opA, hiA, loA, t, r, entry, slip, exB[bi], exD[di], tpsl[pi][0], tpsl[pi][1], holds[hi], steps, x, pct, idx)
                                        x++
                                    }
                                }
                            }
                        }
                        out.add(
                            GEvent(
                                doubleArrayOf(r.toDouble(), (prev - r).toDouble(), vv.toDouble()), pct, idx,
                                d.gridStart + (t + 1) * ms, ((t + 1).toDouble() / steps * 12).toInt().coerceIn(0, 11), t
                            )
                        )
                    }
                }
            }
            t++
        }
        return out
    }
}
