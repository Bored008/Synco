package com.synco.update

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.synco.BuildConfig
import com.synco.MainActivity
import com.synco.SyncoApp
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object AppUpdater {
    private const val TAG = "AppUpdater"
    private const val NOTIFICATION_ID = 2001
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val APK_ASSET_NAME = "Synco-debug.apk"
    private val SHA_REGEX = Regex("\\b([0-9a-fA-F]{40})\\b")

    data class UpdateInfo(
        val remoteSha: String,
        val downloadUrl: String,
        val sizeBytes: Long,
        val publishedAt: String,
    ) {
        val shortSha: String
            get() = remoteSha.take(7)

        val formattedSizeMb: String
            get() = if (sizeBytes > 0L) {
                String.format("%.1f MB", sizeBytes / (1024.0 * 1024.0))
            } else {
                "unknown size"
            }
    }

    /**
     * Checks the rolling `latest` GitHub Release and returns [UpdateInfo] when its commit SHA
     * differs from the baked-in [BuildConfig.GIT_SHA]. Safe to call from a background thread.
     */
    fun checkForUpdate(
        currentSha: String = BuildConfig.GIT_SHA,
        apiUrl: String = BuildConfig.UPDATE_RELEASE_API_URL,
    ): UpdateInfo? {
        if (currentSha.isBlank()) {
            Log.d(TAG, "Skipping update check: BuildConfig.GIT_SHA is empty")
            return null
        }

        val connection = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Synco-Android")
        }

        return try {
            val status = connection.responseCode
            if (status !in 200..299) {
                Log.w(TAG, "GitHub release check returned HTTP $status")
                return null
            }
            val payload = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(payload)
            val body = json.optString("body", "")
            val remoteSha = SHA_REGEX.find(body)?.groupValues?.getOrNull(1) ?: return null
            if (remoteSha.equals(currentSha, ignoreCase = true)) {
                return null
            }

            val assets = json.optJSONArray("assets") ?: return null
            var chosenUrl: String? = null
            var chosenSize = 0L
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "")
                val url = asset.optString("browser_download_url", "")
                if (url.isBlank()) continue
                if (name.equals(APK_ASSET_NAME, ignoreCase = true)) {
                    chosenUrl = url
                    chosenSize = asset.optLong("size", 0L)
                    break
                }
                if (chosenUrl == null && name.endsWith(".apk", ignoreCase = true)) {
                    chosenUrl = url
                    chosenSize = asset.optLong("size", 0L)
                }
            }

            val downloadUrl = chosenUrl ?: return null
            UpdateInfo(
                remoteSha = remoteSha,
                downloadUrl = downloadUrl,
                sizeBytes = chosenSize,
                publishedAt = json.optString("published_at", ""),
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to check for updates: ${e.message}")
            null
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Posts a notification on [SyncoApp.CHANNEL_UPDATES] when notification permission is granted.
     */
    fun postUpdateNotification(context: Context, info: UpdateInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, SyncoApp.CHANNEL_UPDATES)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Synco update available")
            .setContentText("New build ${info.shortSha} (${info.formattedSizeMb}) is ready to install.")
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        context.getSystemService(NotificationManager::class.java)
            ?.notify(NOTIFICATION_ID, notification)
    }

    fun canRequestPackageInstalls(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun openInstallUnknownAppsSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    /**
     * Downloads the APK to `cacheDir/updates/Synco-debug.apk`. Safe to call from a background thread.
     */
    fun downloadApk(
        context: Context,
        info: UpdateInfo,
        onProgress: (percent: Int) -> Unit,
    ): File {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val apkFile = File(updatesDir, APK_ASSET_NAME)
        val tmpFile = File(updatesDir, "$APK_ASSET_NAME.part")

        var url = URL(info.downloadUrl)
        var redirects = 0
        var connection: HttpURLConnection

        while (true) {
            connection = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "Synco-Android")
            }
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank() || redirects >= 5) {
                    throw IllegalStateException("Too many redirects while downloading update")
                }
                url = URL(location)
                redirects++
                continue
            }
            if (code !in 200..299) {
                connection.disconnect()
                throw IllegalStateException("Download failed with HTTP $code")
            }
            break
        }

        try {
            val totalBytes = if (connection.contentLengthLong > 0L) {
                connection.contentLengthLong
            } else {
                info.sizeBytes
            }
            connection.inputStream.use { input ->
                FileOutputStream(tmpFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var downloaded = 0L
                    var lastPercent = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (totalBytes > 0L) {
                            val percent = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                    output.flush()
                }
            }
            if (apkFile.exists()) {
                apkFile.delete()
            }
            if (!tmpFile.renameTo(apkFile)) {
                tmpFile.copyTo(apkFile, overwrite = true)
                tmpFile.delete()
            }
            onProgress(100)
            return apkFile
        } catch (e: Exception) {
            tmpFile.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Launches Android's package installer UI for the downloaded APK.
     */
    fun launchInstaller(context: Context, apkFile: File) {
        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
    }
}
