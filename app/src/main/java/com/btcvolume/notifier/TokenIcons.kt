package com.btcvolume.notifier

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Passage en un appui vers le graphique d'un jeton : le lien placé devant un jeton en position ouverte demande l'ouverture,
 * l'écran principal bascule sur l'onglet Trade et affiche le graphique ; le retour ramène à l'onglet d'origine.
 */
object ChartNav {
    val pending = mutableStateOf<String?>(null)
    val goBack = mutableStateOf(false)
    var returnTab: Int? = null

    fun open(symbol: String) {
        pending.value = symbol
    }

    fun back() {
        if (returnTab != null) goBack.value = true
    }
}

/**
 * Icônes des jetons : téléchargées une fois depuis des banques d'icônes publiques, gardées sur le téléphone (aucun nouveau
 * téléchargement ensuite) et en mémoire. Si un jeton n'a pas d'icône, une pastille colorée avec ses initiales la remplace.
 */
object TokenIcons {
    private val mem = LruCache<String, Bitmap>(240)
    private const val NONE_TTL = 7L * 24 * 3_600_000L

    private val dispatcher: CoroutineDispatcher by lazy {
        Executors.newFixedThreadPool(3) { r -> Thread(r).apply { isDaemon = true } }.asCoroutineDispatcher()
    }
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
    }

    fun cached(symbol: String): Bitmap? = mem.get(symbol)

    private fun decode(bytes: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var s = 1
        while (o.outWidth / s > 192) s *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })
    }

    private var lastGecko = 0L

    /** Télécharge une image ; renvoie null pour une réponse « absent » et lève une exception pour une panne réseau. */
    private fun fetch(url: String): ByteArray? {
        client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (resp.code == 429) throw java.io.IOException("limite de débit (429)")
            if (!resp.isSuccessful) return null
            val bytes = resp.body?.bytes() ?: return null
            return if (bytes.size > 200) bytes else null
        }
    }

    /** Dernier recours : recherche par symbole sur CoinGecko (au plus un appel toutes les 2,5 s), qui connaît la plupart des jetons. */
    private fun geckoImage(key: String): ByteArray? {
        synchronized(this) {
            val wait = lastGecko + 2_500L - System.currentTimeMillis()
            if (wait > 0) Thread.sleep(wait)
            lastGecko = System.currentTimeMillis()
        }
        val body = client.newCall(Request.Builder().url("https://api.coingecko.com/api/v3/search?query=$key").build()).execute().use { resp ->
            if (resp.code == 429) throw java.io.IOException("limite de débit (429)")
            if (!resp.isSuccessful) return null
            resp.body?.string() ?: return null
        }
        val coins = org.json.JSONObject(body).optJSONArray("coins") ?: return null
        for (i in 0 until coins.length()) {
            val o = coins.getJSONObject(i)
            if (o.optString("symbol").equals(key, ignoreCase = true)) {
                val img = o.optString("large").ifEmpty { o.optString("thumb") }
                if (img.startsWith("https://")) return fetch(img)
            }
        }
        return null
    }

    suspend fun load(c: Context, symbol: String): Bitmap? = withContext(dispatcher) {
        mem.get(symbol)?.let { return@withContext it }
        val key = symbol.lowercase()
        if (!Regex("[a-z0-9]{1,12}").matches(key)) return@withContext null
        val dir = File(c.filesDir, "icons").apply { mkdirs() }
        val png = File(dir, "$key.png")
        if (png.exists()) {
            val b = decode(png.readBytes())
            if (b != null) {
                mem.put(symbol, b)
                return@withContext b
            }
            png.delete()
        }
        val none = File(dir, "$key.miss2")   // v25 : nouveau nom pour retenter les jetons marqués absents avant l'ajout des nouvelles sources
        if (none.exists() && System.currentTimeMillis() - none.lastModified() < NONE_TTL) return@withContext null
        var networkError = false
        // « 1000SHIB » : on essaie aussi « shib »
        val keys = if (key.startsWith("1000") && key.length > 4) listOf(key, key.removePrefix("1000")) else listOf(key)
        fun accept(bytes: ByteArray?): Bitmap? {
            if (bytes == null) return null
            val b = decode(bytes) ?: return null
            png.writeBytes(bytes)
            mem.put(symbol, b)
            return b
        }
        for (k in keys) {
            val urls = listOf(
                "https://bin.bnbstatic.com/static/assets/logos/${k.uppercase()}.png",
                "https://assets.coincap.io/assets/icons/$k@2x.png",
                "https://cdn.jsdelivr.net/gh/spothq/cryptocurrency-icons@master/128/color/$k.png",
                "https://cdn.jsdelivr.net/gh/atomiclabs/cryptocurrency-icons@master/128/color/$k.png",
                "https://raw.githubusercontent.com/spothq/cryptocurrency-icons/master/128/color/$k.png"
            )
            for (url in urls) {
                try {
                    val b = accept(fetch(url))
                    if (b != null) return@withContext b
                } catch (e: Exception) {
                    networkError = true
                    DebugLog.warn("TokenIcons", e)
                }
            }
        }
        try {
            val b = accept(geckoImage(keys.last()))
            if (b != null) return@withContext b
        } catch (e: Exception) {
            networkError = true
            DebugLog.warn("TokenIcons.gecko", e)
        }
        if (!networkError) none.writeText("x")
        null
    }
}

/** Pastille de repli : couleur stable déduite du symbole, deux initiales. */
@Composable
fun TokenAvatar(symbol: String, size: Dp) {
    val hue = ((symbol.hashCode() and 0x7fffffff) % 360).toFloat()
    val bg = Color.hsv(hue, 0.45f, if (LocalDark.current) 0.55f else 0.75f)
    Box(Modifier.size(size).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        Text(symbol.take(2).uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.38f).sp)
    }
}

@Composable
fun TokenIcon(symbol: String, size: Dp = 24.dp) {
    val ctx = LocalContext.current.applicationContext
    val bmp by produceState<Bitmap?>(TokenIcons.cached(symbol), symbol) {
        if (value == null) value = TokenIcons.load(ctx, symbol)
    }
    val b = bmp
    if (b != null) {
        Image(bitmap = b.asImageBitmap(), contentDescription = null, modifier = Modifier.size(size).clip(CircleShape))
    } else {
        TokenAvatar(symbol, size)
    }
}
