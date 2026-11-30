package com.btcvolume.notifier

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.horizontalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

@Composable
fun pnlColor(v: Double): Color = if (v >= 0) UpColor else DownColor

@Composable
fun EnvBadge(env: String) {
    val cs = MaterialTheme.colorScheme
    val label = when (env) {
        "REAL" -> "RÉEL"
        "TESTNET" -> "TESTNET"
        "FTEST" -> "FUTURES TEST"
        else -> "SIMULATION"
    }
    val bg = when (env) {
        "REAL" -> DownColor
        "TESTNET", "FTEST" -> cs.primaryContainer
        else -> cs.secondaryContainer
    }
    val fg = when (env) {
        "REAL" -> Color.White
        "TESTNET", "FTEST" -> cs.onPrimaryContainer
        else -> cs.onSecondaryContainer
    }
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(6.dp).background(fg, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(label, color = fg, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 0.6.sp)
    }
}

// ---------------------------------------------------------------- graphique en chandeliers

@Composable
fun PositionCard(p: Position, price: Double?, onClose: (() -> Unit)?) {
    val fmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }
    val open = p.status == "OPEN"
    var info by remember { mutableStateOf(false) }
    if (info) PositionInfoDialog(p, price) { info = false }
    AppCard {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { TokenLink(p.symbol, 16.sp, "/USDT") }
                // état en icône moderne ; un appui ouvre l'explication de la position
                StatusIcon(statusKind(open, p.closeReason), 34.dp) { info = true }
            }
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SideTag(p.side)
                Pill(envLabel(p.mode), MaterialTheme.colorScheme.onSurfaceVariant)
                StrategyBadge(p.strategy)
            }
            Muted("Entrée ${fmtPrice(p.entryPrice)} · Qté ${fmtQty(p.qty)} · Coût ${fmtNum(Math.round(p.cost * 100) / 100.0)} USDT")
            Muted("TP ${fmtPrice(p.tp)} · SL ${fmtPrice(p.sl)}")
            if (open) {
                if (price != null) {
                    val latent = ExitEngine.latent(p, price)
                    Text("Latent ${fmtUsd(latent)}", color = pnlColor(latent), fontWeight = FontWeight.SemiBold)
                }
                PositionProgressBar(p, price)
                if (onClose != null) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(DownColor.copy(alpha = 0.12f))
                            .clickable { onClose() }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(OutIcons.Close, contentDescription = null, tint = DownColor, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Clôturer", color = DownColor, fontWeight = FontWeight.Bold)
                    }
                }
            } else {
                Text(
                    "Résultat ${fmtUsd(p.pnl)} (sortie ${fmtPrice(p.exitPrice)})",
                    color = pnlColor(p.pnl), fontWeight = FontWeight.SemiBold
                )
            }
            val closedTxt = if (p.closeTime > 0) " · clôturée ${fmt.format(Date(p.closeTime))}" else ""
            Muted("Ouverte ${fmt.format(Date(p.openTime))}$closedTxt")
        }
    }
}

// ---------------------------------------------------------------- onglet Trade

@Composable
fun TradeTab(cfg: Config, update: (Config) -> Unit, tc: TradeConfig, updateTc: (TradeConfig) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<String?>(null) }
    val pendingChart = ChartNav.pending.value
    LaunchedEffect(pendingChart) {
        if (pendingChart != null) {
            selected = pendingChart
            ChartNav.pending.value = null
        }
    }
    var pricesRest by remember { mutableStateOf<Map<String, Double>>(emptyMap()) }
    val liveMap by LiveState.ticks.collectAsState()
    val prices: Map<String, Double> = remember(pricesRest, liveMap) {
        val m = HashMap(pricesRest)
        for ((k, t) in liveMap) m[k] = t.price
        m
    }
    val positions by Positions.items.collectAsState()
    val alerts by History.items.collectAsState()
    var msg by remember { mutableStateOf("") }
    var confirmPanic by remember { mutableStateOf(false) }
    var toClose by remember { mutableStateOf<Position?>(null) }
    var showBubbles by remember { mutableStateOf(false) }
    var fromBubbles by remember { mutableStateOf(false) }
    var openText by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        while (true) {
            try {
                pricesRest = withContext(Dispatchers.IO) { Binance.allPrices() }
            } catch (e: Exception) {
                // réseau indisponible : on réessaie
            }
            delay(15_000)
        }
    }

    BackHandler(enabled = selected != null) { selected = null }

    if (confirmPanic) {
        AlertDialog(
            onDismissRequest = { confirmPanic = false },
            title = { Text("Arrêt d'urgence") },
            text = {
                Text("Le trading sera désactivé et toutes les positions ouvertes seront vendues au marché (ordres de protection annulés). Continuer ?")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmPanic = false
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { Trader.panic(ctx) }
                        msg = r.message
                        updateTc(TradePrefs.load(ctx))
                    }
                }) { Text("Tout arrêter", color = DownColor) }
            },
            dismissButton = { TextButton(onClick = { confirmPanic = false }) { Text("Annuler") } }
        )
    }

    val closing = toClose
    if (closing != null) {
        AlertDialog(
            onDismissRequest = { toClose = null },
            title = { Text("Clôturer ${closing.symbol} ?") },
            text = { Text("La position sera vendue au marché maintenant (${envLabel(closing.mode)}).") },
            confirmButton = {
                TextButton(onClick = {
                    toClose = null
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { Trader.closeNow(ctx, closing.id, "MANUEL") }
                        msg = r.message
                    }
                }) { Text("Clôturer", color = DownColor) }
            },
            dismissButton = { TextButton(onClick = { toClose = null }) { Text("Annuler") } }
        )
    }

    val sel = selected
    if (sel != null) {
        TokenDetail(
            symbol = sel, tc = tc, prices = prices, positions = positions,
            onBack = {
                selected = null
                if (fromBubbles) {
                    fromBubbles = false
                    showBubbles = true
                }
                ChartNav.back()
            }, onClose = { toClose = it }
        )
        return
    }

    val mine = positions.filter { it.mode == tc.env }
    val openList = mine.filter { it.status == "OPEN" }
    if (showBubbles) {
        BubblesScreen(
            open = openList, prices = prices,
            onOpen = { sym ->
                fromBubbles = true
                showBubbles = false
                selected = sym
            },
            onClose = { showBubbles = false }
        )
        return
    }
    val closedList = mine.filter { it.status == "CLOSED" }
    val total = closedList.sumOf { it.pnl }
    val today = Trader.dailyPnl(positions, tc.env)
    val unreal = openList.sumOf { p ->
        val pr = prices[p.symbol + "USDT"] ?: p.entryPrice
        ExitEngine.latent(p, pr)
    }
    val wins = closedList.count { it.pnl > 0 }
    val rate = if (closedList.isEmpty()) "–" else "${wins * 100 / closedList.size} %"
    val picked = remember(alerts) { alerts.map { it.symbol }.distinct().take(30) }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Title("Trade")
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BubblesButton(openList.size) { showBubbles = true }
                        EnvBadge(tc.env)
                    }
                }
                MarketToggle(tc, updateTc)
            }
        }

        item {
            AppCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Muted("Profit total (${envLabel(tc.env)})")
                            Text(fmtUsd(total), color = pnlColor(total), fontWeight = FontWeight.Bold, fontSize = 24.sp)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Muted("Aujourd'hui")
                            Text(fmtUsd(today), color = pnlColor(today), fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Muted("Latent ${fmtUsd(unreal)} · Positions ${openList.size}/${tc.maxPositions} · Réussite $rate")
                    Muted("Limite de perte du jour : ${fmtNum(tc.dailyLossLimit)} USDT · Résultats estimés (frais BNB non inclus)")
                    SwitchRow(
                        "Trading activé",
                        "Interrupteur général. Désactivé : aucun ordre n'est envoyé.",
                        tc.enabled
                    ) { updateTc(tc.copy(enabled = it)) }
                    if (tc.env == "REAL") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(OutIcons.Warning, contentDescription = null, tint = DownColor, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Mode RÉEL : de l'argent réel est engagé.", color = DownColor, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Button(
                        onClick = { confirmPanic = true },
                        colors = ButtonDefaults.buttonColors(containerColor = DownColor, contentColor = Color.White),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(OutIcons.Power, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("ARRÊT D'URGENCE")
                    }
                    if (msg.isNotEmpty()) Muted(msg)
                }
            }
        }

        item {
            Accordion(
                key = "trade-options", icon = OutIcons.Tune, title = "Options de trade",
                summary = "Montant, TP / SL, protections, paliers, levier, coûts · " + envLabel(tc.env)
            ) {
                run {
                        Muted("Achat au marché du montant fixé, puis vente automatique par un ordre OCO placé sur Binance : take-profit au-dessus, stop-loss en dessous. Si l'OCO est refusé, la position est revendue aussitôt.")
                        NumField("Montant par trade (USDT)", tc.amountUsdt) { updateTc(tc.copy(amountUsdt = it)) }
                        NumField("Take-profit (%)", tc.tpPct) { updateTc(tc.copy(tpPct = it)) }
                        NumField("Stop-loss obligatoire (%)", tc.slPct) { updateTc(tc.copy(slPct = it)) }
                        NumField("Nombre max de positions ouvertes", tc.maxPositions.toDouble()) {
                            updateTc(tc.copy(maxPositions = it.toInt().coerceAtLeast(0)))
                        }
                        NumField("Limite de perte par jour (USDT)", tc.dailyLossLimit) { updateTc(tc.copy(dailyLossLimit = it)) }
                        NumField("Cooldown après achat d'un jeton (minutes, 0 = aucun)", tc.buyCooldownMin.toDouble()) { updateTc(tc.copy(buyCooldownMin = it.toInt().coerceAtLeast(0))) }
                        Muted("Un jeton déjà acheté ne peut pas être racheté par une stratégie avant ce délai, compté depuis l'ouverture ou la clôture de sa dernière position. Vos achats manuels et semi-automatiques ne sont pas concernés.")
                        SwitchRow(
                            "Paliers de take-profit (TP1, TP2, TP3)",
                            "Simulation et Futures Testnet : sortie en 3 temps. Les niveaux se règlent aussi en glissant les lignes sur le graphique d'un jeton.",
                            tc.tiersOn
                        ) { updateTc(tc.copy(tiersOn = it)) }
                        if (tc.tiersOn) {
                            NumField("TP1 (%)", tc.tp1Pct) { updateTc(tc.copy(tp1Pct = it)) }
                            NumField("TP2 (%)", tc.tp2Pct) { updateTc(tc.copy(tp2Pct = it)) }
                            NumField("TP3 (%)", tc.tp3Pct) { updateTc(tc.copy(tp3Pct = it)) }
                            NumField("Part vendue au TP1 (%)", tc.f1 * 100) { updateTc(tc.copy(f1 = (it / 100).coerceIn(0.05, 0.9))) }
                            NumField("Part vendue au TP2 (%)", tc.f2 * 100) { updateTc(tc.copy(f2 = (it / 100).coerceIn(0.05, 0.9))) }
                            SwitchRow("Stop au prix d'entrée après TP1", "Protège le gain une fois le premier palier touché.", tc.beAfterTp1) { updateTc(tc.copy(beAfterTp1 = it)) }
                        }
                        NumField("Levier (Futures Testnet, 1 à 10)", tc.leverage.toDouble()) { updateTc(tc.copy(leverage = it.toInt().coerceIn(1, 10))) }
                        if (tc.env == "SIM") {
                            Text("Coûts simulés")
                            ChoiceRow(listOf("TIER" to "Par jeton (recommandé)", "FIXED" to "Fixe"), tc.costMode) { updateTc(tc.copy(costMode = it)) }
                            Muted("Par jeton : exécution au prix réel du carnet d'ordres à l'achat et à la vente, et coût estimé selon la liquidité pour les backtests. Fixe : même glissement pour tous.")
                            if (tc.costMode == "FIXED") {
                                NumField("Glissement simulé (%)", tc.simSlippagePct) { updateTc(tc.copy(simSlippagePct = it)) }
                            }
                        }
                        Muted("Le stop-loss et la limite de perte journalière sont obligatoires : sans eux, aucun achat n'est envoyé.")
                }
            }
        }
        item {
            Muted("Les stratégies, le chef d'orchestre et les filtres de barrière BTC se règlent depuis le bouton « Accès rapide » de l'écran Scanner.")
        }

        item { Accordion("tools-journal", OutIcons.Assess, "Journal et statistiques", "Résultats des opérations clôturées", wrapCards = true) { JournalCard(closedList, tc) } }

        item { Text("Jetons sélectionnés par les alertes", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary) }
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = openText,
                    onValueChange = { openText = it },
                    label = { Text("Ouvrir un jeton (ex : DOGE)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = {
                    val s = openText.trim().uppercase().removeSuffix("USDT")
                    if (s.isNotEmpty()) selected = s
                    openText = ""
                }) { Text("Ouvrir") }
            }
        }
        if (picked.isEmpty()) {
            item { Muted("Aucun jeton pour le moment. Les jetons détectés par le scanner apparaîtront ici.") }
        }
        items(picked) { s ->
            val a = alerts.first { it.symbol == s }
            val live = prices[s + "USDT"]
            AppCard {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { selected = s }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        TokenLink(s)
                        Muted("Prix ${if (live != null) fmtPrice(live) else fmtPrice(a.price)} USDT")
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        RatioBadge(a.ratio)
                        Text(fmtPct(a.changePct), color = pnlColor(a.changePct), fontSize = 13.sp)
                    }
                    Icon(OutIcons.Chevron, contentDescription = null, modifier = Modifier.padding(start = 6.dp))
                }
            }
        }

        item { Text("Positions ouvertes (${openList.size})", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary) }
        if (openList.isEmpty()) item { Muted("Aucune position ouverte.") }
        items(openList, key = { it.id }) { p ->
            PositionCard(p, prices[p.symbol + "USDT"]) { toClose = p }
        }

        item { Text("Historique des opérations", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary) }
        if (closedList.isEmpty()) item { Muted("Aucune opération clôturée.") }
        items(closedList.take(30), key = { it.id }) { p -> PositionCard(p, null, null) }
    }
}

// ---------------------------------------------------------------- fiche d'un jeton
