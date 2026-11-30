package com.btcvolume.notifier

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Réglages d'une barrière. Identifiants : BAR3, BAR15, BAR60 (flux de Bitcoin en bougies de 3 min, 15 min, 1 h)
 * et TOK3, TOK15, TOK60 (même règle appliquée à la bougie de 3 min, 15 min ou 1 h de chaque jeton, sans attendre Bitcoin).
 */
data class BarCfg(
    val on: Boolean = false,
    val thr: Double = 0.65,        // corps de bougie minimal (variation clôture / ouverture), en %
    val thrMax: Double = 100.0,    // corps de bougie maximal, en % (100 = sans limite) : la bougie doit être dans l'intervalle [thr, thrMax[
    val macd: Int = 1,             // 0 = sans MACD, 1 = 12/26/9, 2 = 8/17/9, 3 = 5/13/5
    val waitCross: Int = 3,        // bougie d'abord : nombre de bougies pour attendre le croisement du MACD
    val waitCandle: Int = 6,       // croisement d'abord : nombre de bougies pour attendre la bougie (0 = sans limite)
    val k: Int = 3,                // nombre de jetons ouverts à chaque déclenchement
    val tp: Double = 2.5,
    val sl: Double = 1.5,
    val holdMin: Int = 90,         // durée maximale d'une position, en minutes
    val longOn: Boolean = true,
    val shortOn: Boolean = false,
    val openMin: Int = 30,         // durée pendant laquelle la barrière reste ouverte pour le scan et le classement
    val trade: Boolean = false     // test : la barrière ouvre elle-même des positions d'essai (sinon elle sert seulement de filtre)
)

object BarPrefs {
    val IDS = listOf("BAR3", "BAR15", "BAR60", "TOK3", "TOK15", "TOK60")

    fun isToken(id: String): Boolean = id.startsWith("TOK")

    fun tf(id: String): String = when (id) {
        "BAR15", "TOK15" -> "15m"
        "BAR60", "TOK60" -> "1h"
        else -> "3m"
    }

    /** Taille de bougie en clair : « 3 min », « 15 min » ou « 1 h ». */
    fun tfLabel(id: String): String = when (tf(id)) {
        "15m" -> "15 min"
        "1h" -> "1 h"
        else -> "3 min"
    }

    fun title(id: String): String = when (id) {
        "BAR3" -> "Filtre de barrière BTC · 3 min"
        "BAR15" -> "Filtre de barrière BTC · 15 min"
        "BAR60" -> "Filtre de barrière BTC · 1 h"
        "TOK15" -> "Mode jeton seul · bougies de 15 min"
        "TOK60" -> "Mode jeton seul · bougies de 1 h"
        else -> "Mode jeton seul · bougies de 3 min"
    }

    fun defaults(id: String): BarCfg = when (id) {
        "BAR15" -> BarCfg(thr = 1.2, tp = 4.0, sl = 2.0, holdMin = 360, openMin = 90)
        "BAR60" -> BarCfg(thr = 2.0, tp = 5.0, sl = 3.0, holdMin = 1440, openMin = 240)
        "TOK3" -> BarCfg(thr = 0.65, tp = 2.0, sl = 1.2, holdMin = 60, k = 2)
        "TOK15" -> BarCfg(thr = 1.2, tp = 4.0, sl = 2.0, holdMin = 360, k = 2)
        "TOK60" -> BarCfg(thr = 2.0, tp = 5.0, sl = 3.0, holdMin = 1440, k = 2)
        else -> BarCfg(thr = 0.65, tp = 2.5, sl = 1.5, holdMin = 90)
    }

    private fun sp(c: Context) = c.getSharedPreferences("bar", Context.MODE_PRIVATE)

    fun load(c: Context, id: String): BarCfg {
        val p = sp(c)
        val d = defaults(id)
        fun dbl(k: String, def: Double): Double = p.getString("$id.$k", null)?.toDoubleOrNull() ?: def
        return BarCfg(
            on = p.getBoolean("$id.on", d.on),
            thr = dbl("thr", d.thr),
            thrMax = dbl("thrMax", d.thrMax),
            macd = p.getInt("$id.macd", d.macd),
            waitCross = p.getInt("$id.wc", d.waitCross),
            waitCandle = p.getInt("$id.wcd", d.waitCandle),
            k = p.getInt("$id.k", d.k),
            tp = dbl("tp", d.tp),
            sl = dbl("sl", d.sl),
            holdMin = p.getInt("$id.hold", d.holdMin),
            longOn = p.getBoolean("$id.long", d.longOn),
            shortOn = p.getBoolean("$id.short", d.shortOn),
            openMin = p.getInt("$id.open", d.openMin),
            trade = p.getBoolean("$id.trade", d.trade)
        )
    }

    fun save(c: Context, id: String, x: BarCfg) {
        sp(c).edit()
            .putBoolean("$id.on", x.on)
            .putString("$id.thr", x.thr.toString())
            .putString("$id.thrMax", x.thrMax.toString())
            .putInt("$id.macd", x.macd)
            .putInt("$id.wc", x.waitCross)
            .putInt("$id.wcd", x.waitCandle)
            .putInt("$id.k", x.k)
            .putString("$id.tp", x.tp.toString())
            .putString("$id.sl", x.sl.toString())
            .putInt("$id.hold", x.holdMin)
            .putBoolean("$id.long", x.longOn)
            .putBoolean("$id.short", x.shortOn)
            .putInt("$id.open", x.openMin)
            .putBoolean("$id.trade", x.trade)
            .apply()
    }
}

/**
 * Règle de la barrière, identique pour le direct et pour les backtests.
 *
 * Long (dir = +1) : une bougie fermée à +thr % ou plus, ET le DIF du MACD au-dessus du DEA.
 *  - la bougie arrive la première : on attend le croisement haussier (au plus [waitCross] bougies) ;
 *  - le croisement est déjà fait : on attend la bougie (au plus [waitCandle] bougies après le croisement, 0 = sans limite
 *    tant que le DIF reste au-dessus du DEA).
 * Short (dir = −1) : le miroir (bougie à −thr % ou moins, DIF sous le DEA).
 */
object BarrierLogic {
    val MACDS = arrayOf(intArrayOf(12, 26, 9), intArrayOf(8, 17, 9), intArrayOf(5, 13, 5))
    const val COOLDOWN = 3      // bougies minimales entre deux déclenchements dans le même sens
    const val WARMUP = 35       // bougies nécessaires avant que le MACD soit fiable

    fun macdName(m: Int): String = if (m <= 0) "sans MACD" else MACDS[(m - 1).coerceIn(0, 2)].joinToString("/")

    /** [DIF, DEA] du réglage MACD [macd] (1 à 3) sur les clôtures. */
    fun lines(close: DoubleArray, macd: Int): Array<DoubleArray> {
        val m = MACDS[(macd - 1).coerceIn(0, 2)]
        return Ind.macdLines(close, m[0], m[1], m[2])
    }

    /** Indices des bougies où la barrière se déclenche dans le sens [dir]. [dif] et [dea] sont null pour « sans MACD ». */
    fun fires(
        ret: DoubleArray, dif: DoubleArray?, dea: DoubleArray?,
        thr: Double, waitCross: Int, waitCandle: Int, dir: Int, thrMax: Double = Double.POSITIVE_INFINITY
    ): IntArray {
        var out = IntArray(16)
        var cnt = 0
        var lastCand = -1_000_000
        var lastCross = -1_000_000
        var lastFire = -1_000_000
        for (i in 1 until ret.size) {
            val body = dir * ret[i]
            val candle = body >= thr && body < thrMax
            if (candle) lastCand = i
            var state = true
            var cross = false
            if (dif != null && dea != null) {
                state = dir * (dif[i] - dea[i]) > 0.0
                cross = state && dir * (dif[i - 1] - dea[i - 1]) <= 0.0
                if (cross) lastCross = i
            }
            if (i < WARMUP || i - lastFire < COOLDOWN) continue
            val fire = if (dif == null) {
                candle
            } else {
                (candle && state && (waitCandle == 0 || i - lastCross <= waitCandle)) ||
                    (cross && !candle && i - lastCand <= waitCross)
            }
            if (fire) {
                if (cnt == out.size) out = out.copyOf(cnt * 2)
                out[cnt++] = i
                lastFire = i
                lastCand = -1_000_000
            }
        }
        return out.copyOf(cnt)
    }

    class Verdict(val ret: Double, val dif: Double, val dea: Double, val longFire: Boolean, val shortFire: Boolean, val wait: String)

    /** Ce que le filtre attend maintenant, en clair (affiché dans la ligne du filtre). */
    fun waiting(ret: DoubleArray, dif: DoubleArray?, dea: DoubleArray?, cfg: BarCfg): String {
        val n = ret.size
        val thr = fmtNum(cfg.thr)
        val cap = if (cfg.thrMax < 100.0) " (et < ${fmtNum(cfg.thrMax)} %)" else ""
        if (dif == null || dea == null) return "attente d'une bougie d'au moins ±$thr %$cap"
        val dir = if (dif[n - 1] > dea[n - 1]) 1 else -1
        // bougie d'abord : une bougie qualifiante récente va à l'inverse de l'état actuel du MACD, on attend le croisement
        for (k in 0 until minOf(cfg.waitCross, n - 1)) {
            val body = -dir * ret[n - 1 - k]
            if (body >= cfg.thr && body < cfg.thrMax) {
                val sens = if (dir > 0) "baissier" else "haussier"
                val cross = if (dir > 0) "baissier" else "haussier"
                return "bougie $sens ≥ $thr %$cap vue il y a $k bougie(s) : attente du croisement $cross du MACD"
            }
        }
        return if (dir > 0) "croisement haussier fait : attente d'une bougie ≥ +$thr %$cap"
        else "croisement baissier fait : attente d'une bougie ≤ −$thr %$cap"
    }

    /** Applique la règle aux bougies fermées [cs] et dit si elle se déclenche sur la DERNIÈRE bougie. */
    fun decide(cs: List<Candle>, cfg: BarCfg): Verdict {
        val n = cs.size
        val ret = DoubleArray(n) { (cs[it].close / cs[it].open - 1.0) * 100.0 }
        var dif: DoubleArray? = null
        var dea: DoubleArray? = null
        if (cfg.macd > 0) {
            val l = lines(DoubleArray(n) { cs[it].close }, cfg.macd)
            dif = l[0]
            dea = l[1]
        }
        val fl = fires(ret, dif, dea, cfg.thr, cfg.waitCross, cfg.waitCandle, 1, cfg.thrMax)
        val fs = fires(ret, dif, dea, cfg.thr, cfg.waitCross, cfg.waitCandle, -1, cfg.thrMax)
        return Verdict(
            ret[n - 1], dif?.get(n - 1) ?: Double.NaN, dea?.get(n - 1) ?: Double.NaN,
            fl.isNotEmpty() && fl.last() == n - 1, fs.isNotEmpty() && fs.last() == n - 1,
            waiting(ret, dif, dea, cfg)
        )
    }
}

/**
 * État « ouverte / fermée » de chaque barrière BTC, lu par le scan de volume et par le classement.
 * Une barrière LONG ouverte reste ouverte [BarCfg.openMin] minutes ; un signal contraire la ferme plus tôt.
 * Ces deux stratégies n'achètent qu'en long : une barrière SHORT ouverte ne les autorise pas.
 */
object BarrierGate {
    private class GState(val dir: Int, val until: Long)

    private val state = ConcurrentHashMap<String, GState>()
    private val GATES = listOf("BAR3", "BAR15", "BAR60")

    /** Horloge remplaçable pour les tests. */
    internal var clock: () -> Long = { System.currentTimeMillis() }

    internal fun reset() {
        state.clear()
    }

    fun bit(id: String): Int = when (id) {
        "BAR3" -> 1
        "BAR15" -> 2
        "BAR60" -> 4
        else -> 0
    }

    /** Ouvre la porte [id] dans le sens [dir] et renvoie les autres portes fermées aussitôt parce qu'elles étaient ouvertes dans le sens contraire. */
    fun update(id: String, dir: Int, minutes: Int): List<String> {
        val now = clock()
        state[id] = GState(dir, now + minutes.coerceAtLeast(1) * 60_000L)
        // priorité au sens de la barrière la plus récente : toute barrière encore ouverte dans le sens contraire se ferme tout de suite,
        // sans attendre la fin de sa durée d'ouverture
        val closed = ArrayList<String>()
        for (other in GATES) {
            if (other == id) continue
            val s = state[other] ?: continue
            if (s.dir != dir && now < s.until) {
                state[other] = GState(s.dir, now)
                closed.add(other)
            }
        }
        return closed
    }

    /** Vrai si au moins une des barrières choisies est ouverte dans le sens [dir] (+1 long, −1 short). */
    fun allowsDir(mask: Int, dir: Int): Boolean {
        val now = clock()
        for (id in GATES) {
            if (mask and bit(id) == 0) continue
            val s = state[id] ?: continue
            if (s.dir == dir && now < s.until) return true
        }
        return false
    }

    /** Vrai si au moins une des barrières choisies est ouverte en LONG. */
    fun allows(mask: Int): Boolean = allowsDir(mask, 1)

    fun names(mask: Int): String {
        val out = ArrayList<String>()
        if (mask and 1 != 0) out.add("3 min")
        if (mask and 2 != 0) out.add("15 min")
        if (mask and 4 != 0) out.add("1 h")
        return if (out.isEmpty()) "aucune barrière choisie" else out.joinToString(" / ")
    }

    fun describe(id: String): String {
        val s = state[id] ?: return "fermée"
        val now = clock()
        if (now >= s.until) return "fermée"
        val sens = if (s.dir > 0) "LONG" else "SHORT"
        val end = String.format(Locale.US, "%tH:%<tM", s.until)
        return if (s.dir > 0) "ouverte ($sens) jusqu'à $end" else "signal $sens jusqu'à $end : fermée pour le scan et le classement"
    }
}

/**
 * Chef d'orchestre : quand il est actif, aucune entrée ne se fait si une barrière BTC choisie n'est pas ouverte dans le sens de l'entrée
 * (LONG pour un achat, SHORT pour une vente à découvert). Seul le mode jeton seul (TOK3, TOK15, TOK60) reste indépendant de Bitcoin.
 * Les sorties (TP, SL, durée, arrêt d'urgence) ne sont jamais bloquées.
 */
object Conductor {
    fun allows(tc: TradeConfig, side: String, strategy: String): Boolean {
        if (!tc.condOn || strategy.startsWith("TOK")) return true
        return BarrierGate.allowsDir(tc.condMask, if (side == "SHORT") -1 else 1)
    }

    fun why(tc: TradeConfig, side: String): String =
        "Chef d'orchestre : aucune barrière BTC (${BarrierGate.names(tc.condMask)}) ouverte en $side"
}

/** Surveille la clôture de chaque bougie et ouvre les positions (par Trader, mêmes protections que les autres stratégies). */
object BarrierEngine {
    val status = MutableStateFlow<Map<String, String>>(emptyMap())

    private val lastKey = ConcurrentHashMap<String, Long>()
    private val running = ConcurrentHashMap<String, Boolean>()
    private val lastEntry = ConcurrentHashMap<String, Long>()

    fun anyOn(c: Context): Boolean = BarPrefs.IDS.any { BarPrefs.load(c, it).on }

    private fun setStatus(id: String, s: String) {
        status.value = status.value + (id to s)
    }

    private fun pct(v: Double): String = String.format(Locale.US, "%+.2f%%", v)

    /** Appelé chaque seconde (flux en direct) et à chaque cycle du service ; ne fait quelque chose qu'à la clôture d'une bougie. */
    fun tick(c: Context) {
        for (id in BarPrefs.IDS) {
            val cfg = BarPrefs.load(c, id)
            if (!cfg.on) continue
            val tc = TradePrefs.load(c)
            if (!tc.enabled) {
                setStatus(id, "Trading désactivé (interrupteur général)")
                continue
            }
            val ms = VolumeService.intervalMs(BarPrefs.tf(id))
            val now = System.currentTimeMillis()
            val closedOpen = (now / ms) * ms - ms
            val closeAt = closedOpen + ms
            if (lastKey[id] == closedOpen || now < closeAt + 3_000L) continue
            lastKey[id] = closedOpen
            if (now > closeAt + 150_000L) continue          // bougie trop ancienne (application restée en veille)
            if (running.putIfAbsent(id, true) != null) continue
            Thread {
                try {
                    if (BarPrefs.isToken(id)) runTokens(c, id, cfg, tc, closedOpen) else runBtc(c, id, cfg, tc, closedOpen)
                } catch (e: Exception) {
                    setStatus(id, "Erreur : ${e.message}")
                    DebugLog.log("ERREUR", "$id : ${e.message}")
                } finally {
                    running.remove(id)
                }
            }.start()
        }
    }

    private fun held(env: String): Set<String> =
        Positions.items.value.filter { it.mode == env && it.status == "OPEN" }.map { it.symbol }.toSet()

    // ---------------------------------------------------------------- barrière BTC

    private fun runBtc(c: Context, id: String, cfg: BarCfg, tc: TradeConfig, closedOpen: Long) {
        val tf = BarPrefs.tf(id)
        val cs = Binance.candles("BTCUSDT", tf, 160).filter { it.time <= closedOpen }
        if (cs.size < 60 || cs.last().time != closedOpen) {
            setStatus(id, "Bougie BTC incomplète, nouvel essai à la prochaine clôture")
            return
        }
        val v = BarrierLogic.decide(cs, cfg)
        val macdTxt = if (cfg.macd == 0) "sans MACD" else if (v.dif > v.dea) "DIF au-dessus du DEA" else "DIF sous le DEA"
        val stamp = String.format(Locale.US, "%tH:%<tM", closedOpen + VolumeService.intervalMs(tf))
        val dir = if (v.longFire) 1 else if (v.shortFire) -1 else 0
        if (dir == 0) {
            setStatus(id, "Bougie BTC de $stamp : ${pct(v.ret)} · $macdTxt · filtre fermé · ${v.wait}")
            if (abs(v.ret) >= cfg.thr) {
                DebugLog.log("BARRIERE", "$id bougie BTC ${pct(v.ret)} ≥ seuil ${cfg.thr}% mais en attente du MACD ($macdTxt)")
            }
            return
        }
        val side = if (dir > 0) "LONG" else "SHORT"
        val closedOthers = BarrierGate.update(id, dir, cfg.openMin)
        if (closedOthers.isNotEmpty()) {
            DebugLog.log("BARRIERE", "$id ouvre le sens $side : priorité au nouveau sens, ${closedOthers.joinToString()} fermée(s) avant la fin de leur durée")
        }
        DebugLog.log("BARRIERE", "$id DÉCLENCHEMENT $side bougie BTC ${pct(v.ret)} DIF=${DebugLog.f(v.dif, 2)} DEA=${DebugLog.f(v.dea, 2)}")
        setStatus(id, "Filtre ouvert ($side) à $stamp : bougie BTC ${pct(v.ret)}")
        notePositions(id, tc, side)
        if (!cfg.trade) {
            DebugLog.log("BARRIERE", "$id filtre $side ouvert ${cfg.openMin} min pour les stratégies (aucune position d'essai)")
            return
        }
        val allowed = if (dir > 0) cfg.longOn else (cfg.shortOn && tc.env == "FTEST")
        if (!allowed) {
            DebugLog.log("BARRIERE", "$id sens $side désactivé ou hors mode Futures : signal noté, aucune position ouverte")
            return
        }
        val minutes = (VolumeService.intervalMs(tf) / 60_000L).toInt()
        pickAndBuy(c, id, cfg, tc, dir, minutes)
    }

    /** Un signal contraire à une position déjà ouverte par cette barrière est noté, sans rien fermer. */
    private fun notePositions(id: String, tc: TradeConfig, side: String) {
        val opposite = Positions.items.value.filter {
            it.status == "OPEN" && it.mode == tc.env && it.strategy == id && it.side != side
        }
        if (opposite.isNotEmpty()) {
            DebugLog.log(
                "BARRIERE",
                "$id signal inverse $side noté : ${opposite.size} position(s) de sens contraire restent ouvertes (sorties TP / SL / durée)"
            )
        }
    }

    private fun pickAndBuy(c: Context, id: String, cfg: BarCfg, tc: TradeConfig, dir: Int, minutes: Int) {
        Positions.load(c)
        var vars = RankEngine.varsOver(minutes)
        var origin = "mouvement sur $minutes min"
        val rows = RankEngine.latest.associateBy { it.symbol }
        if (vars.isEmpty()) {
            vars = rows.mapValues { it.value.varPct }
            origin = "variation 24 h (historique du flux insuffisant)"
        }
        val cd = Prefs.load(c).cooldownMin * 60_000L
        val now = System.currentTimeMillis()
        val heldNow = held(tc.env)
        val picks = vars.entries
            .filter { dir * it.value > 0.0 && it.key in rows && it.key !in heldNow && now - (lastEntry[it.key] ?: 0L) >= cd }
            .sortedByDescending { dir * it.value }
            .take(cfg.k.coerceAtLeast(1))
        DebugLog.log("BARRIERE", "$id jetons les plus actifs ($origin) : " + picks.joinToString { "${it.key} ${pct(it.value)}" })
        val side = if (dir > 0) "LONG" else "SHORT"
        var last = ""
        for (e in picks) {
            val r = rows[e.key] ?: continue
            lastEntry[e.key] = now
            val res = Trader.buy(c, e.key, id, Signal(r.price, 0.0, e.value, 0.0, r.varPct), id, cfg.tp, cfg.sl, side)
            DebugLog.log("BARRIERE", "$id $side ${e.key} : ${res.message}")
            last = res.message
            if (res.blocked) break
        }
        if (picks.isEmpty()) last = "aucun jeton dans le même sens"
        setStatus(id, (status.value[id] ?: "") + " · " + last)
    }

    // ---------------------------------------------------------------- mode jeton seul

    private class TokHit(val base: String, val dir: Int, val ret: Double, val price: Double, val chg24: Double)

    private fun runTokens(c: Context, id: String, cfg: BarCfg, tc: TradeConfig, closedOpen: Long) {
        val tf = BarPrefs.tf(id)
        val barMs = VolumeService.intervalMs(tf)
        val minutes = (barMs / 60_000L).toInt()
        val tfName = BarPrefs.tfLabel(id)
        val vars = RankEngine.varsOver(minutes)
        if (vars.isEmpty()) {
            setStatus(id, "Chauffe du flux : en attente de $tfName d'historique")
            return
        }
        val rows = RankEngine.latest.associateBy { it.symbol }
        val cands = vars.entries
            .filter { it.key in rows && abs(it.value) >= cfg.thr * 0.4 }
            .sortedByDescending { abs(it.value) }
            .take(25)
            .map { it.key }
        val pool = Executors.newFixedThreadPool(6)
        val hits = try {
            cands.map { b ->
                pool.submit(Callable<TokHit?> {
                    try {
                        val cs = Binance.candles(b + "USDT", tf, 120).filter { it.time <= closedOpen }
                        if (cs.size < 60 || cs.last().time != closedOpen) {
                            null
                        } else {
                            val v = BarrierLogic.decide(cs, cfg)
                            val r = rows[b]
                            val dir = if (v.longFire) 1 else if (v.shortFire) -1 else 0
                            if (dir == 0 || r == null) null else TokHit(b, dir, v.ret, r.price, r.varPct)
                        }
                    } catch (e: Exception) { DebugLog.warn("Barrier:442", e);
                        null
                    }
                })
            }.mapNotNull { it.get() }
        } finally {
            pool.shutdownNow()
        }
        Positions.load(c)
        val heldNow = held(tc.env).toMutableSet()
        val cd = Prefs.load(c).cooldownMin * 60_000L
        val now = System.currentTimeMillis()
        var opened = 0
        var last = ""
        for (h in hits.sortedByDescending { abs(it.ret) }) {
            val side = if (h.dir > 0) "LONG" else "SHORT"
            DebugLog.log("BARRIERE", "$id DÉCLENCHEMENT $side ${h.base} bougie $tfName ${pct(h.ret)}")
            val allowed = if (h.dir > 0) cfg.longOn else (cfg.shortOn && tc.env == "FTEST")
            if (!allowed || h.base in heldNow || opened >= cfg.k.coerceAtLeast(1)) continue
            if (now - (lastEntry[h.base] ?: 0L) < cd) continue
            lastEntry[h.base] = now
            val res = Trader.buy(c, h.base, id, Signal(h.price, 0.0, h.ret, 0.0, h.chg24), id, cfg.tp, cfg.sl, side)
            DebugLog.log("BARRIERE", "$id $side ${h.base} : ${res.message}")
            last = res.message
            heldNow.add(h.base)
            opened++
            if (res.blocked) break
        }
        val stamp = String.format(Locale.US, "%tH:%<tM", closedOpen + barMs)
        setStatus(id, "Bougie de $stamp : ${cands.size} jeton(s) analysé(s), ${hits.size} déclenchement(s), $opened entrée(s)" + if (last.isNotEmpty()) " · $last" else "")
    }
}
