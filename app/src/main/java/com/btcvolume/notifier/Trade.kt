package com.btcvolume.notifier

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

data class TradeConfig(
    val env: String = "SIM",             // SIM / TESTNET / REAL
    val enabled: Boolean = false,        // interrupteur général (désactivé par défaut)
    val trigger: String = "MANUAL",      // MANUAL / SEMI / AUTO
    val amountUsdt: Double = 15.0,
    val tpPct: Double = 3.0,
    val slPct: Double = 1.5,             // obligatoire
    val maxPositions: Int = 3,
    val dailyLossLimit: Double = 20.0,   // USDT, obligatoire (> 0)
    val autoMinRatio: Double = 5.0,
    val buyOnlyUp: Boolean = true,
    val realAutoOk: Boolean = false,
    val simSlippagePct: Double = 0.3,    // glissement simulé fixe (mode « Fixe »)
    val costMode: String = "TIER",       // TIER = coût estimé par jeton, FIXED = glissement fixe
    val maxEntriesPerScan: Int = 2,      // plafond d'achats automatiques par scan (évite les rafales corrélées)
    val holdMin: Int = 0,                // durée maximale des achats du scan, en minutes (0 = aucune)
    val leverage: Int = 3,               // levier (Futures Testnet)
    val tiersOn: Boolean = false,        // paliers TP1 / TP2 / TP3 (simulation et Futures Testnet)
    val tp1Pct: Double = 1.5,
    val tp2Pct: Double = 3.0,
    val tp3Pct: Double = 5.0,
    val f1: Double = 0.4,                // part vendue au TP1
    val f2: Double = 0.3,                // part vendue au TP2 (le TP3 prend le reste)
    val beAfterTp1: Boolean = true,      // stop au prix d'entrée après TP1
    val scanOn: Boolean = true,          // marche / arrêt du scan de volume (achats des alertes)
    val scanGateOn: Boolean = false,     // le scan n'achète que sous une barrière ouverte
    val scanGateMask: Int = 7,           // barrières retenues : 1 = 3 min, 2 = 15 min, 4 = 1 h
    val condOn: Boolean = false,         // chef d'orchestre : aucune entrée hors flux BTC ouvert (sauf mode jeton seul)
    val condMask: Int = 7,               // barrières du chef d'orchestre : 1 = 3 min, 2 = 15 min, 4 = 1 h
    val lastSpotEnv: String = "SIM",      // dernier environnement spot, pour revenir du Futures
    val buyCooldownMin: Int = 30         // cooldown après achat d'un jeton, en minutes (0 = aucun)
)

private fun SharedPreferences.dbl(key: String, def: Double): Double =
    getString(key, null)?.toDoubleOrNull() ?: def

object TradePrefs {
    private fun sp(c: Context): SharedPreferences =
        c.getSharedPreferences("trade", Context.MODE_PRIVATE)

    fun load(c: Context): TradeConfig {
        val p = sp(c)
        val d = TradeConfig()
        return TradeConfig(
            env = p.getString("env", d.env) ?: d.env,
            enabled = p.getBoolean("enabled", d.enabled),
            trigger = p.getString("trigger", d.trigger) ?: d.trigger,
            amountUsdt = p.dbl("amountUsdt", d.amountUsdt),
            tpPct = p.dbl("tpPct", d.tpPct),
            slPct = p.dbl("slPct", d.slPct),
            maxPositions = p.getInt("maxPositions", d.maxPositions),
            dailyLossLimit = p.dbl("dailyLossLimit", d.dailyLossLimit),
            autoMinRatio = p.dbl("autoMinRatio", d.autoMinRatio),
            buyOnlyUp = p.getBoolean("buyOnlyUp", d.buyOnlyUp),
            realAutoOk = p.getBoolean("realAutoOk", d.realAutoOk),
            simSlippagePct = p.dbl("simSlippagePct", d.simSlippagePct),
            costMode = p.getString("costMode", d.costMode) ?: d.costMode,
            maxEntriesPerScan = p.getInt("maxEntriesPerScan", d.maxEntriesPerScan),
            holdMin = p.getInt("holdMin", d.holdMin),
            leverage = p.getInt("leverage", d.leverage),
            tiersOn = p.getBoolean("tiersOn", d.tiersOn),
            tp1Pct = p.dbl("tp1Pct", d.tp1Pct),
            tp2Pct = p.dbl("tp2Pct", d.tp2Pct),
            tp3Pct = p.dbl("tp3Pct", d.tp3Pct),
            f1 = p.dbl("f1", d.f1),
            f2 = p.dbl("f2", d.f2),
            beAfterTp1 = p.getBoolean("beAfterTp1", d.beAfterTp1),
            scanOn = p.getBoolean("scanOn", d.scanOn),
            scanGateOn = p.getBoolean("scanGateOn", d.scanGateOn),
            scanGateMask = p.getInt("scanGateMask", d.scanGateMask),
            condOn = p.getBoolean("condOn", d.condOn),
            condMask = p.getInt("condMask", d.condMask),
            lastSpotEnv = p.getString("lastSpotEnv", d.lastSpotEnv) ?: d.lastSpotEnv,
            buyCooldownMin = p.getInt("buyCooldownMin", d.buyCooldownMin)
        )
    }

    fun save(c: Context, t: TradeConfig) {
        sp(c).edit()
            .putString("env", t.env)
            .putBoolean("enabled", t.enabled)
            .putString("trigger", t.trigger)
            .putString("amountUsdt", t.amountUsdt.toString())
            .putString("tpPct", t.tpPct.toString())
            .putString("slPct", t.slPct.toString())
            .putInt("maxPositions", t.maxPositions)
            .putString("dailyLossLimit", t.dailyLossLimit.toString())
            .putString("autoMinRatio", t.autoMinRatio.toString())
            .putBoolean("buyOnlyUp", t.buyOnlyUp)
            .putBoolean("realAutoOk", t.realAutoOk)
            .putString("simSlippagePct", t.simSlippagePct.toString())
            .putString("costMode", t.costMode)
            .putInt("maxEntriesPerScan", t.maxEntriesPerScan)
            .putInt("holdMin", t.holdMin)
            .putInt("leverage", t.leverage)
            .putBoolean("tiersOn", t.tiersOn)
            .putString("tp1Pct", t.tp1Pct.toString())
            .putString("tp2Pct", t.tp2Pct.toString())
            .putString("tp3Pct", t.tp3Pct.toString())
            .putString("f1", t.f1.toString())
            .putString("f2", t.f2.toString())
            .putBoolean("beAfterTp1", t.beAfterTp1)
            .putBoolean("scanOn", t.scanOn)
            .putBoolean("scanGateOn", t.scanGateOn)
            .putInt("scanGateMask", t.scanGateMask)
            .putBoolean("condOn", t.condOn)
            .putInt("condMask", t.condMask)
            .putString("lastSpotEnv", t.lastSpotEnv)
            .putInt("buyCooldownMin", t.buyCooldownMin)
            .apply()
    }
}

data class Position(
    val id: Long,
    val symbol: String,        // crypto de base, ex : DOGE
    val mode: String,          // SIM / TESTNET / REAL
    val entryPrice: Double,
    val qty: Double,           // quantité nette détenue
    val cost: Double,          // USDT dépensés
    val tp: Double,
    val sl: Double,
    val orderListId: Long,     // OCO Binance, -1 si simulation ou sans protection
    val status: String,        // OPEN / CLOSED
    val exitPrice: Double,
    val pnl: Double,           // résultat estimé en USDT
    val closeReason: String,
    val openTime: Long,
    val closeTime: Long,
    val sigRatio: Double = 0.0,     // caractéristiques du signal à l'achat (journal)
    val sigChange: Double = 0.0,
    val sigWick: Double = 0.0,
    val sigChg24: Double = 0.0,
    val slippagePct: Double = 0.0,  // écart entre le prix du signal et le prix d'exécution
    val strategy: String = "",       // RANK, RSI, WALL ou vide (alerte / manuel)
    val mfePct: Double = 0.0,        // plus haut atteint depuis l'entrée (%)
    val maePct: Double = 0.0,        // plus bas atteint depuis l'entrée (%)
    val side: String = "LONG"         // LONG ou SHORT
)

object Positions {
    private const val MAX = 500
    private val _items = MutableStateFlow<List<Position>>(emptyList())
    val items: StateFlow<List<Position>> = _items
    private var loaded = false

    @Synchronized
    fun load(c: Context) {
        if (loaded) return
        loaded = true
        val raw = c.getSharedPreferences("positions", Context.MODE_PRIVATE)
            .getString("items", null) ?: return
        try {
            val arr = JSONArray(raw)
            val list = ArrayList<Position>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    Position(
                        o.getLong("id"), o.getString("symbol"), o.getString("mode"),
                        o.getDouble("entry"), o.getDouble("qty"), o.getDouble("cost"),
                        o.getDouble("tp"), o.getDouble("sl"), o.getLong("listId"),
                        o.getString("status"), o.getDouble("exit"), o.getDouble("pnl"),
                        o.getString("reason"), o.getLong("openTime"), o.getLong("closeTime"),
                        sigRatio = o.optDouble("sigRatio", 0.0),
                        sigChange = o.optDouble("sigChange", 0.0),
                        sigWick = o.optDouble("sigWick", 0.0),
                        sigChg24 = o.optDouble("sigChg24", 0.0),
                        slippagePct = o.optDouble("slippagePct", 0.0),
                        strategy = o.optString("strategy", ""),
                        mfePct = o.optDouble("mfe", 0.0),
                        maePct = o.optDouble("mae", 0.0),
                        side = o.optString("side", "LONG")
                    )
                )
            }
            _items.value = list
        } catch (e: Exception) { DebugLog.warn("Trade:184", e);
            // données illisibles
        }
    }

    @Synchronized
    fun get(c: Context, id: Long): Position? {
        load(c)
        return _items.value.firstOrNull { it.id == id }
    }

    @Synchronized
    fun upsert(c: Context, p: Position) {
        load(c)
        val list = _items.value.toMutableList()
        val i = list.indexOfFirst { it.id == p.id }
        val wasOpen = i >= 0 && list[i].status == "OPEN"
        if (i >= 0) list[i] = p else list.add(0, p)
        val out = list.take(MAX)
        _items.value = out
        save(c, out)
        if (wasOpen && p.status == "CLOSED") {
            try {
                Notifier.closed(c, p)
            } catch (e: Exception) {
                DebugLog.log("ERREUR", "notification de clôture : ${e.message}")
            }
        }
    }

    @Synchronized
    fun clearClosed(c: Context, env: String) {
        load(c)
        val out = _items.value.filter { !(it.mode == env && it.status == "CLOSED") }
        _items.value = out
        save(c, out)
    }

    private fun save(c: Context, list: List<Position>) {
        val arr = JSONArray()
        for (p in list) {
            arr.put(
                JSONObject()
                    .put("id", p.id).put("symbol", p.symbol).put("mode", p.mode)
                    .put("entry", p.entryPrice).put("qty", p.qty).put("cost", p.cost)
                    .put("tp", p.tp).put("sl", p.sl).put("listId", p.orderListId)
                    .put("status", p.status).put("exit", p.exitPrice).put("pnl", p.pnl)
                    .put("reason", p.closeReason).put("openTime", p.openTime)
                    .put("closeTime", p.closeTime)
                    .put("sigRatio", p.sigRatio).put("sigChange", p.sigChange)
                    .put("sigWick", p.sigWick).put("sigChg24", p.sigChg24)
                    .put("slippagePct", p.slippagePct).put("strategy", p.strategy).put("mfe", p.mfePct).put("mae", p.maePct).put("side", p.side)
            )
        }
        c.getSharedPreferences("positions", Context.MODE_PRIVATE)
            .edit().putString("items", arr.toString()).apply()
    }
}

/**
 * Cooldown d'achat : un jeton déjà acheté ne peut pas être racheté avant [cooldownMin] minutes. Le délai se compte depuis la dernière
 * ouverture ou clôture d'une position sur ce jeton dans le même environnement (il survit donc au redémarrage de l'application).
 */
object BuyCooldown {
    fun remainingMs(positions: List<Position>, base: String, env: String, nowMs: Long, cooldownMin: Int): Long {
        if (cooldownMin <= 0) return 0L
        var last = 0L
        for (p in positions) {
            if (p.symbol != base || p.mode != env) continue
            val t = if (p.status == "CLOSED" && p.closeTime > 0) p.closeTime else p.openTime
            if (t > last) last = t
        }
        if (last == 0L) return 0L
        return maxOf(0L, last + cooldownMin * 60_000L - nowMs)
    }
}
