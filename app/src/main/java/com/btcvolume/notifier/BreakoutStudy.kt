package com.btcvolume.notifier

import android.content.Context
import java.io.IOException
import java.util.Locale
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Étude « cassure du calme » : elle ne trade pas. Pour chaque jeton, quand les 20 dernières bougies sont calmes, on trace la boîte
 * (plus haut / plus bas) ; la première bougie qui la perce de 0,3 % est un événement. L'entrée est simulée AU NIVEAU de cassure
 * (plus un glissement de 0,15 %), pas après la grosse bougie. Douze schémas de sortie sont comparés (3 stops × 3 objectifs ou sortie
 * suiveuse EMA25), avec la même mesure pour une entrée au hasard. Les cassures vers le bas servent aux shorts en Futures.
 */
object BreakoutStudy {
    const val BUF = 0.3            // dépassement de la boîte, en %
    const val SLIP = 0.15          // glissement supposé sur un ordre stop de cassure, en %
    const val FEE = 0.2
    const val STOP_EXTRA = 0.1
    val STOPS = doubleArrayOf(2.0, 3.0, 4.0)
    val TPS = doubleArrayOf(3.0, 5.0, 8.0)
    const val NS = 3
    const val NX = 4               // trois objectifs fixes + la sortie suiveuse
    const val NOUT = 12
    private const val CLUSTER_MS = 1_800_000L

    fun label(idx: Int): String {
        val si = idx / NX
        val xi = idx % NX
        return "stop ${fmtNum(STOPS[si])} % · " + if (xi < 3) "TP ${fmtNum(TPS[xi])} %" else "sortie EMA(25)"
    }

    /** Schéma d'une sortie : net en % après frais. Bougie d'entrée : seule sa clôture compte (prudence sur l'ordre des mouvements). */
    private fun sim(h: FloatArray, l: FloatArray, c: FloatArray, e25: DoubleArray, j: Int, dir: Int, fill: Double, last: Int, stopPct: Double, tpPct: Double): Double {
        val stopP = if (dir > 0) fill * (1 - stopPct / 100) else fill * (1 + stopPct / 100)
        val stopNet = -stopPct - FEE - STOP_EXTRA
        val trail = tpPct.isNaN()
        val tpP = if (trail) Double.NaN else if (dir > 0) fill * (1 + tpPct / 100) else fill * (1 - tpPct / 100)
        val cj = c[j].toDouble()
        if (if (dir > 0) cj <= stopP else cj >= stopP) return stopNet
        if (!trail && (if (dir > 0) cj >= tpP else cj <= tpP)) return tpPct - FEE
        for (k in j + 1..last) {
            val lo = l[k].toDouble()
            val hi = h[k].toDouble()
            if (if (dir > 0) lo <= stopP else hi >= stopP) return stopNet
            if (!trail) {
                if (if (dir > 0) hi >= tpP else lo <= tpP) return tpPct - FEE
            } else {
                val ck = c[k].toDouble()
                if (if (dir > 0) ck < e25[k] else ck > e25[k]) return dir * (ck / fill - 1.0) * 100.0 - FEE
            }
        }
        return dir * (c[last] / fill - 1.0) * 100.0 - FEE
    }

    /** Net (en %) des douze schémas de sortie pour une entrée au prix [fill] pendant la bougie [j] ; dir = +1 achat, −1 vente à découvert. */
    fun outcomes(h: FloatArray, l: FloatArray, c: FloatArray, e25: DoubleArray, j: Int, dir: Int, fill: Double, horizon: Int): FloatArray {
        val out = FloatArray(NOUT)
        val last = min(c.size - 1, j + horizon - 1)
        for (si in 0 until NS) {
            for (xi in 0 until NX) {
                out[si * NX + xi] = sim(h, l, c, e25, j, dir, fill, last, STOPS[si], if (xi < 3) TPS[xi] else Double.NaN).toFloat()
            }
        }
        return out
    }

    /** Gain potentiel maximal (en %) dans le sens de l'entrée avant un stop de 3 %. */
    fun mfe(h: FloatArray, l: FloatArray, c: FloatArray, j: Int, dir: Int, fill: Double, horizon: Int): Double {
        val last = min(c.size - 1, j + horizon - 1)
        val stopP = if (dir > 0) fill * 0.97 else fill * 1.03
        val cj = c[j].toDouble()
        if (if (dir > 0) cj <= stopP else cj >= stopP) return 0.0
        var best = dir * (cj / fill - 1.0) * 100.0
        for (k in j + 1..last) {
            val lo = l[k].toDouble()
            val hi = h[k].toDouble()
            if (if (dir > 0) lo <= stopP else hi >= stopP) break
            best = max(best, if (dir > 0) (hi / fill - 1.0) * 100.0 else (1.0 - lo / fill) * 100.0)
        }
        return max(0.0, best)
    }

    /** Cumul par fenêtre de 30 minutes : un événement = la moyenne de sa fenêtre pour la statistique t. */
    class Agg(val nc: Int) {
        val s = FloatArray(nc * (NOUT + 1))
        var n = 0

        fun add(ci: Int, p: FloatArray) {
            val b = ci.coerceIn(0, nc - 1) * (NOUT + 1)
            for (i in 0 until NOUT) s[b + i] += p[i]
            s[b + NOUT] += 1f
            n++
        }

        fun clusters(): Int {
            var k = 0
            for (c in 0 until nc) if (s[c * (NOUT + 1) + NOUT] > 0f) k++
            return k
        }

        /** (moyenne par événement, statistique t par fenêtre) de chaque schéma. */
        fun stats(): List<Pair<Double, Double>> {
            val out = ArrayList<Pair<Double, Double>>()
            for (i in 0 until NOUT) {
                var total = 0.0
                val means = ArrayList<Double>()
                for (c in 0 until nc) {
                    val b = c * (NOUT + 1)
                    val cnt = s[b + NOUT]
                    if (cnt > 0f) {
                        total += s[b + i]
                        means.add(s[b + i] / cnt.toDouble())
                    }
                }
                var t = 0.0
                if (means.size >= 3) {
                    val m = means.average()
                    val sd = sqrt(means.sumOf { (it - m) * (it - m) } / (means.size - 1))
                    if (sd > 0.0) t = m / (sd / sqrt(means.size.toDouble()))
                }
                out.add(Pair(if (n > 0) total / n else 0.0, t))
            }
            return out
        }
    }

    class Block(val title: String, val n: Int, val perMonth: Double, val clusters: Int, val extra: String, val means: List<Double>, val ts: List<Double>)
    class Split(val label: String, val n: Int, val ref: Double, val refT: Double, val trail: Double, val trailT: Double)
    class Result(
        val tf: String, val up: Block, val upBase: Block, val down: Block, val downBase: Block,
        val splitsUp: List<Split>, val splitsDown: List<Split>, val tokens: Int, val days: Int, val ambiguous: Int, val note: String
    )

    private fun block(title: String, a: Agg, months: Double, extra: String): Block {
        val st = a.stats()
        return Block(title, a.n, a.n / months, a.clusters(), extra, st.map { it.first }, st.map { it.second })
    }

    private fun split(label: String, a: Agg): Split {
        val st = a.stats()
        return Split(label, a.n, st[5].first, st[5].second, st[7].first, st[7].second)   // stop 3 % : TP 5 % et sortie suiveuse
    }

    /** Lecture honnête : le meilleur des douze schémas, comparé au même schéma sur entrée au hasard et au seuil de hasard. */
    fun verdict(ev: Block, base: Block): String {
        if (ev.n < 30) return "Trop peu de cassures (${ev.n}) pour conclure."
        var bi = 0
        for (i in 1 until NOUT) if (ev.means[i] > ev.means[bi]) bi = i
        val threshold = sqrt(2.0 * ln(NOUT.toDouble()))
        val tTxt = String.format(Locale.US, "%.2f", ev.ts[bi])
        val thTxt = String.format(Locale.US, "%.2f", threshold)
        return if (ev.ts[bi] >= threshold && ev.means[bi] > 0.0 && ev.means[bi] > base.means[bi] + 0.3) {
            "Meilleur schéma : ${label(bi)} (t = $tTxt, seuil de hasard $thTxt pour 12 schémas). À confirmer sur une autre période avant tout trade."
        } else {
            "Aucun avantage démontré : le meilleur schéma (${label(bi)}) a t = $tTxt pour un seuil de hasard de $thTxt, ou ne bat pas l'entrée au hasard."
        }
    }

    private fun f(x: Double, d: Int = 2): String = String.format(Locale.US, "%.${d}f", x)

    fun reportLines(r: Result): List<String> {
        val lines = ArrayList<String>()
        lines.add("bougies=${r.tf} cryptos=${r.tokens} jours=${r.days} cassures ambiguës ignorées=${r.ambiguous}")
        lines.add(r.note)
        for (b in listOf(r.up, r.upBase, r.down, r.downBase)) {
            lines.add("${b.title} | n=${b.n} par mois=${f(b.perMonth, 1)} groupes=${b.clusters} | ${b.extra}")
            for (i in 0 until NOUT) lines.add("   ${label(i)} : ${f(b.means[i], 3)} % (t=${f(b.ts[i], 2)})")
        }
        for ((name, list) in listOf(Pair("achats", r.splitsUp), Pair("shorts", r.splitsDown))) {
            for (s in list) lines.add("découpage $name | ${s.label} | n=${s.n} | stop 3 % TP 5 % : ${f(s.ref, 3)} % (t=${f(s.refT, 2)}) | stop 3 % EMA25 : ${f(s.trail, 3)} % (t=${f(s.trailT, 2)})")
        }
        lines.add(verdict(r.up, r.upBase))
        return lines
    }

    private class FList {
        var a = FloatArray(1024)
        var n = 0
        fun add(x: Float) {
            if (n == a.size) a = a.copyOf(n * 2)
            a[n++] = x
        }

        fun median(): Double {
            if (n == 0) return 0.0
            val b = a.copyOf(n)
            b.sort()
            return if (n % 2 == 1) b[n / 2].toDouble() else (b[n / 2 - 1] + b[n / 2]) / 2.0
        }
    }

    /** Un jeu de cumuls pour un sens (achat ou vente) : tous les événements puis les découpages. */
    private class Side(nc: Int) {
        val all = Agg(nc)
        val base = Agg(nc)
        val width = Array(4) { Agg(nc) }
        val calm = Array(3) { Agg(nc) }
        val vol = Array(3) { Agg(nc) }
        val mfe = FList()
        var falseBo = 0
    }

    fun run(c: Context, tf: String, progress: (String) -> Unit): Result {
        val p = EventStudy.params(tf)
        val tfName = when (tf) {
            "5m" -> "5 min"
            "15m" -> "15 min"
            else -> "3 min"
        }
        val btc = HistoryStore.readArrays(c, tf, "BTC")
            ?: throw IOException("Historique $tfName absent : lancez le téléchargement de l'historique (Accès rapide > Historique des données).")
        val days = p.days
        val startT = btc.t.last() - days * 86_400_000L
        val months = days / 30.4375
        val nc = (days * 86_400_000L / CLUSTER_MS).toInt() + 1
        val syms = HistoryStore.symbols(c).filter { it != "BTC" }.take(p.nTok)
        if (syms.size < 10) throw IOException("Pas assez de cryptos dans l'historique : relancez le téléchargement.")
        val up = Side(nc)
        val dn = Side(nc)
        var ambiguous = 0
        var used = 0
        for ((ti, sym) in syms.withIndex()) {
            val a = HistoryStore.readArrays(c, tf, sym) ?: continue
            val n = a.t.size
            if (n < 700) continue
            used++
            val close = DoubleArray(n) { a.c[it].toDouble() }
            val e25 = Ind.ema(close, 25)
            val ps = DoubleArray(n + 1)
            for (k in 0 until n) ps[k + 1] = ps[k] + (if (a.c[k] > 0f) (a.h[k] - a.l[k]).toDouble() / a.c[k] * 100.0 else 0.0)
            fun mean(x: Int, y: Int): Double = (ps[y] - ps[x]) / (y - x)
            fun calmAt(j: Int): Boolean {
                if (j < 120) return false
                val r20 = mean(j - 20, j)
                val rOld = mean(j - 120, j - 20)
                return r20 <= p.rangeCap && rOld > 0.0 && r20 / rOld <= 0.7
            }
            var next = 120
            for (j in 120 until n - 2) {
                if (a.t[j] < startT) continue
                val ci = ((a.t[j] - startT) / CLUSTER_MS).toInt()
                if (j % p.baseStep == 0) {
                    up.base.add(ci, outcomes(a.h, a.l, a.c, e25, j, 1, a.o[j] * (1 + SLIP / 100), p.horizon))
                    dn.base.add(ci, outcomes(a.h, a.l, a.c, e25, j, -1, a.o[j] * (1 - SLIP / 100), p.horizon))
                }
                if (j < next || !calmAt(j)) continue
                var boxHigh = 0.0
                var boxLow = Double.MAX_VALUE
                for (k in j - 20 until j) {
                    boxHigh = max(boxHigh, a.h[k].toDouble())
                    boxLow = min(boxLow, a.l[k].toDouble())
                }
                val upLevel = boxHigh * (1 + BUF / 100)
                val dnLevel = boxLow * (1 - BUF / 100)
                val upTrig = a.h[j] >= upLevel
                val dnTrig = a.l[j] <= dnLevel
                if (upTrig && dnTrig) {
                    ambiguous++
                    next = j + 5
                    continue
                }
                if (!upTrig && !dnTrig) continue
                val dir = if (upTrig) 1 else -1
                val side = if (upTrig) up else dn
                val fill = if (upTrig) max(upLevel, a.o[j].toDouble()) * (1 + SLIP / 100) else min(dnLevel, a.o[j].toDouble()) * (1 - SLIP / 100)
                val width = (boxHigh - boxLow) / boxLow * 100.0
                var calmLen = 0
                var k = j - 1
                while (k >= 120 && calmLen < 300 && calmAt(k)) {
                    calmLen++
                    k--
                }
                val med = EventStudy.median(a.v, j - 20, j)
                val volx = if (med > 0.0) a.v[j] / med else 0.0
                var fb = false
                for (q in j + 1..min(n - 1, j + 5)) {
                    if (if (upTrig) a.c[q] < boxHigh else a.c[q] > boxLow) fb = true
                }
                val pct = outcomes(a.h, a.l, a.c, e25, j, dir, fill, p.horizon)
                side.all.add(ci, pct)
                side.width[if (width <= 1.0) 0 else if (width <= 2.0) 1 else if (width <= 4.0) 2 else 3].add(ci, pct)
                side.calm[if (calmLen < 40) 0 else if (calmLen <= 100) 1 else 2].add(ci, pct)
                side.vol[if (volx < 1.5) 0 else if (volx < 3.0) 1 else 2].add(ci, pct)
                side.mfe.add(mfe(a.h, a.l, a.c, j, dir, fill, p.horizon).toFloat())
                if (fb) side.falseBo++
                next = j + 20
            }
            if (ti % 10 == 0) progress("Cassure du calme $tfName : ${ti + 1}/${syms.size} cryptos, ${up.all.n + dn.all.n} cassures…")
        }
        progress("Cassure du calme $tfName : calcul des tableaux…")
        fun extra(s: Side) = if (s.all.n == 0) "aucune cassure" else
            "fausses cassures (retour dans la boîte en 5 bougies) ${f(s.falseBo * 100.0 / s.all.n, 1)} % · gain potentiel médian ${f(s.mfe.median(), 2)} %"
        val widthNames = listOf("calme ≤ 1 % de large", "calme de 1 à 2 %", "calme de 2 à 4 %", "calme > 4 %")
        val calmNames = listOf("calme < 40 bougies", "calme de 40 à 100 bougies", "calme > 100 bougies")
        val volNames = listOf("volume < 1,5 × la médiane", "volume de 1,5 à 3 ×", "volume ≥ 3 ×")
        fun splits(s: Side): List<Split> {
            val out = ArrayList<Split>()
            for (i in 0 until 4) out.add(split(widthNames[i], s.width[i]))
            for (i in 0 until 3) out.add(split(calmNames[i], s.calm[i]))
            for (i in 0 until 3) out.add(split(volNames[i], s.vol[i]))
            return out
        }
        return Result(
            tf,
            block("Cassures vers le HAUT (achat)", up.all, months, extra(up)),
            block("Référence : achat au hasard", up.base, months, "1 bougie sur ${p.baseStep}"),
            block("Cassures vers le BAS (short, Futures seulement)", dn.all, months, extra(dn)),
            block("Référence : short au hasard", dn.base, months, "1 bougie sur ${p.baseStep}"),
            splits(up), splits(dn), used, days, ambiguous,
            "Bougies de $tfName, $days jours, $used cryptos. Calme = amplitude moyenne des 20 dernières bougies ≤ ${f(p.rangeCap)} % et ≤ 0,7 × celle des 100 précédentes ; " +
                "cassure = la boîte de ces 20 bougies percée de $BUF %, une seule cassure par 20 bougies et par jeton. Entrée au niveau de cassure plus $SLIP % de glissement, " +
                "frais 0,2 % (0,3 % sur un stop), seule la clôture de la bougie d'entrée compte, horizon de 8 h. Un groupe = une fenêtre de 30 minutes. " +
                "Douze schémas de sortie sont comparés : le meilleur est mécaniquement flatté, d'où le seuil de hasard. Biais de survie : jetons encore cotés seulement."
        )
    }
}
