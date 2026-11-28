package com.btcvolume.notifier

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

class Variant(val id: String, val trig: Int, val thr: Double, val tp: Double, val sl: Double, val hold: Int) {
    val label: String
        get() = when (trig) {
            0 -> "score ≥ ${fmtNum(thr)}"
            1 -> "mouvement ≥ ${fmtNum(thr)} % en 3 min"
            else -> "rang : top/queue 10 et ±5 places"
        } + " · TP ${fmtNum(tp)} % / SL ${fmtNum(sl)} % · ${hold} min"
}

class Shadow(
    val v: Int, val symbol: String, val side: String, val t0: Long, val entry: Double,
    val tp: Double, val sl: Double, val score: Double, val rank: Int
) {
    var hi = entry
    var lo = entry
}

class LabTrade(
    val v: Int, val symbol: String, val side: String, val t0: Long, val t1: Long, val entry: Double, val exit: Double,
    val pct: Double, val mfe: Double, val mae: Double, val reason: String, val score: Double, val rank: Int
)

class LabStat(
    val v: Int, val n: Int, val wins: Int, val avg: Double, val pf: Double, val t: Double, val mfe: Double, val mae: Double,
    val nLong: Int, val avgLong: Double, val nShort: Int, val avgShort: Double
)

class LabSignal(val time: Long, val v: Int, val symbol: String, val side: String, val price: Double)

/**
 * Laboratoire : des dizaines de variantes ouvrent en permanence des positions FANTÔMES (aucun ordre) sur les jetons
 * les mieux scorés, long ou short selon le score, avec les coûts estimés par jeton. Les résultats servent à choisir
 * quelle variante ouvrir ensuite en position visible (manuelle, semi-automatique ou automatique).
 */
object Lab {
    const val FEE = 0.0005   // frais par côté, type Futures
    val variants: List<Variant> = buildVariants()
    val stats = MutableStateFlow<List<LabStat>>(emptyList())
    val signals = MutableStateFlow<List<LabSignal>>(emptyList())
    val status = MutableStateFlow("Désactivé")
    val promo = MutableStateFlow<Map<String, String>>(emptyMap())   // id de variante -> MANUAL, SEMI ou AUTO

    private val open = ArrayList<Shadow>()
    private val closed = ArrayList<LabTrade>()
    private val cooldown = HashMap<String, Long>()
    private val lock = Any()
    private var loaded = false
    private var lastStats = 0L
    private var cfgCache: Config? = null
    private var cfgAt = 0L
    private var nid = 12000

    private fun buildVariants(): List<Variant> {
        val out = ArrayList<Variant>()
        val trigs = listOf(Pair(0, 30.0), Pair(0, 45.0), Pair(0, 60.0), Pair(1, 2.0), Pair(1, 3.0), Pair(2, 5.0))
        val exits = listOf(Pair(1.5, 1.0), Pair(3.0, 1.5), Pair(5.0, 2.5))
        val holds = listOf(60, 240)
        for (t in trigs) {
            for (e in exits) {
                for (h in holds) {
                    out.add(Variant("T${t.first}-${t.second.toInt()}-${e.first}-${e.second}-$h", t.first, t.second, e.first, e.second, h))
                }
            }
        }
        return out
    }

    private fun file(c: Context): File {
        val d = File(c.filesDir, "lab")
        d.mkdirs()
        return File(d, "trades.csv")
    }

    private fun init(c: Context) {
        if (loaded) return
        loaded = true
        try {
            val f = file(c)
            if (f.exists()) {
                val lines = f.readLines()
                for (l in lines.takeLast(30_000)) {
                    val p = l.split(';')
                    if (p.size < 13 || p[0] == "v") continue
                    closed.add(
                        LabTrade(
                            p[0].toInt(), p[1], p[2], p[3].toLong(), p[4].toLong(), p[5].toDouble(), p[6].toDouble(),
                            p[7].toDouble(), p[8].toDouble(), p[9].toDouble(), p[10], p[11].toDouble(), p[12].toInt()
                        )
                    )
                }
            }
            val raw = c.getSharedPreferences("lab", Context.MODE_PRIVATE).getString("promo", null)
            if (raw != null) {
                val o = JSONObject(raw)
                val m = HashMap<String, String>()
                for (k in o.keys()) m[k] = o.getString(k)
                promo.value = m
            }
        } catch (e: Exception) { DebugLog.warn("Lab:116", e);
            // fichier illisible : on repart de zéro
        }
        recompute()
    }

    fun setPromo(c: Context, id: String, mode: String?) {
        val m = HashMap(promo.value)
        if (mode == null) m.remove(id) else m[id] = mode
        promo.value = m
        val o = JSONObject()
        for ((k, v) in m) o.put(k, v)
        c.getSharedPreferences("lab", Context.MODE_PRIVATE).edit().putString("promo", o.toString()).apply()
    }

    fun reset(c: Context) {
        synchronized(lock) {
            closed.clear()
            open.clear()
        }
        try {
            file(c).delete()
        } catch (e: Exception) { DebugLog.warn("Lab:138", e);
            // ignoré
        }
        recompute()
    }

    fun csvText(c: Context): String? = try {
        val f = file(c)
        if (f.exists() && f.length() < 8L * 1024 * 1024) f.readText() else null
    } catch (e: Exception) { DebugLog.warn("Lab:147", e);
        null
    }

    private fun slipOf(symbol: String): Double = (CostModel.liveSlip(symbol) + CostModel.EXTRA) / 100.0

    /** Appelé chaque seconde par le flux en direct. */
    fun tick(c: Context) {
        val now = System.currentTimeMillis()
        val cached = cfgCache
        val cfg = if (cached != null && now - cfgAt <= 5_000L) cached else Prefs.load(c).also {
            cfgCache = it
            cfgAt = now
        }
        if (!cfg.labOn) {
            if (status.value != "Désactivé") status.value = "Désactivé"
            return
        }
        init(c)
        val rows = RankEngine.latest
        val sc = ScoreEngine.scores.value
        if (rows.isEmpty() || sc.isEmpty()) {
            status.value = "En attente du flux et du score…"
            return
        }
        val ticks = LiveState.ticks.value

        // 1) suivi des positions fantômes ouvertes
        synchronized(lock) {
            val it = open.iterator()
            while (it.hasNext()) {
                val s = it.next()
                val px = ticks[s.symbol + "USDT"]?.price ?: continue
                if (px > s.hi) s.hi = px
                if (px < s.lo) s.lo = px
                val long = s.side == "LONG"
                val slip = slipOf(s.symbol)
                val v = variants[s.v]
                var exit = 0.0
                var reason = ""
                if (if (long) px <= s.sl else px >= s.sl) {
                    exit = if (long) s.sl * (1 - slip) else s.sl * (1 + slip)
                    reason = "SL"
                } else if (if (long) px >= s.tp else px <= s.tp) {
                    exit = s.tp
                    reason = "TP"
                } else if (now - s.t0 >= v.hold * 60_000L) {
                    exit = if (long) px * (1 - slip) else px * (1 + slip)
                    reason = "DUREE"
                }
                if (reason.isNotEmpty()) {
                    val dir = if (long) 1.0 else -1.0
                    val pct = dir * (exit - s.entry) / s.entry * 100.0 - 2 * FEE * 100.0
                    val mfe = if (long) (s.hi / s.entry - 1) * 100.0 else (s.entry - s.lo) / s.entry * 100.0
                    val mae = if (long) (s.lo / s.entry - 1) * 100.0 else (s.entry - s.hi) / s.entry * 100.0
                    val t = LabTrade(s.v, s.symbol, s.side, s.t0, now, s.entry, exit, pct, mfe, mae, reason, s.score, s.rank)
                    closed.add(t)
                    it.remove()
                    try {
                        val f = file(c)
                        if (!f.exists()) f.appendText("v;symbole;cote;t0;t1;entree;sortie;pct;plus_haut;plus_bas;raison;score;rang\n")
                        f.appendText("${t.v};${t.symbol};${t.side};${t.t0};${t.t1};${t.entry};${t.exit};${DebugLog.f(t.pct, 4)};${DebugLog.f(t.mfe, 3)};${DebugLog.f(t.mae, 3)};${t.reason};${DebugLog.f(t.score, 1)};${t.rank}\n")
                    } catch (e: Exception) { DebugLog.warn("Lab:209", e);
                        // ignoré
                    }
                }
            }
        }

        // 2) signaux : les jetons au score le plus marqué, pour chaque variante
        val n = rows.size
        val universe = rows.sortedByDescending { abs(sc[it.symbol] ?: 0.0) }.take(cfg.labTop.coerceIn(5, 60))
        val v3 = RankEngine.varsOver(3)
        var opened = 0
        for (r in universe) {
            val s = sc[r.symbol] ?: continue
            for ((vi, v) in variants.withIndex()) {
                val side: String? = when (v.trig) {
                    0 -> if (s >= v.thr) "LONG" else if (s <= -v.thr) "SHORT" else null
                    1 -> {
                        val m = v3[r.symbol]
                        if (m == null) null else if (m >= v.thr) "LONG" else if (m <= -v.thr) "SHORT" else null
                    }
                    else -> if (r.rank <= 10 && r.d15 >= 5) "LONG" else if (r.rank > n - 10 && r.d15 <= -5) "SHORT" else null
                }
                if (side == null) continue
                if (side == "SHORT" || v.trig == 0) continue   // score et shorts : significativement négatifs (journal du 23/11)
                val key = "$vi:${r.symbol}"
                if (now - (cooldown[key] ?: 0L) < 30 * 60_000L) continue
                var busy = false
                synchronized(lock) { busy = open.any { it.v == vi && it.symbol == r.symbol } }
                if (busy) continue
                cooldown[key] = now
                val slip = slipOf(r.symbol)
                val long = side == "LONG"
                val entry = if (long) r.price * (1 + slip) else r.price * (1 - slip)
                val tp = if (long) entry * (1 + v.tp / 100.0) else entry * (1 - v.tp / 100.0)
                val sl = if (long) entry * (1 - v.sl / 100.0) else entry * (1 + v.sl / 100.0)
                synchronized(lock) { open.add(Shadow(vi, r.symbol, side, now, entry, tp, sl, s, r.rank)) }
                opened++
                val mode = promo.value[v.id]
                if (mode != null) onPromoted(c, v, r, side, mode, s)
            }
        }

        if (now - lastStats >= 5_000L) {
            lastStats = now
            recompute()
        }
        var openN = 0
        synchronized(lock) { openN = open.size }
        status.value = "Actif · $openN positions fantômes ouvertes · ${closed.size} trades clôturés · univers ${universe.size} jetons"
    }

    private fun onPromoted(c: Context, v: Variant, r: RankRow, side: String, mode: String, score: Double) {
        DebugLog.log("LAB", "signal promu ${v.id} $side ${r.symbol} score=${DebugLog.f(score, 1)} mode=$mode")
        when (mode) {
            "AUTO" -> Thread {
                if (!Conductor.allows(TradePrefs.load(c), side, "LAB")) {
                    DebugLog.log("LAB", "ouverture auto ${r.symbol} $side ignorée : ${Conductor.why(TradePrefs.load(c), side)}")
                    return@Thread
                }
                val res = Trader.buy(c, r.symbol, "LAB", Signal(r.price, 0.0, r.varPct, 0.0, r.varPct), "LAB:${v.hold}", v.tp, v.sl, side)
                DebugLog.log("LAB", "ouverture auto ${r.symbol} $side → ${res.message}")
            }.start()
            "SEMI" -> notifySemi(c, v, r, side)
            else -> {
                val l = ArrayList<LabSignal>()
                l.add(LabSignal(System.currentTimeMillis(), variants.indexOf(v), r.symbol, side, r.price))
                l.addAll(signals.value.take(19))
                signals.value = l
            }
        }
    }

    private fun notifySemi(c: Context, v: Variant, r: RankRow, side: String) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(VolumeService.CH_ALERT, "Alertes de volume", NotificationManager.IMPORTANCE_HIGH))
        val id = nid++
        val buy = Intent(c, TradeActionReceiver::class.java)
            .setAction("com.btcvolume.notifier.BUY")
            .putExtra("symbol", r.symbol).putExtra("nid", id).putExtra("side", side)
            .putExtra("tp", v.tp).putExtra("sl", v.sl).putExtra("strat", "LAB:${v.hold}")
        val pi = PendingIntent.getBroadcast(c, id, buy, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(c, VolumeService.CH_ALERT)
            .setContentTitle("Laboratoire : $side ${r.symbol}")
            .setContentText(v.label)
            .setSmallIcon(R.drawable.ic_stat_scan)
            .addAction(Notification.Action.Builder(Icon.createWithResource(c, R.drawable.ic_stat_scan), "Ouvrir $side", pi).build())
            .setAutoCancel(true)
            .build()
        nm.notify(id, n)
    }

    /** Ouverture manuelle d'un signal du laboratoire. */
    fun openSignal(c: Context, s: LabSignal): TradeResult {
        val v = variants[s.v]
        val res = Trader.buy(c, s.symbol, "MANUAL", null, "LAB:${v.hold}", v.tp, v.sl, s.side)
        signals.value = signals.value.filter { it !== s }
        return res
    }

    // ---------------------------------------------------------------- statistiques et rapport

    private class Agg3 {
        var n = 0
        var wins = 0
        var sum = 0.0
        var sq = 0.0
        var sw = 0.0
        var sl = 0.0
        var mfe = 0.0
        var mae = 0.0
        var nL = 0
        var sL = 0.0
        var nS = 0
        var sS = 0.0
    }

    private fun recompute() {
        val a = Array(variants.size) { Agg3() }
        synchronized(lock) {
            for (t in closed) {
                val g = a[t.v]
                g.n++
                g.sum += t.pct
                g.sq += t.pct * t.pct
                if (t.pct > 0) {
                    g.wins++
                    g.sw += t.pct
                } else {
                    g.sl += t.pct
                }
                g.mfe += t.mfe
                g.mae += t.mae
                if (t.side == "LONG") {
                    g.nL++
                    g.sL += t.pct
                } else {
                    g.nS++
                    g.sS += t.pct
                }
            }
        }
        val out = ArrayList<LabStat>()
        for ((i, g) in a.withIndex()) {
            val avg = if (g.n > 0) g.sum / g.n else 0.0
            val t = if (g.n >= 2) {
                val v = (g.sq - g.n * avg * avg) / (g.n - 1)
                if (v > 0.0) avg / sqrt(v / g.n) else 0.0
            } else 0.0
            val pf = if (g.sl < 0) g.sw / -g.sl else if (g.sw > 0) Double.POSITIVE_INFINITY else 0.0
            out.add(
                LabStat(
                    i, g.n, g.wins, avg, pf, t, if (g.n > 0) g.mfe / g.n else 0.0, if (g.n > 0) g.mae / g.n else 0.0,
                    g.nL, if (g.nL > 0) g.sL / g.nL else 0.0, g.nS, if (g.nS > 0) g.sS / g.nS else 0.0
                )
            )
        }
        stats.value = out
    }

    fun threshold(): Double = sqrt(2.0 * ln(variants.size.toDouble()))

    fun reportLines(): List<String> {
        val tr: List<LabTrade> = synchronized(lock) { ArrayList(closed) }
        if (tr.isEmpty()) return listOf("Aucun trade clôturé pour le moment : laissez tourner le laboratoire plusieurs heures.")
        val st = stats.value
        val thr = threshold()
        val out = ArrayList<String>()
        out.add("${tr.size} trades fantômes clôturés sur ${variants.size} variantes. Seuil de hasard : t ≥ ${DebugLog.f(thr)}.")
        val above = st.count { it.n >= 30 && it.t >= thr }
        out.add(if (above == 0) "Aucune variante ne dépasse le seuil de hasard avec au moins 30 trades : pas d'avantage démontré pour l'instant." else "$above variante(s) dépassent le seuil avec au moins 30 trades : à confirmer avec les trades suivants avant de les promouvoir.")
        for (side in listOf("LONG", "SHORT")) {
            val l = tr.filter { it.side == side }
            if (l.isNotEmpty()) {
                out.add("$side : ${l.size} trades · moyenne ${DebugLog.f(l.map { it.pct }.average(), 3)} % · gagnants ${l.count { it.pct > 0 } * 100 / l.size} % · plus haut moyen ${DebugLog.f(l.map { it.mfe }.average())} % · plus bas moyen ${DebugLog.f(l.map { it.mae }.average())} %")
            }
        }
        val names = listOf("score combiné", "mouvement brusque", "rang")
        for (t in 0..2) {
            val ids = variants.indices.filter { variants[it].trig == t }.toSet()
            val l = tr.filter { it.v in ids }
            if (l.isNotEmpty()) out.add("Déclencheur ${names[t]} : ${l.size} trades · moyenne ${DebugLog.f(l.map { it.pct }.average(), 3)} % · gagnants ${l.count { it.pct > 0 } * 100 / l.size} %")
        }
        val tz = TimeZone.getDefault()
        val byHour = HashMap<Int, ArrayList<Double>>()
        for (t in tr) {
            val h = (((t.t0 + tz.getOffset(t.t0)) / 3_600_000L) % 24).toInt()
            byHour.getOrPut(h) { ArrayList() }.add(t.pct)
        }
        val hours = byHour.entries.filter { it.value.size >= 20 }.sortedByDescending { it.value.average() }
        if (hours.isNotEmpty()) {
            val best = hours.first()
            val worst = hours.last()
            out.add("Heure locale la plus favorable : ${best.key}h (${best.value.size} trades, moyenne ${DebugLog.f(best.value.average(), 3)} %) · la moins favorable : ${worst.key}h (${DebugLog.f(worst.value.average(), 3)} %)")
        }
        out.add("Coûts : frais ${DebugLog.f(FEE * 100, 2)} % par côté plus glissement estimé par jeton. Financement du Futures non inclus. Positions ouvertes perdues si l'application est redémarrée.")
        return out
    }
}
