package com.epinal.reader.kotlin.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.epinal.core.AppUpdate
import com.epinal.core.Hashes
import com.epinal.core.UpdateCheck
import com.epinal.reader.kotlin.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Mises à jour de l'application : vérification GitHub Releases, téléchargement
 * de l'APK, contrôle SHA-256, ouverture de l'installateur système — la même
 * prudence que update.dart du lecteur Flutter.
 */
object Updater {

    suspend fun check(context: Context): AppUpdate? = withContext(Dispatchers.IO) {
        val url = UpdateCheck.apiReleases(
            owner = BuildConfig.UPDATE_REPO_OWNER,
            repo = BuildConfig.UPDATE_REPO_NAME,
            prefix = BuildConfig.UPDATE_TAG_PREFIX,
        )
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        try {
            val code = conn.responseCode
            if (code == 404) return@withContext null
            if (code != 200) throw IllegalStateException("GitHub indisponible ($code).")
            val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            val installed = try {
                context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt()
            } catch (_: Exception) {
                0
            }
            UpdateCheck.parseReleases(
                body, installed,
                owner = BuildConfig.UPDATE_REPO_OWNER,
                repo = BuildConfig.UPDATE_REPO_NAME,
                prefix = BuildConfig.UPDATE_TAG_PREFIX,
            )
        } finally {
            conn.disconnect()
        }
    }

    /** Télécharge l'APK, contrôle l'empreinte, lance l'installateur Android. */
    suspend fun downloadAndInstall(
        context: Context,
        update: AppUpdate,
        onProgress: (Int) -> Unit,
    ): Unit = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val part = File(dir, "Epinal.part")
        val dest = File(dir, "Epinal.apk")
        try {
            val conn = (URL(update.asset).openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout = 45_000
            }
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(8192)
                    var total = 0L
                    val expected = conn.contentLengthLong.takeIf { it > 0 } ?: -1L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > 200L * 1024 * 1024) throw IllegalStateException("APK trop volumineux.")
                        out.write(buf, 0, n)
                        if (expected > 0) onProgress(((total * 100) / expected).toInt())
                    }
                }
            }
            val hash = Hashes.sha256Hex(part)
            UpdateCheck.verifyDigest(hash, update.digest)
            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) throw IllegalStateException("Téléchargement impossible.")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", dest)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } finally {
            part.delete()
        }
    }
}
