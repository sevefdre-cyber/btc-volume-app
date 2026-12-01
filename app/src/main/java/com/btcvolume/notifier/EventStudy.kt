package com.btcvolume.notifier

import android.content.Context
import java.io.IOException
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Étude d'événements « compression puis explosion » : elle ne trade pas. Elle repère dans l'historique de 3 minutes toutes les grosses
 * bougies vertes, mesure ce qui s'est passé ensuite, et montre ce que chaque filtre (première bougie de la séquence, compression avant,
 * volume, EMA 7 > 25 > 99, MACD, mèche haute) change au résultat. Elle donne aussi une référence : l'entrée au hasard.
 */
object EventStudy {
    const val FEE = 0.2              // frais aller-retour, en %
    const val STOP_EXTRA = 0.1       // glissement supplémentaire quand le stop est touché
    const val HORIZON = 160          // 8 h de bougies de 3 min
    private const val CLUSTER_MS = 1_800_000L

    class Outcome(val hit5: Boolean, val hit10: Boolean, val mfe: Double, val fixed: Double, val tr7: Double, val tr25: Double)

    /**
     * Résultat d'une entrée à l'ouverture de la bougie qui suit la bougie [i], avec un stop initial à −2 % (prioritaire dans une même bougie) :
     * atteint +5 % / +10 % avant le stop, gain potentiel maximal avant le stop, TP 5 % / SL 2 %, et sorties suiveuses sous l'EMA(7) et l'EMA(25).
     */
    fun outcome(
        o: FloatArray, h: FloatArray, l: FloatArray, c: FloatArray, e7: DoubleArray, e25: DoubleArray, i: Int, horizon: Int = HORIZON
    ): Outcome? {
        val s = i + 1
        if (s >= c.size) return null
        val entry = o[s].toDouble()
        if (entry <= 0.0) return null
        val last = min(c.size - 1, s + horizon - 1)
        val stopP = entry * 0.98
        val t5 = entry * 1.05
        val t10 = entry * 1.10
        var stopAt = -1
        var at5 = -1
        var at10 = -1
        var maxHigh = entry
        for (j in s..last) {
            if (l[j] <= stopP) {
                stopAt = j
                break
            }
            maxHigh = max(maxHigh, h[j].toDouble())
            if (at5 < 0 && h[j] >= t5) at5 = j
            if (at10 < 0 && h[j] >= t10) at10 = j
        }
        val endPct = (c[last] / entry - 1.0) * 100.0 - FEE
        val fixed = if (at5 >= 0) 5.0 - FEE else if (stopAt >= 0) -2.0 - FEE - STOP_EXTRA else endPct
        fun trail(ema: DoubleArray): Double {
            for (j in s..last) {
                if (l[j] <= stopP) return -2.0 - FEE - STOP_EXTRA
                if (j > s && c[j] < ema[j]) return (c[j] / entry - 1.0) * 100.0 - FEE
            }
            return endPct
        }
        return Outcome(at5 >= 0, at10 >= 0, (maxHigh / entry - 1.0) * 100.0, fixed, trail(e7), trail(e25))
    }

    /** Part de la mèche haute dans l'amplitude de la bougie : proche de 1 = bougie de retournement. */
    fun wickRatio(o: Float, h: Float, l: Float, c: Float): Double {
        val range = (h - l).toDouble()
        return if (range <= 0.0) 0.0 else (h - maxOf(o, c)).toDouble() / range
    }

    fun meanRange(r: DoubleArray, from: Int, toExcl: Int): Double {
        var s = 0.0
        var n = 0
        for (j in max(0, from) until min(r.size, toExcl)) {
            s += r[j]
            n++
        }
        return if (n == 0) 0.0 else s / n
    }

    /** Nombre de bougies consécutives juste avant [i] dont le corps atteint [minBody] % (borné à 10). */
    fun seqCount(body: DoubleArray, i: Int, minBody: Double): Int {
        var k = 0
        var j = i - 1
        while (j >= 0 && k < 10 && body[j] >= minBody) {
            k++
            j--
        }
        return k
    }

    fun median(v: FloatArray, from: Int, toExcl: Int): Double {
        val a = v.copyOfRange(max(0, from), min(v.size, toExcl))
        if (a.isEmpty()) return 0.0
        a.sort()
        val m = a.size / 2
        return if (a.size % 2 == 1) a[m].toDouble() else (a[m - 1] + a[m]) / 2.0
    }

    private fun medianD(v: List<Double>): Double {
        if (v.isEmpty()) return 0.0
        val a = v.sorted()
        val m = a.size / 2
        return if (a.size % 2 == 1) a[m] else (a[m - 1] + a[m]) / 2.0
    }

    class Ev(
        val t: Long, val body: Double, val k: Int, val comp: Double, val range20: Double, val volx: Double,
        val align: Boolean, val macd: Boolean, val wick: Double, val o: Outcome
    )

    class Row(
        val label: String, val n: Int, val perMonth: Double, val clusters: Int, val hit5: Double, val hit10: Double, val mfeMed: Double,
        val fixed: Double, val fixedT: Double, val tr7: Double, val tr7Pf: Double, val tr25: Double
    )

    class Result(
        val rows: List<Row>, val bands: List<Row>, val hours: List<Pair<Int, Int>>,
        val tokens: Int, val days: Int, val candidates: Int, val note: String
    )

    /** Statistiques d'un lot d'événements (heure, résultat). La statistique t compte les groupes de 30 minutes, pas les événements. */
    fun rowOf(label: String, items: List<Pair<Long, Outcome>>, months: Double): Row {
        val n = items.size
        if (n == 0) return Row(label, 0, 0.0, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        val byCluster = HashMap<Long, MutableList<Double>>()
        for ((t, o) in items) byCluster.getOrPut(t / CLUSTER_MS) { ArrayList() }.add(o.fixed)
        val means = byCluster.values.map { it.average() }
        var tStat = 0.0
        if (means.size >= 3) {
            val m = means.average()
            val sd = sqrt(means.sumOf { (it - m) * (it - m) } / (means.size - 1))
            if (sd > 0.0) tStat = m / (sd / sqrt(means.size.toDouble()))
        }
        var pos = 0.0
        var neg = 0.0
        for ((_, o) in items) if (o.tr7 > 0) pos += o.tr7 else neg += o.tr7
        return Row(
            label, n, n / months, byCluster.size,
            items.count { it.second.hit5 } * 100.0 / n, items.count { it.second.hit10 } * 100.0 / n,
            medianD(items.map { it.second.mfe }), items.sumOf { it.second.fixed } / n, tStat,
            items.sumOf { it.second.tr7 } / n, if (neg < 0) pos / -neg else if (pos > 0) Double.POSITIVE_INFINITY else 0.0,
            items.sumOf { it.second.tr25 } / n
        )
    }

    /** Lecture honnête du profil complet comparé à la référence au hasard. */
    fun verdict(full: Row, base: Row): String = when {
        full.n < 30 -> "Trop peu d'événements (${full.n}) avec le profil complet pour conclure : il faut assouplir un filtre ou allonger l'historique."
        full.fixedT >= 2.0 && full.fixed > base.fixed && full.tr7 > 0.0 ->
            "Le profil complet fait mieux que le hasard et son résultat par groupes est notable (t = ${fmtNum(Math.round(full.fixedT * 100) / 100.0)}). " +
                "À confirmer en laboratoire sur 30 jours avant tout trade."
        else -> "Aucun avantage net démontré par groupes sur cette période : après frais, le profil complet ne se distingue pas clairement du hasard."
    }

    fun run(c: Context, nTok: Int, progress: (String) -> Unit): Result {
        val btc = HistoryStore.readArrays(c, "3m", "BTC")
            ?: throw IOException("Historique 3 min absent : lancez le téléchargement de l'historique (Accès rapide > Historique des données).")
        val days = 90
        val startT = btc.t.last() - days * 86_400_000L
        val months = days / 30.4375
        val syms = HistoryStore.symbols(c).filter { it != "BTC" }.take(nTok)
        if (syms.size < 10) throw IOException("Pas assez de cryptos dans l'historique : relancez le téléchargement.")
        val evs = ArrayList<Ev>()
        val base = ArrayList<Pair<Long, Outcome>>()
        var used = 0
        var candidates = 0
        for ((ti, sym) in syms.withIndex()) {
            val a = HistoryStore.readArrays(c, "3m", sym) ?: continue
            val n = a.t.size
            if (n < 700) continue
            used++
            val close = DoubleArray(n) { a.c[it].toDouble() }
            val e7 = Ind.ema(close, 7)
            val e25 = Ind.ema(close, 25)
            val e99 = Ind.ema(close, 99)
            val macd = Ind.macdLines(close, 12, 26, 9)
            val body = DoubleArray(n) { if (a.o[it] > 0f) (a.c[it] - a.o[it]).toDouble() / a.o[it] * 100.0 else 0.0 }
            val rng = DoubleArray(n) { if (a.c[it] > 0f) (a.h[it] - a.l[it]).toDouble() / a.c[it] * 100.0 else 0.0 }
            for (i in 120 until n - 2) {
                if (a.t[i] < startT) continue
                if (i % 25 == 0) {
                    val ob = outcome(a.o, a.h, a.l, a.c, e7, e25, i)
                    if (ob != null) base.add(Pair(a.t[i], ob))
                }
                if (body[i] < 1.0) continue
                val ob = outcome(a.o, a.h, a.l, a.c, e7, e25, i) ?: continue
                candidates++
                val r20 = meanRange(rng, i - 20, i)
                val rOld = meanRange(rng, i - 120, i - 20)
                val med = median(a.v, i - 20, i)
                evs.add(
                    Ev(
                        a.t[i], body[i], seqCount(body, i, 1.0), if (rOld > 0.0) r20 / rOld else 99.0, r20,
                        if (med > 0.0) a.v[i] / med else 0.0,
                        e7[i] > e25[i] && e25[i] > e99[i], macd[0][i] > macd[1][i],
                        wickRatio(a.o[i], a.h[i], a.l[i], a.c[i]), ob
                    )
                )
            }
            if (ti % 5 == 0) progress("Étude d'événements : ${ti + 1}/${syms.size} cryptos, $candidates grosses bougies…")
        }
        progress("Étude d'événements : calcul des tableaux…")
        fun pairs(f: (Ev) -> Boolean) = evs.filter(f).map { Pair(it.t, it.o) }
        val compressed = { e: Ev -> e.comp <= 0.7 && e.range20 <= 0.8 }
        val rows = ArrayList<Row>()
        rows.add(rowOf("Référence : entrée au hasard (1 bougie sur 25)", base, months))
        rows.add(rowOf("Toutes les bougies à corps ≥ 2 %", pairs { it.body >= 2.0 }, months))
        rows.add(rowOf("+ première ou deuxième bougie de la séquence", pairs { it.body >= 2.0 && it.k <= 1 }, months))
        rows.add(rowOf("+ compression avant (calme)", pairs { it.body >= 2.0 && it.k <= 1 && compressed(it) }, months))
        rows.add(rowOf("+ volume ≥ 3 × la médiane", pairs { it.body >= 2.0 && it.k <= 1 && compressed(it) && it.volx >= 3.0 }, months))
        rows.add(rowOf("+ EMA 7 > 25 > 99", pairs { it.body >= 2.0 && it.k <= 1 && compressed(it) && it.volx >= 3.0 && it.align }, months))
        rows.add(rowOf("+ DIF au-dessus du DEA", pairs { it.body >= 2.0 && it.k <= 1 && compressed(it) && it.volx >= 3.0 && it.align && it.macd }, months))
        val full = { e: Ev -> e.k <= 1 && compressed(e) && e.volx >= 3.0 && e.align && e.macd && e.wick <= 0.35 }
        rows.add(rowOf("+ mèche haute ≤ 35 % (anti-sommet) : profil complet", pairs { it.body >= 2.0 && full(it) }, months))
        val bandDefs = listOf(Pair(1.0, 2.0), Pair(2.0, 3.0), Pair(3.0, 5.0), Pair(5.0, 9.0), Pair(9.0, Double.POSITIVE_INFINITY))
        val bands = bandDefs.map { (lo, hi) ->
            val name = if (hi.isInfinite()) "corps ≥ ${fmtNum(lo)} %" else "corps de ${fmtNum(lo)} à ${fmtNum(hi)} %"
            rowOf("Profil complet, $name", pairs { full(it) && it.body >= lo && it.body < hi }, months)
        }
        val hourCount = HashMap<Int, Int>()
        val cal = Calendar.getInstance()
        for (e in evs) {
            if (e.body < 2.0 || !full(e)) continue
            cal.timeInMillis = e.t
            val hh = cal.get(Calendar.HOUR_OF_DAY)
            hourCount[hh] = (hourCount[hh] ?: 0) + 1
        }
        val hours = hourCount.entries.sortedByDescending { it.value }.take(5).map { Pair(it.key, it.value) }
        return Result(
            rows, bands, hours, used, days, candidates,
            "Entrée à l'ouverture de la bougie suivante, frais 0,2 % (0,3 % sur un stop), stop de 2 % prioritaire dans une même bougie, " +
                "horizon de 8 h, $days jours de bougies de 3 min sur $used cryptos. Un groupe = une fenêtre de 30 minutes : les jetons explosent " +
                "souvent ensemble, la statistique t compte donc les groupes. Biais de survie : seuls les jetons encore cotés sont dans l'historique."
        )
    }
}
