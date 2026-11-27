package com.btcvolume.notifier

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

data class StratConfig(
    // 1 : montée dans le classement
    val rankOn: Boolean = false,
    val rankTopN: Int = 10,
    val rankGain: Int = 5,
    val rankWindowMin: Int = 15,
    val rankVarMin: Double = 2.0,
    val rankVarMax: Double = 25.0,
    val rankExitBelow: Int = 30,
    val rankExitDrop: Int = 8,
    val rankMaxHoldMin: Int = 360,
    val rankTp: Double = 15.0,
    val rankSl: Double = 3.0,
    val rankGateOn: Boolean = false,     // n'entre que sous une barrière ouverte
    val rankGateMask: Int = 7,           // 1 = 3 min, 2 = 15 min, 4 = 1 h
    // LONG : on exclut le haut du classement (jetons excités) et on retient les plus actifs à la hausse
    val rankTopZone: Int = 10,           // rangs 1 à N exclus
    val rankWatchMax: Int = 60,          // rang maximal surveillé
    val rankActiveN: Int = 3,            // nombre de jetons les plus actifs retenus à chaque passage
    val rankMoveMin: Double = 0.3,       // hausse minimale sur 5 minutes (%)
    // SHORT : on surveille le haut du classement et on retient les plus actifs à la baisse
    val rankShortOn: Boolean = false,
    val rankShortZone: Int = 10,         // rangs 1 à N surveillés
    val rankShortVarMin: Double = 5.0,   // variation 24 h minimale (jeton excité)
    val rankShortMove: Double = 0.3,     // baisse minimale sur 5 minutes (%)
    val rankShortN: Int = 3,
    val rankShortLost: Int = 0,          // places perdues au minimum
    val rankShortExitBelow: Int = 40,    // sortie quand le rang dépasse (la chute est faite)
    val rankShortExitRebound: Int = 8,   // sortie quand le jeton remonte de N places depuis son pire rang
    val rankShortTp: Double = 6.0,
    val rankShortSl: Double = 3.0,
    val rankShortHoldMin: Int = 240
)

object StratPrefs {
    private fun sp(c: Context): SharedPreferences = c.getSharedPreferences("strat", Context.MODE_PRIVATE)
    private fun SharedPreferences.d(k: String, def: Double): Double = getString(k, null)?.toDoubleOrNull() ?: def

    fun load(c: Context): StratConfig {
        val p = sp(c)
        val x = StratConfig()
        return StratConfig(
            rankOn = p.getBoolean("rankOn", x.rankOn),
            rankTopN = p.getInt("rankTopN", x.rankTopN),
            rankGain = p.getInt("rankGain", x.rankGain),
            rankWindowMin = p.getInt("rankWindowMin", x.rankWindowMin),
            rankVarMin = p.d("rankVarMin", x.rankVarMin),
            rankVarMax = p.d("rankVarMax", x.rankVarMax),
            rankExitBelow = p.getInt("rankExitBelow", x.rankExitBelow),
            rankExitDrop = p.getInt("rankExitDrop", x.rankExitDrop),
            rankMaxHoldMin = p.getInt("rankMaxHoldMin", x.rankMaxHoldMin),
            rankTp = p.d("rankTp", x.rankTp),
            rankSl = p.d("rankSl", x.rankSl),
            rankGateOn = p.getBoolean("rankGateOn", x.rankGateOn),
            rankGateMask = p.getInt("rankGateMask", x.rankGateMask),
            rankTopZone = p.getInt("rankTopZone", x.rankTopZone),
            rankWatchMax = p.getInt("rankWatchMax", x.rankWatchMax),
            rankActiveN = p.getInt("rankActiveN", x.rankActiveN),
            rankMoveMin = p.d("rankMoveMin", x.rankMoveMin),
            rankShortOn = p.getBoolean("rankShortOn", x.rankShortOn),
            rankShortZone = p.getInt("rankShortZone", x.rankShortZone),
            rankShortVarMin = p.d("rankShortVarMin", x.rankShortVarMin),
            rankShortMove = p.d("rankShortMove", x.rankShortMove),
            rankShortN = p.getInt("rankShortN", x.rankShortN),
            rankShortLost = p.getInt("rankShortLost", x.rankShortLost),
            rankShortExitBelow = p.getInt("rankShortExitBelow", x.rankShortExitBelow),
            rankShortExitRebound = p.getInt("rankShortExitRebound", x.rankShortExitRebound),
            rankShortTp = p.d("rankShortTp", x.rankShortTp),
            rankShortSl = p.d("rankShortSl", x.rankShortSl),
            rankShortHoldMin = p.getInt("rankShortHoldMin", x.rankShortHoldMin)
        )
    }

    fun save(c: Context, s: StratConfig) {
        sp(c).edit()
            .putBoolean("rankOn", s.rankOn).putInt("rankTopN", s.rankTopN).putInt("rankGain", s.rankGain)
            .putInt("rankWindowMin", s.rankWindowMin).putString("rankVarMin", s.rankVarMin.toString())
            .putString("rankVarMax", s.rankVarMax.toString()).putInt("rankExitBelow", s.rankExitBelow)
            .putInt("rankExitDrop", s.rankExitDrop).putInt("rankMaxHoldMin", s.rankMaxHoldMin)
            .putString("rankTp", s.rankTp.toString()).putString("rankSl", s.rankSl.toString())
            .putBoolean("rankGateOn", s.rankGateOn).putInt("rankGateMask", s.rankGateMask)
            .putInt("rankTopZone", s.rankTopZone).putInt("rankWatchMax", s.rankWatchMax).putInt("rankActiveN", s.rankActiveN)
            .putString("rankMoveMin", s.rankMoveMin.toString())
            .putBoolean("rankShortOn", s.rankShortOn).putInt("rankShortZone", s.rankShortZone)
            .putString("rankShortVarMin", s.rankShortVarMin.toString()).putString("rankShortMove", s.rankShortMove.toString())
            .putInt("rankShortN", s.rankShortN).putInt("rankShortLost", s.rankShortLost)
            .putInt("rankShortExitBelow", s.rankShortExitBelow).putInt("rankShortExitRebound", s.rankShortExitRebound)
            .putString("rankShortTp", s.rankShortTp.toString()).putString("rankShortSl", s.rankShortSl.toString())
            .putInt("rankShortHoldMin", s.rankShortHoldMin)
            .apply()
    }
}

/** Indicateurs techniques classiques. */
object Ind {
    fun ema(x: DoubleArray, p: Int): DoubleArray {
        val out = DoubleArray(x.size)
        if (x.isEmpty()) return out
        val k = 2.0 / (p + 1)
        out[0] = x[0]
        for (i in 1 until x.size) out[i] = x[i] * k + out[i - 1] * (1 - k)
        return out
    }

    /** RSI de Wilder. Les premières valeurs (avant la période) valent NaN. */
    fun rsi(x: DoubleArray, p: Int = 14): DoubleArray {
        val out = DoubleArray(x.size) { Double.NaN }
        if (x.size <= p) return out
        var g = 0.0
        var l = 0.0
        for (i in 1..p) {
            val d = x[i] - x[i - 1]
            if (d > 0) g += d else l -= d
        }
        var ag = g / p
        var al = l / p
        out[p] = if (al == 0.0) 100.0 else 100.0 - 100.0 / (1.0 + ag / al)
        for (i in p + 1 until x.size) {
            val d = x[i] - x[i - 1]
            val gg = if (d > 0) d else 0.0
            val ll = if (d < 0) -d else 0.0
            ag = (ag * (p - 1) + gg) / p
            al = (al * (p - 1) + ll) / p
            out[i] = if (al == 0.0) 100.0 else 100.0 - 100.0 / (1.0 + ag / al)
        }
        return out
    }

    /** Lignes du MACD : DIF = EMA rapide − EMA lente, DEA = EMA du DIF. */
    fun macdLines(x: DoubleArray, f: Int, sl: Int, sg: Int): Array<DoubleArray> {
        val ef = ema(x, f)
        val es = ema(x, sl)
        val dif = DoubleArray(x.size) { ef[it] - es[it] }
        return arrayOf(dif, ema(dif, sg))
    }

    /** Histogramme MACD = ligne MACD − ligne de signal (12, 26, 9 par défaut). */
    fun macdHist(x: DoubleArray, f: Int = 12, s: Int = 26, sg: Int = 9): DoubleArray {
        val ef = ema(x, f)
        val es = ema(x, s)
        val macd = DoubleArray(x.size) { ef[it] - es[it] }
        val sig = ema(macd, sg)
        return DoubleArray(x.size) { macd[it] - sig[it] }
    }
}

/** Exécute la stratégie de classement (les barrières BTC sont dans BarrierEngine). Les ordres passent par Trader (mêmes protections, mêmes modes). */
object StrategyRunner {
    val rankStatus = MutableStateFlow("")

    private val busy = AtomicBoolean(false)
    private val exec = Executors.newSingleThreadExecutor()
    private val lastEntry = HashMap<String, Long>()
    private val bestRank = HashMap<Long, Int>()

    /** Appelé chaque seconde par le flux en direct. */
    fun tick(c: Context) {
        try {
            BarrierEngine.tick(c)
        } catch (e: Exception) {
            DebugLog.log("ERREUR", "barrières : ${e.message}")
        }
        if (!busy.compareAndSet(false, true)) return
        exec.execute {
            try {
                step(c)
            } catch (e: Exception) {
                DebugLog.log("ERREUR", "stratégies : ${e.message}")
                rankStatus.value = "Erreur : ${e.message}"
            } finally {
                busy.set(false)
            }
        }
    }

    /** Appelé régulièrement par le service : maintient le flux ouvert et surveille les barrières BTC. */
    fun manage(c: Context) {
        val sc = StratPrefs.load(c)
        val tc = TradePrefs.load(c)
        val cfg = Prefs.load(c)
        val need = (sc.rankOn && tc.enabled) || cfg.detOn || cfg.labOn || BarrierEngine.anyOn(c)
        if (need) LiveFeed.acquire(c, "strategies") else LiveFeed.release("strategies")
        scanExits(c, tc)
        try {
            FuturesTrader.monitor(c)
        } catch (e: Exception) {
            DebugLog.log("ERREUR", "surveillance Futures : ${e.message}")
        }
        BarrierEngine.tick(c)
    }

    /** Durée maximale des positions ouvertes par le scan automatique (étiquette SCAN). */
    private fun scanExits(c: Context, tc: TradeConfig) {
        val now = System.currentTimeMillis()
        for (p in Positions.items.value) {
            if (p.status != "OPEN" || p.mode != tc.env) continue
            val holdMin = when {
                p.strategy == "SCAN" -> tc.holdMin
                p.strategy.startsWith("LAB:") -> p.strategy.removePrefix("LAB:").toIntOrNull() ?: 0
                p.strategy in BarPrefs.IDS -> BarPrefs.load(c, p.strategy).holdMin
                else -> 0
            }
            if (holdMin > 0 && (now - p.openTime) / 60_000L >= holdMin) {
                val cr = Trader.closeNow(c, p.id, "DUREE")
                DebugLog.log("STRAT", "${p.strategy} sortie ${p.symbol} durée de $holdMin min atteinte → ${cr.message}")
            }
        }
    }

    private fun step(c: Context) {
        val sc = StratPrefs.load(c)
        if (!sc.rankOn) return
        val tc = TradePrefs.load(c)
        if (!tc.enabled) {
            rankStatus.value = "Trading désactivé (interrupteur général)"
            return
        }
        val cfg = Prefs.load(c)
        Positions.load(c)
        rankStep(c, sc, tc, cfg)
    }

    private fun heldSymbols(env: String): Set<String> =
        Positions.items.value.filter { it.mode == env && it.status == "OPEN" }.map { it.symbol }.toSet()

    // ---------------------------------------------------------------- 1 : classement

    private fun rankStep(c: Context, sc: StratConfig, tc: TradeConfig, cfg: Config) {
        val rows = RankEngine.latest
        val now = System.currentTimeMillis()
        if (rows.isEmpty()) {
            rankStatus.value = "En attente du flux de prix…"
            return
        }
        // sorties : le rang se dégrade (long) ou la chute est faite / le jeton remonte (short), ou durée maximale atteinte
        for (p in Positions.items.value.filter { it.status == "OPEN" && it.strategy == "RANK" && it.mode == tc.env }) {
            val rk = RankEngine.rankOf(p.symbol) ?: 9999
            val short = p.side == "SHORT"
            val ext = if (short) max(bestRank[p.id] ?: rk, rk) else min(bestRank[p.id] ?: rk, rk)   // meilleur rang (long) ou pire rang (short)
            bestRank[p.id] = ext
            val heldMin = (now - p.openTime) / 60_000L
            val why = if (!short) {
                when {
                    rk > sc.rankExitBelow -> "RANG"
                    rk - ext >= sc.rankExitDrop -> "RANG"
                    heldMin >= sc.rankMaxHoldMin -> "DUREE"
                    else -> null
                }
            } else {
                when {
                    rk > sc.rankShortExitBelow -> "RANG"
                    ext - rk >= sc.rankShortExitRebound -> "RANG"
                    heldMin >= sc.rankShortHoldMin -> "DUREE"
                    else -> null
                }
            }
            if (why != null) {
                val cr = Trader.closeNow(c, p.id, why)
                DebugLog.log("STRAT", "RANK sortie ${p.side} ${p.symbol} raison=$why rang=$rk extrême=$ext détention=${heldMin}min → ${cr.message}")
                bestRank.remove(p.id)
            }
        }
        val warm = RankEngine.warmMin.value
        if (warm < sc.rankWindowMin) {
            rankStatus.value = "Chauffe du classement : $warm / ${sc.rankWindowMin} min d'historique"
            return
        }
        val btcOk = !(cfg.btcFilter && ScanState.btcBlocked.value)
        val longOk = btcOk && (!sc.rankGateOn || BarrierGate.allowsDir(sc.rankGateMask, 1)) && Conductor.allows(tc, "LONG", "RANK")
        val shortOk = sc.rankShortOn && (!sc.rankGateOn || BarrierGate.allowsDir(sc.rankGateMask, -1)) && Conductor.allows(tc, "SHORT", "RANK")
        if (!longOk && !shortOk) {
            val why = when {
                !btcOk && !sc.rankShortOn -> "état de Bitcoin défavorable"
                tc.condOn -> "chef d'orchestre, barrière " + BarrierGate.names(tc.condMask) + " fermée"
                sc.rankGateOn -> "barrière " + BarrierGate.names(sc.rankGateMask) + " fermée"
                else -> "aucun sens autorisé"
            }
            rankStatus.value = "En pause : $why"
            return
        }
        var msg: String? = null
        val held = heldSymbols(tc.env)
        val cd = cfg.cooldownMin * 60_000L
        if (longOk) {
            // LONG : on laisse de côté le haut du classement (excité, il se prépare à la baisse) et on suit les jetons qui montent
            // depuis le bas ; parmi eux on ne garde que les plus actifs à la hausse.
            val cands = ArrayList<Triple<RankRow, Int, Double>>()
            for (r in rows) {
                if (r.rank <= sc.rankTopZone || r.rank > sc.rankWatchMax) continue
                if (r.symbol in held || now - (lastEntry[r.symbol] ?: 0L) < cd) continue
                val gain = RankEngine.rankDelta(r.symbol, sc.rankWindowMin) ?: continue
                if (gain < sc.rankGain) continue
                if (r.varPct < sc.rankVarMin || r.varPct > sc.rankVarMax) continue
                if (r.v5.isNaN() || r.v5 < sc.rankMoveMin) continue
                cands.add(Triple(r, gain, r.v5))
            }
            for ((r, gain, mv) in cands.sortedByDescending { it.third }.take(sc.rankActiveN.coerceAtLeast(1))) {
                lastEntry[r.symbol] = now
                DebugLog.log("STRAT", "RANK entrée LONG ${r.symbol} rang=${r.rank} gain=$gain/${sc.rankWindowMin}min hausse5min=${DebugLog.f(mv)}% var24h=${DebugLog.f(r.varPct)}% prix=${r.price}")
                val res = Trader.buy(c, r.symbol, "RANK", Signal(r.price, 0.0, mv, 0.0, r.varPct), "RANK", sc.rankTp, sc.rankSl, "LONG")
                DebugLog.log("STRAT", "RANK résultat LONG ${r.symbol} : ${res.message}")
                msg = res.message
                if (res.blocked) break
            }
        }
        if (shortOk) {
            // SHORT : on surveille les jetons du haut du classement (excités) qui commencent à chuter ; on ne garde que les plus actifs à la baisse.
            val cands = ArrayList<Triple<RankRow, Int, Double>>()
            for (r in rows) {
                if (r.rank > sc.rankShortZone) break
                if (r.symbol in held || now - (lastEntry[r.symbol] ?: 0L) < cd) continue
                val gain = RankEngine.rankDelta(r.symbol, sc.rankWindowMin) ?: continue
                if (-gain < sc.rankShortLost) continue
                if (r.varPct < sc.rankShortVarMin) continue
                if (r.v5.isNaN() || r.v5 > -sc.rankShortMove) continue
                cands.add(Triple(r, gain, r.v5))
            }
            for ((r, gain, mv) in cands.sortedBy { it.third }.take(sc.rankShortN.coerceAtLeast(1))) {
                lastEntry[r.symbol] = now
                DebugLog.log("STRAT", "RANK entrée SHORT ${r.symbol} rang=${r.rank} places=$gain/${sc.rankWindowMin}min baisse5min=${DebugLog.f(mv)}% var24h=${DebugLog.f(r.varPct)}% prix=${r.price}")
                val res = Trader.buy(c, r.symbol, "RANK", Signal(r.price, 0.0, mv, 0.0, r.varPct), "RANK", sc.rankShortTp, sc.rankShortSl, "SHORT")
                DebugLog.log("STRAT", "RANK résultat SHORT ${r.symbol} : ${res.message}")
                msg = res.message
                if (res.blocked) break
            }
        }
        val openN = Positions.items.value.count { it.status == "OPEN" && it.strategy == "RANK" && it.mode == tc.env }
        rankStatus.value = msg ?: "Actif · ${rows.size} jetons classés · $openN position(s) ouverte(s)"
    }
}
