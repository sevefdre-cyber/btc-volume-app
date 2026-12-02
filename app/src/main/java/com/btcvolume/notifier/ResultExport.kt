package com.btcvolume.notifier

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Export des résultats de backtest : fichier texte dans Téléchargements/VolumeScanner, ou partage direct. */
object ResultExport {
    /** Nom de fichier sûr : sans accents ni caractères spéciaux, en minuscules. */
    fun fileSafe(name: String): String {
        val noAccents = Normalizer.normalize(name, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        return noAccents.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "resultats" }
    }

    fun header(c: Context, title: String): String {
        val v = try {
            c.packageManager.getPackageInfo(c.packageName, 0).versionName
        } catch (e: Exception) {
            "?"
        }
        return "Volume Scanner v$v · $title · " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()) + "\n\n"
    }

    /** Écrit [text] dans Téléchargements/VolumeScanner et retourne un message pour l'utilisateur. */
    fun saveText(c: Context, baseName: String, text: String): String {
        val name = fileSafe(baseName) + "-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".txt"
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues()
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/VolumeScanner")
            val uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("création du fichier impossible")
            val os = c.contentResolver.openOutputStream(uri) ?: throw IOException("écriture impossible")
            os.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        } else {
            val dl = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "VolumeScanner")
            dl.mkdirs()
            File(dl, name).writeText(text, Charsets.UTF_8)
        }
        return "Enregistré dans Téléchargements/VolumeScanner/$name : envoyez-moi ce fichier."
    }

    /** Ouvre la feuille de partage d'Android avec le texte des résultats. */
    fun share(c: Context, title: String, text: String) {
        val i = Intent(Intent.ACTION_SEND)
        i.type = "text/plain"
        i.putExtra(Intent.EXTRA_SUBJECT, title)
        i.putExtra(Intent.EXTRA_TEXT, text)
        val chooser = Intent.createChooser(i, "Partager les résultats")
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        c.startActivity(chooser)
    }
}
