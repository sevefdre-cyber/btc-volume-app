package com.btcvolume.notifier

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
fun KeyEditor(env: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var key by remember(env) { mutableStateOf("") }
    var secret by remember(env) { mutableStateOf("") }
    var hint by remember(env) { mutableStateOf<String?>(Secrets.get(ctx, "key_$env")?.takeLast(4)) }
    var result by remember(env) { mutableStateOf("") }
    var busy by remember(env) { mutableStateOf(false) }

    Muted(
        if (hint != null) "Clé enregistrée (se termine par …$hint). Le secret n'est jamais affiché."
        else "Aucune clé enregistrée pour cet environnement."
    )
    OutlinedTextField(
        value = key, onValueChange = { key = it },
        label = { Text("API Key") }, singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = secret, onValueChange = { secret = it },
        label = { Text("Secret Key") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth()
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = {
                if (key.isNotBlank() && secret.isNotBlank()) {
                    Secrets.put(ctx, "key_$env", key.trim())
                    Secrets.put(ctx, "secret_$env", secret.trim())
                    hint = key.trim().takeLast(4)
                    key = ""
                    secret = ""
                    result = "Clés enregistrées (chiffrées)."
                } else {
                    result = "Renseignez la clé et le secret."
                }
            },
            modifier = Modifier.weight(1f)
        ) { Text("Enregistrer") }
        OutlinedButton(
            onClick = {
                Secrets.remove(ctx, "key_$env")
                Secrets.remove(ctx, "secret_$env")
                hint = null
                result = "Clés supprimées."
            },
            modifier = Modifier.weight(1f)
        ) { Text("Supprimer") }
    }
    OutlinedButton(
        onClick = {
            busy = true
            scope.launch {
                val r = withContext(Dispatchers.IO) { Trader.testConnection(ctx, env) }
                result = r.message
                busy = false
            }
        },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth()
    ) { Text(if (busy) "Test en cours…" else "Tester la connexion") }
    if (result.isNotEmpty()) Muted(result)
    Muted(
        if (env == "REAL") "Sur Binance (Gestion des API) : cochez uniquement « Activer le trading spot ». Ne cochez JAMAIS les retraits."
        else if (env == "FTEST") "Clés Futures Testnet : testnet.binancefuture.com (connexion avec GitHub, puis création d'une clé API)."
        else "Clés de test : testnet.binance.vision (connexion avec GitHub, puis « Generate HMAC-SHA-256 Key »)."
    )
}

@Composable
fun ApiSection(tc: TradeConfig, updateTc: (TradeConfig) -> Unit) {
    var askReal by remember { mutableStateOf(false) }
    if (askReal) {
        AlertDialog(
            onDismissRequest = { askReal = false },
            title = { Text("Passer en mode RÉEL ?") },
            text = {
                Text("Les ordres utiliseront votre vrai compte Binance et de l'argent réel. Vous pouvez perdre tout ou partie des montants engagés. Le trading sera désactivé : vous devrez le réactiver vous-même dans l'onglet Trade.")
            },
            confirmButton = {
                TextButton(onClick = {
                    askReal = false
                    updateTc(tc.copy(env = "REAL", enabled = false))
                }) { Text("Je comprends, passer en réel", color = DownColor) }
            },
            dismissButton = { TextButton(onClick = { askReal = false }) { Text("Annuler") } }
        )
    }
    Section("API Binance (trading spot)") {
        Text("Environnement")
        ChoiceRow(
            listOf("SIM" to "Simulation", "TESTNET" to "Testnet spot", "FTEST" to "Futures Testnet", "REAL" to "Réel"),
            tc.env
        ) { sel ->
            if (sel != tc.env) {
                if (sel == "REAL") askReal = true else updateTc(tc.copy(env = sel, enabled = false))
            }
        }
        Muted(
            when (tc.env) {
                "SIM" -> "Simulation : aucun ordre envoyé à Binance, aucune clé requise. Prix réels, résultats fictifs."
                "TESTNET" -> "Testnet : ordres de test sur testnet.binance.vision avec de l'argent fictif. Clés séparées des clés réelles. Tous les jetons n'y sont pas disponibles."
                "FTEST" -> "Futures Testnet : positions LONG et SHORT avec levier sur testnet.binancefuture.com (argent fictif, clés séparées). Les sorties (stop, TP, paliers) sont surveillées par l'application : elle doit rester ouverte ou le service démarré."
                else -> "Réel : ordres exécutés sur votre compte Binance avec de l'argent réel."
            }
        )
        if (tc.env != "SIM") KeyEditor(tc.env)
    }
}

// ---------------------------------------------------------------- Journal & statistiques
