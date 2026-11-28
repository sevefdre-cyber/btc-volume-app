package com.btcvolume.notifier

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min

/** Plan de sortie par paliers d'une position (simulation ou Futures Testnet). */
class TierPlan(
    val n: Int,                 // nombre de paliers actifs (1 à 3)
    val tps: DoubleArray,       // prix des 3 paliers
    val fr: DoubleArray,        // fractions de la quantité initiale pour les paliers 1 et 2 (le dernier prend le reste)
    var hit: Int,               // paliers déjà touchés
    var remQty: Double,         // quantité restante
    var realized: Double,       // gain déjà réalisé (USDT) sur les paliers touchés
    val be: Boolean             // remonter le stop au prix d'entrée après TP1
)

/** Plan préparé sur le graphique, utilisé par le prochain achat. Les paliers sont en % depuis l'entrée. */
class PlanDraft(val side: String, val tpPct: DoubleArray, val slPct: Double, val fr: DoubleArray, val be: Boolean)

object TierPlans {
    private val plans = HashMap<Long, TierPlan>()
    private var loaded = false

    @Volatile
    var pending: PlanDraft? = null

    private fun sp(c: Context) = c.getSharedPreferences("plans", Context.MODE_PRIVATE)

    @Synchronized
    private fun load(c: Context) {
        if (loaded) return
        loaded = true
        val raw = sp(c).getString("plans", null) ?: return
        try {
            val o = JSONObject(raw)
            for (k in o.keys()) {
                val j = o.getJSONObject(k)
                val t = j.getJSONArray("tps")
                val f = j.getJSONArray("fr")
                plans[k.toLong()] = TierPlan(
                    j.getInt("n"), DoubleArray(3) { t.getDouble(it) }, DoubleArray(2) { f.getDouble(it) },
                    j.getInt("hit"), j.getDouble("rem"), j.getDouble("real"), j.getBoolean("be")
                )
            }
        } catch (e: Exception) { DebugLog.warn("Plans:47", e);
            // plans illisibles : ignorés
        }
    }

    @Synchronized
    fun get(c: Context, id: Long): TierPlan? {
        load(c)
        return plans[id]
    }

    @Synchronized
    fun peek(id: Long): TierPlan? = plans[id]

    @Synchronized
    fun put(c: Context, id: Long, p: TierPlan) {
        load(c)
        plans[id] = p
        save(c)
    }

    @Synchronized
    fun remove(c: Context, id: Long) {
        load(c)
        if (plans.remove(id) != null) save(c)
    }

    private fun save(c: Context) {
        val o = JSONObject()
        for ((id, p) in plans) {
            o.put(
                id.toString(),
                JSONObject().put("n", p.n).put("tps", JSONArray(p.tps.toList())).put("fr", JSONArray(p.fr.toList()))
                    .put("hit", p.hit).put("rem", p.remQty).put("real", p.realized).put("be", p.be)
            )
        }
        sp(c).edit().putString("plans", o.toString()).apply()
    }
}

/** Calculs de résultat et logique de sortie communs au long, au short et aux paliers. */
object ExitEngine {
    const val FUT_FEE = 0.0005     // frais Futures par côté (0,05 %)

    /** Résultat (USDT) de la clôture d'une quantité [q] au prix [x]. */
    fun partPnl(p: Position, q: Double, x: Double): Double {
        return if (p.mode == "SIM" && p.side == "LONG") {
            q * x * 0.999 - p.cost * (q / p.qty)
        } else {
            val dir = if (p.side == "SHORT") -1.0 else 1.0
            dir * q * (x - p.entryPrice) - FUT_FEE * q * (p.entryPrice + x)
        }
    }

    /** Gain ou perte latent(e) au prix actuel, paliers déjà réalisés inclus. */
    fun latent(p: Position, price: Double): Double {
        val plan = TierPlans.peek(p.id)
        val rem = plan?.remQty ?: p.qty
        return (plan?.realized ?: 0.0) + partPnl(p, rem, price)
    }

    /** Crée le plan de paliers d'une position qui vient de s'ouvrir (simulation et Futures Testnet seulement). */
    fun attachPlan(c: Context, p: Position, tc: TradeConfig) {
        val draft = TierPlans.pending
        TierPlans.pending = null
        if (p.mode != "SIM" && p.mode != "FTEST") return
        val dir = if (p.side == "SHORT") -1.0 else 1.0
        val pcts: DoubleArray
        val fr: DoubleArray
        val be: Boolean
        val slPct: Double
        if (draft != null && draft.side == p.side) {
            pcts = draft.tpPct
            fr = draft.fr
            be = draft.be
            slPct = draft.slPct
        } else if (tc.tiersOn) {
            pcts = doubleArrayOf(tc.tp1Pct, tc.tp2Pct, tc.tp3Pct)
            fr = doubleArrayOf(tc.f1, tc.f2)
            be = tc.beAfterTp1
            slPct = tc.slPct
        } else {
            return
        }
        val tps = DoubleArray(3) { if (pcts[it] > 0.0) p.entryPrice * (1 + dir * pcts[it] / 100.0) else 0.0 }
        var n = 0
        for (t in tps) if (t > 0.0) n++
        if (n == 0) return
        TierPlans.put(c, p.id, TierPlan(n, tps, fr, 0, p.qty, 0.0, be))
        Positions.upsert(c, p.copy(tp = tps[0], sl = p.entryPrice * (1 - dir * slPct / 100.0)))
    }

    /**
     * Évalue les sorties d'une position avec le prix actuel. [fill] exécute une sortie de quantité q autour du prix
     * de référence (le booléen indique un stop) et retourne le prix réellement obtenu. Retourne la position clôturée.
     */
    fun check(c: Context, p: Position, price: Double, fill: (Double, Double, Boolean) -> Double): Position? {
        val short = p.side == "SHORT"
        val plan = TierPlans.get(c, p.id)
        val slHit = if (short) price >= p.sl else price <= p.sl
        if (slHit) return closeAll(c, p, plan, p.sl, "SL", true, fill)
        if (plan == null) {
            val tpHit = if (short) price <= p.tp else price >= p.tp
            return if (tpHit) closeAll(c, p, null, p.tp, "TP", false, fill) else null
        }
        var changed = false
        while (plan.hit < plan.n && (if (short) price <= plan.tps[plan.hit] else price >= plan.tps[plan.hit])) {
            val k = plan.hit
            val q = if (k == plan.n - 1) plan.remQty else min(plan.remQty, p.qty * plan.fr[min(k, 1)])
            val fp = fill(q, plan.tps[k], false)
            plan.realized += partPnl(p, q, fp)
            plan.remQty -= q
            plan.hit++
            changed = true
            if (k == 0 && plan.be) Positions.upsert(c, p.copy(sl = p.entryPrice))
            if (plan.hit < plan.n && plan.remQty > p.qty * 1e-6) Notifier.partial(c, p, k + 1, fp, partPnl(p, q, fp))
        }
        if (plan.hit >= plan.n || plan.remQty <= p.qty * 1e-6) {
            TierPlans.remove(c, p.id)
            val cur = Positions.get(c, p.id) ?: p
            return Trader.finish(c, cur, plan.tps[plan.n - 1], cur.cost + plan.realized, "TP")
        }
        if (changed) TierPlans.put(c, p.id, plan)
        return null
    }

    /** Clôture toute la quantité restante, paliers déjà réalisés inclus. */
    fun closeAll(
        c: Context, p: Position, plan: TierPlan?, ref: Double, reason: String, stop: Boolean,
        fill: (Double, Double, Boolean) -> Double
    ): Position {
        val q = plan?.remQty ?: p.qty
        val fp = fill(q, ref, stop)
        val total = (plan?.realized ?: 0.0) + partPnl(p, q, fp)
        TierPlans.remove(c, p.id)
        return Trader.finish(c, p, fp, p.cost + total, reason)
    }
}
