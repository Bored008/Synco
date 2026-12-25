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
import org.json.JSONArray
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
    private const val DEFAULT_RELEASE_NOTES = "Bug fixes and performance improvements."
    private const val MAX_RELEASE_BULLETS = 6
    private const val RELEASES_LIST_API_URL =
        "https://api.github.com/repos/Bored008/Synco/releases?per_page=8"
    private val SHA_REGEX = Regex("\\b([0-9a-fA-F]{40})\\b")
    private val ANDROID_SHA_REGEX = Regex("(?im)^\\s*(?:[-*]\\s*)?Android-SHA:\\s*([0-9a-fA-F]{40})\\b")
    private val ANDROID_VERSION_REGEX = Regex("(?im)^\\s*(?:[-*]\\s*)?Android-Version:\\s*(v?[0-9]+(?:\\.[0-9]+)*)\\b")
    private val BOILERPLATE_LINE_REGEX = Regex(
        "^\\s*(?:[-*•]\\s*)?(?:\\*\\*)?(?:commit|sha|git\\s+sha|build\\s+sha|android-sha|android-version|desktop-sha|desktop-version|full\\s+changelog)(?:\\*\\*)?\\s*:.*$",
        RegexOption.IGNORE_CASE,
    )
    private val MARKDOWN_HEADER_REGEX = Regex("^#{1,6}\\s+.*$")
    private val LEADING_BULLET_REGEX = Regex("^[-*•+]\\s+")
    private val LEADING_SHA_REGEX = Regex("^`?[0-9a-fA-F]{7,40}`?\\s*[-:]?\\s*")
    private val DEV_COMMIT_PREFIX_REGEX = Regex(
        "^(?:chore|ci|build|refactor|test|docs|style|perf)(?:\\([^)]*\\))?!?\\s*:",
        RegexOption.IGNORE_CASE,
    )
    private val USER_COMMIT_PREFIX_REGEX = Regex(
        "^(?:feat|fix)(?:\\([^)]*\\))?!?\\s*:\\s*",
        RegexOption.IGNORE_CASE,
    )
    private val TECHNICAL_LINE_REGEX = Regex(
        listOf(
            "arm64-v8a",
            "armeabi-v7a",
            "x86_64",
            "libopus",
            "\\boboe\\b",
            "archived build from",
            "automatically updated from",
            "version\\s+`?v\\d",
            "latest synco update for android",
            "for android\\.\\s*see the changes below",
            "made their first contribution",
        ).joinToString("|"),
        RegexOption.IGNORE_CASE,
    )
    private val BY_USER_IN_URL_REGEX = Regex(
        "\\s+by\\s+@[^\\s]+\\s+in\\s+https?://\\S+.*$",
        RegexOption.IGNORE_CASE,
    )
    private val URL_REGEX = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
    private val PR_REF_REGEX = Regex("\\s*\\(#\\d+\\)|(?:^|\\s)#\\d+\\b")
    private val INLINE_SHA_REGEX = Regex(
        "\\b[0-9a-fA-F]{40}\\b|`[0-9a-fA-F]{7,39}`|\\b(?=[0-9a-fA-F]*\\d)[0-9a-fA-F]{7,39}\\b",
    )
    private val EMPTY_PARENS_REGEX = Regex("\\(\\s*\\)")
    private val MULTI_SPACE_REGEX = Regex("\\s{2,}")

    data class ReleaseEntry(
        val version: String,
        val notes: String,
        val publishedAt: String,
    )

    data class UpdateInfo(
        val remoteSha: String,
        val downloadUrl: String,
        val sizeBytes: Long,
        val publishedAt: String,
        val version: String = "",
        val releaseNotes: String = "",
        val previousReleases: List<ReleaseEntry> = emptyList(),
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
     * Checks the rolling `latest` GitHub Release as the authoritative source for the newest commit
     * SHA and APK asset, then fetches recent versioned releases for readable What's New notes when
     * an update is available. Safe to call from a background thread.
     */
    fun checkForUpdate(
        currentSha: String = BuildConfig.GIT_SHA,
        apiUrl: String = RELEASES_LIST_API_URL,
        fallbackApiUrl: String = BuildConfig.UPDATE_RELEASE_API_URL,
    ): UpdateInfo? {
        if (currentSha.isBlank()) {
            Log.d(TAG, "Skipping update check: BuildConfig.GIT_SHA is empty")
            return null
        }

        val latestPayload = fallbackApiUrl
            .takeIf { it.isNotBlank() }
            ?.let(::fetchJsonPayload)
        if (latestPayload != null) {
            val latestInfo = runCatching {
                parseSingleRelease(JSONObject(latestPayload.trimStart()), currentSha)
            }.onFailure { e ->
                Log.w(TAG, "Failed to parse latest release from $fallbackApiUrl: ${e.message}")
            }
            if (latestInfo.isSuccess) {
                val base = latestInfo.getOrNull() ?: return null
                val historyPayload = apiUrl.takeIf { it.isNotBlank() }?.let(::fetchJsonPayload)
                val entries = historyPayload?.let { payload ->
                    runCatching { parseVersionedEntries(JSONArray(payload.trimStart())) }
                        .onFailure { e ->
                            Log.w(TAG, "Failed to parse release history from $apiUrl: ${e.message}")
                        }
                        .getOrDefault(emptyList())
                }.orEmpty()
                val newest = entries.firstOrNull()
                val previous = if (entries.size > 1) entries.drop(1) else emptyList()
                return base.copy(
                    version = newest?.version ?: base.version,
                    releaseNotes = newest?.notes ?: base.releaseNotes,
                    previousReleases = previous,
                )
            }
        }

        val listPayload = apiUrl.takeIf { it.isNotBlank() }?.let(::fetchJsonPayload) ?: return null
        return runCatching {
            parseReleasesArray(JSONArray(listPayload.trimStart()), currentSha)
        }.onFailure { e ->
            Log.w(TAG, "Failed to parse release list from $apiUrl: ${e.message}")
        }.getOrNull()
    }

    private fun fetchJsonPayload(apiUrl: String): String? {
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
                Log.w(TAG, "GitHub release check ($apiUrl) returned HTTP $status")
                return null
            }
            connection.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to fetch updates from $apiUrl: ${e.message}")
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun parseVersionedEntries(releases: JSONArray): List<ReleaseEntry> {
        val entries = mutableListOf<ReleaseEntry>()
        for (i in 0 until releases.length()) {
            val release = releases.optJSONObject(i) ?: continue
            if (release.optBoolean("draft", false)) continue
            if (release.optBoolean("prerelease", false)) continue
            val tag = release.optString("tag_name", "").trim()
            if (tag.isEmpty() || tag.equals("latest", ignoreCase = true)) continue
            entries.add(
                ReleaseEntry(
                    version = tag,
                    notes = cleanReleaseNotes(release.optString("body", "")),
                    publishedAt = release.optString("published_at", ""),
                ),
            )
        }
        return entries
    }

    private fun parseReleasesArray(releases: JSONArray, currentSha: String): UpdateInfo? {
        var latestRelease: JSONObject? = null
        val versionedReleases = mutableListOf<JSONObject>()

        for (i in 0 until releases.length()) {
            val release = releases.optJSONObject(i) ?: continue
            if (release.optBoolean("draft", false)) continue
            val tag = release.optString("tag_name", "").trim()
            if (tag.equals("latest", ignoreCase = true)) {
                if (latestRelease == null) latestRelease = release
            } else if (!release.optBoolean("prerelease", false)) {
                versionedReleases.add(release)
            }
        }

        val primary = latestRelease ?: versionedReleases.firstOrNull() ?: return null
        val primaryBody = primary.optString("body", "")
        val remoteSha = extractAndroidSha(primaryBody) ?: return null
        if (remoteSha.equals(currentSha, ignoreCase = true)) {
            return null
        }

        val (downloadUrl, sizeBytes) = extractApkAsset(primary) ?: return null
        val entries = parseVersionedEntries(releases)
        val newest = entries.firstOrNull()
        val previous = if (entries.size > 1) entries.drop(1) else emptyList()

        return UpdateInfo(
            remoteSha = remoteSha,
            downloadUrl = downloadUrl,
            sizeBytes = sizeBytes,
            publishedAt = primary.optString("published_at", ""),
            version = extractAndroidVersion(primaryBody) ?: newest?.version.orEmpty(),
            releaseNotes = newest?.notes ?: cleanReleaseNotes(primaryBody),
            previousReleases = previous,
        )
    }

    private fun parseSingleRelease(json: JSONObject, currentSha: String): UpdateInfo? {
        val body = json.optString("body", "")
        val remoteSha = extractAndroidSha(body) ?: return null
        if (remoteSha.equals(currentSha, ignoreCase = true)) {
            return null
        }
        val (downloadUrl, sizeBytes) = extractApkAsset(json) ?: return null
        val tag = json.optString("tag_name", "").trim()
        val version = extractAndroidVersion(body) ?: if (tag.equals("latest", ignoreCase = true)) "" else tag
        return UpdateInfo(
            remoteSha = remoteSha,
            downloadUrl = downloadUrl,
            sizeBytes = sizeBytes,
            publishedAt = json.optString("published_at", ""),
            version = version,
            releaseNotes = cleanReleaseNotes(body),
        )
    }

    private fun extractAndroidSha(body: String): String? =
        ANDROID_SHA_REGEX.find(body)?.groupValues?.getOrNull(1)
            ?: SHA_REGEX.find(body)?.groupValues?.getOrNull(1)

    private fun extractAndroidVersion(body: String): String? =
        ANDROID_VERSION_REGEX.find(body)?.groupValues?.getOrNull(1)

    private fun extractApkAsset(json: JSONObject): Pair<String, Long>? {
        val assets = json.optJSONArray("assets") ?: return null
        var chosenUrl: String? = null
        var chosenSize = 0L
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name", "")
            val url = asset.optString("browser_download_url", "")
            if (url.isBlank()) continue
            if (name.equals(APK_ASSET_NAME, ignoreCase = true)) {
                return url to asset.optLong("size", 0L)
            }
            if (chosenUrl == null && name.endsWith(".apk", ignoreCase = true)) {
                chosenUrl = url
                chosenSize = asset.optLong("size", 0L)
            }
        }
        return chosenUrl?.let { it to chosenSize }
    }

    private fun cleanReleaseNotes(raw: String): String {
        if (raw.isBlank()) return DEFAULT_RELEASE_NOTES
        val bullets = mutableListOf<String>()
        val seen = mutableSetOf<String>()

        for (rawLine in raw.lineSequence()) {
            if (bullets.size >= MAX_RELEASE_BULLETS) break
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue
            if (MARKDOWN_HEADER_REGEX.matches(trimmed)) continue
            if (BOILERPLATE_LINE_REGEX.matches(trimmed)) continue
            if (TECHNICAL_LINE_REGEX.containsMatchIn(trimmed)) continue

            var line = trimmed
                .replace(LEADING_BULLET_REGEX, "")
                .replace(LEADING_SHA_REGEX, "")
                .replace("**", "")
                .replace("__", "")
                .trim()

            if (line.isEmpty()) continue
            if (DEV_COMMIT_PREFIX_REGEX.containsMatchIn(line)) continue

            line = line
                .replace(USER_COMMIT_PREFIX_REGEX, "")
                .replace(BY_USER_IN_URL_REGEX, "")
                .replace(URL_REGEX, "")
                .replace(PR_REF_REGEX, "")
                .replace(INLINE_SHA_REGEX, "")
                .replace("`", "")
                .replace(EMPTY_PARENS_REGEX, "")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
                .trimStart('-', ':', '–', '—', ',', ' ')
                .trimEnd('-', ':', '–', '—', ',', ' ')

            if (line.isEmpty()) continue
            val formatted = line.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(java.util.Locale.ROOT) else it.toString()
            }
            if (seen.add(formatted.lowercase(java.util.Locale.ROOT))) {
                bullets.add("• $formatted")
            }
        }

        return if (bullets.isEmpty()) DEFAULT_RELEASE_NOTES else bullets.joinToString("\n")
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
            .setContentText("Synco ${info.version.ifBlank { info.shortSha }} (${info.formattedSizeMb}) is ready to install.")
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
