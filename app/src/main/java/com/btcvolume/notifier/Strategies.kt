package com.btcvolume.notifier

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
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
    val rankGateMask: Int = 7            // 1 = 3 min, 2 = 15 min, 4 = 1 h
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
            rankGateMask = p.getInt("rankGateMask", x.rankGateMask)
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
        // sorties : le rang se dégrade, ou durée maximale atteinte
        for (p in Positions.items.value.filter { it.status == "OPEN" && it.strategy == "RANK" && it.mode == tc.env }) {
            val rk = RankEngine.rankOf(p.symbol) ?: 9999
            val best = min(bestRank[p.id] ?: rk, rk)
            bestRank[p.id] = best
            val heldMin = (now - p.openTime) / 60_000L
            val why = when {
                rk > sc.rankExitBelow -> "RANG"
                rk - best >= sc.rankExitDrop -> "RANG"
                heldMin >= sc.rankMaxHoldMin -> "DUREE"
                else -> null
            }
            if (why != null) {
                val cr = Trader.closeNow(c, p.id, why)
                DebugLog.log("STRAT", "RANK sortie ${p.symbol} raison=$why rang=$rk meilleur=$best détention=${heldMin}min → ${cr.message}")
                bestRank.remove(p.id)
            }
        }
        val warm = RankEngine.warmMin.value
        if (warm < sc.rankWindowMin) {
            rankStatus.value = "Chauffe du classement : $warm / ${sc.rankWindowMin} min d'historique"
            return
        }
        if (cfg.btcFilter && ScanState.btcBlocked.value) {
            rankStatus.value = "En pause : état de Bitcoin défavorable"
            return
        }
        if (sc.rankGateOn && !BarrierGate.allows(sc.rankGateMask)) {
            rankStatus.value = "En attente d'une barrière ouverte : " + BarrierGate.names(sc.rankGateMask)
            return
        }
        var msg: String? = null
        val held = heldSymbols(tc.env)
        for (r in rows.take(sc.rankTopN)) {
            if (r.symbol in held) continue
            if (now - (lastEntry[r.symbol] ?: 0L) < cfg.cooldownMin * 60_000L) continue
            val gain = RankEngine.rankDelta(r.symbol, sc.rankWindowMin) ?: continue
            if (gain < sc.rankGain) continue
            if (r.varPct < sc.rankVarMin || r.varPct > sc.rankVarMax) continue
            lastEntry[r.symbol] = now
            DebugLog.log("STRAT", "RANK entrée ${r.symbol} rang=${r.rank} gain=$gain/${sc.rankWindowMin}min var24h=${DebugLog.f(r.varPct)}% prix=${r.price}")
            val res = Trader.buy(c, r.symbol, "RANK", Signal(r.price, 0.0, r.varPct, 0.0, r.varPct), "RANK", sc.rankTp, sc.rankSl)
            DebugLog.log("STRAT", "RANK résultat ${r.symbol} : ${res.message}")
            msg = res.message
            if (res.blocked) break
        }
        val openN = Positions.items.value.count { it.status == "OPEN" && it.strategy == "RANK" && it.mode == tc.env }
        rankStatus.value = msg ?: "Actif · ${rows.size} jetons classés · $openN position(s) ouverte(s)"
    }
}
