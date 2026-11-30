// language: Kotlin, file: AppUpdateManager.kt, target: Android API 26+
package cz.wolfie.drone.update

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import cz.wolfie.drone.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

data class RemoteUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String = "",
    val builtAt: String = "",
    val commit: String = "",
    val notes: String = ""
)

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class UpToDate(val currentVersionName: String, val currentVersionCode: Int) : UpdateUiState
    data class UpdateAvailable(val info: RemoteUpdateInfo) : UpdateUiState
    data class Downloading(
        val info: RemoteUpdateInfo,
        val progressPercent: Int,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : UpdateUiState
    data class AwaitingInstallPermission(val info: RemoteUpdateInfo, val apkFile: File) : UpdateUiState
    data class ReadyToInstall(val info: RemoteUpdateInfo, val apkFile: File) : UpdateUiState
    data class Error(val message: String) : UpdateUiState
}

/**
 * Self-contained OTA in-app updater backed by GitHub Releases (version.json + consistently signed APK).
 * Explicitly routes HTTP/HTTPS requests over an Internet-capable Network (e.g. LTE/5G or home Wi-Fi)
 * so update checks and downloads work even while the process is bound to the offline 192.168.1.1 drone AP.
 */
class AppUpdateManager(private val context: Context) {

    companion object {
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val MAX_REDIRECT_HOPS = 6

        fun versionMetadataUrl(githubRepo: String = BuildConfig.GITHUB_REPO): String =
            "https://github.com/$githubRepo/releases/latest/download/version.json"

        /**
         * Pure-Kotlin parser for version.json (zero external dependencies; identical behavior in Android & JVM unit tests).
         */
        fun parseVersionJson(rawJson: String): RemoteUpdateInfo? {
            val versionCode = extractJsonInt(rawJson, "versionCode")
                ?: extractJsonInt(rawJson, "buildNumber")
                ?: return null
            val versionName = extractJsonString(rawJson, "versionName")
                ?: extractJsonString(rawJson, "version")
                ?: return null
            val apkUrl = extractJsonString(rawJson, "apkUrl")
                ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                ?: return null

            return RemoteUpdateInfo(
                versionCode = versionCode,
                versionName = versionName,
                apkUrl = apkUrl,
                sha256 = extractJsonString(rawJson, "sha256").orEmpty().lowercase(),
                builtAt = extractJsonString(rawJson, "builtAt").orEmpty(),
                commit = extractJsonString(rawJson, "commit").orEmpty(),
                notes = extractJsonString(rawJson, "notes").orEmpty()
            )
        }

        fun isNewerVersion(remoteVersionCode: Int, localVersionCode: Int = BuildConfig.VERSION_CODE): Boolean =
            remoteVersionCode > localVersionCode

        fun computeSha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        }

        private fun extractJsonString(json: String, key: String): String? {
            val regex = Regex(""""$key"\s*:\s*"((?:\\.|[^"\\])*)"""")
            val match = regex.find(json) ?: return null
            return match.groupValues[1]
                .replace("\\\"", "\"")
                .replace("\\n", "\n")
                .replace("\\/", "/")
                .replace("\\\\", "\\")
                .trim()
        }

        private fun extractJsonInt(json: String, key: String): Int? {
            val regex = Regex(""""$key"\s*:\s*(-?\d+)""")
            val match = regex.find(json) ?: return null
            return match.groupValues[1].toIntOrNull()
        }
    }

    private val appContext = context.applicationContext
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _uiState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val uiState: StateFlow<UpdateUiState> = _uiState.asStateFlow()

    private val _dialogDismissedForVersion = MutableStateFlow(-1)
    val dialogDismissedForVersion: StateFlow<Int> = _dialogDismissedForVersion.asStateFlow()

    private var checkJob: Job? = null
    private var downloadJob: Job? = null

    fun checkForUpdates(silent: Boolean = true) {
        if (downloadJob?.isActive == true || checkJob?.isActive == true) return
        checkJob = scope.launch {
            if (!silent) {
                _uiState.value = UpdateUiState.Checking
            }
            try {
                val internetNetwork = findInternetCapableNetwork()
                if (internetNetwork == null && !hasDefaultInternetRoute()) {
                    if (!silent) {
                        _uiState.value = UpdateUiState.Error("Žádné internetové připojení (odpoj Wi-Fi dronu nebo zapni mobilní data)")
                    }
                    return@launch
                }

                // Append cache-busting query param so CDN never serves stale version.json
                val url = "${versionMetadataUrl()}?t=${System.currentTimeMillis()}"
                val jsonText = openFollowingRedirects(url, internetNetwork).use { conn ->
                    if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                        if (!silent) {
                            _uiState.value = UpdateUiState.UpToDate(
                                BuildConfig.VERSION_NAME,
                                BuildConfig.VERSION_CODE
                            )
                        }
                        return@launch
                    }
                    conn.inputStream.bufferedReader(StandardCharsets.UTF_8).readText()
                }

                val remote = parseVersionJson(jsonText)
                if (remote == null) {
                    if (!silent) {
                        _uiState.value = UpdateUiState.Error("Neplatný formát version.json")
                    }
                    return@launch
                }

                if (isNewerVersion(remote.versionCode, BuildConfig.VERSION_CODE)) {
                    if (silent) {
                        // Reset dismiss if an even newer build appeared
                        if (_dialogDismissedForVersion.value != remote.versionCode) {
                            _dialogDismissedForVersion.value = -1
                        }
                    } else {
                        _dialogDismissedForVersion.value = -1
                    }
                    _uiState.value = UpdateUiState.UpdateAvailable(remote)
                } else if (!silent) {
                    _uiState.value = UpdateUiState.UpToDate(
                        BuildConfig.VERSION_NAME,
                        BuildConfig.VERSION_CODE
                    )
                }
            } catch (e: Exception) {
                if (!silent) {
                    _uiState.value = UpdateUiState.Error("Kontrola aktualizace selhala: ${e.localizedMessage ?: "síťová chyba"}")
                }
            }
        }
    }

    fun startDownloadAndInstall(info: RemoteUpdateInfo) {
        if (downloadJob?.isActive == true) return
        downloadJob = scope.launch {
            _uiState.value = UpdateUiState.Downloading(
                info = info,
                progressPercent = 0,
                downloadedBytes = 0L,
                totalBytes = 0L
            )
            val updatesDir = File(appContext.cacheDir, "updates").apply { mkdirs() }
            val tempFile = File(updatesDir, "Dron-${info.versionCode}.apk.part")
            val finalFile = File(updatesDir, "Dron-update.apk")

            try {
                val internetNetwork = findInternetCapableNetwork()
                openFollowingRedirects(info.apkUrl, internetNetwork).use { conn ->
                    if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                        throw IllegalStateException("HTTP ${conn.responseCode} při stahování APK")
                    }

                    val totalBytes = conn.contentLengthLong.coerceAtLeast(0L)
                    val sha256Digest = MessageDigest.getInstance("SHA-256")
                    var downloaded = 0L
                    var lastEmittedPercent = -1

                    BufferedInputStream(conn.inputStream, 32 * 1024).use { input ->
                        FileOutputStream(tempFile).use { output ->
                            val buf = ByteArray(16 * 1024)
                            while (isActive) {
                                val read = input.read(buf)
                                if (read == -1) break
                                output.write(buf, 0, read)
                                sha256Digest.update(buf, 0, read)
                                downloaded += read

                                val pct = if (totalBytes > 0L) {
                                    ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                } else {
                                    0
                                }
                                if (pct != lastEmittedPercent) {
                                    lastEmittedPercent = pct
                                    _uiState.value = UpdateUiState.Downloading(
                                        info = info,
                                        progressPercent = pct,
                                        downloadedBytes = downloaded,
                                        totalBytes = totalBytes
                                    )
                                }
                            }
                            output.fd.sync()
                        }
                    }

                    val actualSha256 = sha256Digest.digest()
                        .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

                    if (info.sha256.length == 64 && !actualSha256.equals(info.sha256, ignoreCase = true)) {
                        tempFile.delete()
                        throw SecurityException("Nesouhlasí SHA-256 kontrolní součet staženého APK")
                    }
                }

                if (finalFile.exists()) {
                    finalFile.delete()
                }
                if (!tempFile.renameTo(finalFile)) {
                    tempFile.copyTo(finalFile, overwrite = true)
                    tempFile.delete()
                }

                proceedToPackageInstall(info, finalFile)
            } catch (e: Exception) {
                tempFile.delete()
                _uiState.value = UpdateUiState.Error("Stažení APK selhalo: ${e.localizedMessage ?: "chyba přenosu"}")
            }
        }
    }

    fun proceedToPackageInstall(info: RemoteUpdateInfo, apkFile: File) {
        if (!apkFile.exists()) {
            _uiState.value = UpdateUiState.Error("Stažený soubor APK nebyl nalezen")
            return
        }
        if (!appContext.packageManager.canRequestPackageInstalls()) {
            _uiState.value = UpdateUiState.AwaitingInstallPermission(info, apkFile)
            openUnknownSourcesSettings()
            return
        }

        _uiState.value = UpdateUiState.ReadyToInstall(info, apkFile)
        launchPackageInstallerIntent(apkFile)
    }

    /**
     * Automatically resumes installation once the user enables "Install unknown apps" in Settings.
     */
    fun onHostResume() {
        val current = _uiState.value
        if (current is UpdateUiState.AwaitingInstallPermission) {
            if (appContext.packageManager.canRequestPackageInstalls() && current.apkFile.exists()) {
                _uiState.value = UpdateUiState.ReadyToInstall(current.info, current.apkFile)
                launchPackageInstallerIntent(current.apkFile)
            }
        }
    }

    fun dismissDialog() {
        val current = _uiState.value
        when (current) {
            is UpdateUiState.UpdateAvailable -> {
                _dialogDismissedForVersion.value = current.info.versionCode
            }
            is UpdateUiState.UpToDate,
            is UpdateUiState.Error -> {
                _uiState.value = UpdateUiState.Idle
            }
            else -> Unit
        }
    }

    fun reopenUpdatePrompt() {
        _dialogDismissedForVersion.value = -1
        if (_uiState.value !is UpdateUiState.UpdateAvailable &&
            _uiState.value !is UpdateUiState.Downloading &&
            _uiState.value !is UpdateUiState.ReadyToInstall
        ) {
            checkForUpdates(silent = false)
        }
    }

    fun shutdown() {
        scope.cancel()
    }

    private fun openUnknownSourcesSettings() {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private fun launchPackageInstallerIntent(apkFile: File) {
        try {
            val contentUri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(installIntent)
        } catch (e: Exception) {
            _uiState.value = UpdateUiState.Error("Nelze spustit instalátor: ${e.localizedMessage}")
        }
    }

    private fun findInternetCapableNetwork(): Network? {
        return try {
            @Suppress("DEPRECATION")
            val networks = connectivityManager.allNetworks
            networks.firstOrNull { net ->
                val caps = connectivityManager.getNetworkCapabilities(net)
                caps != null &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            } ?: networks.firstOrNull { net ->
                val caps = connectivityManager.getNetworkCapabilities(net)
                caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun hasDefaultInternetRoute(): Boolean {
        return try {
            val active = connectivityManager.activeNetwork ?: return false
            val caps = connectivityManager.getNetworkCapabilities(active) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Follows up to MAX_REDIRECT_HOPS manually so every hop stays pinned to [internetNetwork]
     * (prevents cross-host GitHub -> CDN redirects from falling back to the offline drone Wi-Fi).
     */
    private fun openFollowingRedirects(initialUrl: String, internetNetwork: Network?): HttpURLConnection {
        var currentUrl = URL(initialUrl)
        repeat(MAX_REDIRECT_HOPS) {
            val conn = ((internetNetwork?.openConnection(currentUrl) ?: currentUrl.openConnection()) as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", "WolfieDrone/${BuildConfig.VERSION_NAME}")
                setRequestProperty("Accept", "*/*")
            }
            val code = conn.responseCode
            if (code in intArrayOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("Redirect missing Location header")
                }
                currentUrl = URL(currentUrl, location)
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many HTTP redirects")
    }

    private inline fun <T> HttpURLConnection.use(block: (HttpURLConnection) -> T): T {
        return try {
            block(this)
        } finally {
            disconnect()
        }
    }
}
