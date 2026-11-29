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
        val none = File(dir, "$key.none")
        if (none.exists() && System.currentTimeMillis() - none.lastModified() < NONE_TTL) return@withContext null
        var networkError = false
        val urls = listOf(
            "https://assets.coincap.io/assets/icons/$key@2x.png",
            "https://cdn.jsdelivr.net/gh/spothq/cryptocurrency-icons@master/128/color/$key.png"
        )
        for (url in urls) {
            try {
                client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val bytes = resp.body?.bytes()
                        if (bytes != null && bytes.size > 200) {
                            val b = decode(bytes)
                            if (b != null) {
                                png.writeBytes(bytes)
                                mem.put(symbol, b)
                                return@withContext b
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                networkError = true
                DebugLog.warn("TokenIcons", e)
            }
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
