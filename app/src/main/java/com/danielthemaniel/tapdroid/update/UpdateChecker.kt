package com.danielthemaniel.tapdroid.update

import android.content.Context
import com.danielthemaniel.tapdroid.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val version: String,
    val tag: String,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long,
    val pageUrl: String,
)

/**
 * Checks GitHub releases of [BuildConfig.UPDATE_REPO] for a newer version, downloads the APK and
 * hands it to [Installer]. Only stable (non pre-release) releases are offered.
 */
object UpdateChecker {
    sealed class State {
        data object Idle : State()
        data object Checking : State()
        data class UpToDate(val latest: String) : State()
        data class Available(val info: UpdateInfo) : State()
        data class Downloading(val info: UpdateInfo, val progress: Float) : State()
        data class Installing(val info: UpdateInfo) : State()
        data class Failed(val message: String, val info: UpdateInfo? = null) : State()
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    /** Set when the user dismisses a version, so the banner stays away until the next one. */
    private const val PREFS = "updates"
    private const val AUTO_INTERVAL_MS = 12 * 60 * 60 * 1000L
    private val json = Json { ignoreUnknownKeys = true }

    val currentVersion: String get() = BuildConfig.VERSION_NAME
    val releasesPage: String get() = "https://github.com/${BuildConfig.UPDATE_REPO}/releases"

    fun dismissedVersion(ctx: Context): String? = ctx.getSharedPreferences(PREFS, 0).getString("dismissed", null)
    fun dismiss(ctx: Context, version: String) = ctx.getSharedPreferences(PREFS, 0).edit().putString("dismissed", version).apply()

    /** Checks if [force] or the last check is older than 12 h. */
    suspend fun check(ctx: Context, force: Boolean) {
        val prefs = ctx.getSharedPreferences(PREFS, 0)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("lastCheck", 0) < AUTO_INTERVAL_MS) return
        if (_state.value is State.Checking || _state.value is State.Downloading || _state.value is State.Installing) return
        _state.value = State.Checking
        _state.value = try {
            val info = fetchLatest()
            prefs.edit().putLong("lastCheck", now).apply()
            if (info != null && isNewer(info.version, currentVersion)) State.Available(info)
            else State.UpToDate(info?.version ?: currentVersion)
        } catch (e: Exception) {
            if (force) State.Failed("Couldn't check for updates: ${e.message ?: e.javaClass.simpleName}") else State.Idle
        }
    }

    private suspend fun fetchLatest(): UpdateInfo? = withContext(Dispatchers.IO) {
        val conn = URL("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest").openConnection() as HttpURLConnection
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "TapDroid/${BuildConfig.VERSION_NAME}")
        conn.connectTimeout = 10_000
        conn.readTimeout = 15_000
        try {
            when (conn.responseCode) {
                404 -> return@withContext null // no releases yet
                in 200..299 -> {}
                else -> throw IllegalStateException("GitHub answered ${conn.responseCode}")
            }
            parseRelease(json.parseToJsonElement(conn.inputStream.bufferedReader().readText()).jsonObject)
        } finally {
            conn.disconnect()
        }
    }

    fun parseRelease(o: JsonObject): UpdateInfo? {
        val tag = o["tag_name"]?.jsonPrimitive?.content ?: return null
        val asset = o["assets"]?.jsonArray?.map { it.jsonObject }
            ?.firstOrNull { it["name"]?.jsonPrimitive?.content?.endsWith(".apk") == true } ?: return null
        return UpdateInfo(
            version = tag.removePrefix("v"),
            tag = tag,
            notes = o["body"]?.jsonPrimitive?.content.orEmpty().trim(),
            apkUrl = asset["browser_download_url"]?.jsonPrimitive?.content ?: return null,
            apkSize = asset["size"]?.jsonPrimitive?.longOrNull ?: -1,
            pageUrl = o["html_url"]?.jsonPrimitive?.content ?: releasesPage,
        )
    }

    /** True when [candidate] is a higher version than [current] ("1.2.10" > "1.2.9"; "1.0.0" > "1.0.0-beta"). */
    fun isNewer(candidate: String, current: String): Boolean = compare(candidate, current) > 0

    fun compare(a: String, b: String): Int {
        fun split(v: String): Pair<List<Int>, String?> {
            val clean = v.trim().removePrefix("v")
            val main = clean.substringBefore('-')
            val pre = clean.substringAfter('-', "").ifEmpty { null }
            return main.split('.').map { it.toIntOrNull() ?: 0 } to pre
        }
        val (na, pa) = split(a)
        val (nb, pb) = split(b)
        for (i in 0 until maxOf(na.size, nb.size)) {
            val d = (na.getOrElse(i) { 0 }).compareTo(nb.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return when {
            pa == null && pb == null -> 0
            pa == null -> 1
            pb == null -> -1
            else -> pa.compareTo(pb)
        }
    }

    /** Downloads the APK and starts the system install prompt. */
    suspend fun downloadAndInstall(ctx: Context, info: UpdateInfo) {
        try {
            val file = withContext(Dispatchers.IO) { download(ctx, info) }
            _state.value = State.Installing(info)
            Installer.install(ctx, file)
        } catch (e: Exception) {
            _state.value = State.Failed("Update failed: ${e.message ?: e.javaClass.simpleName}", info)
        }
    }

    private fun download(ctx: Context, info: UpdateInfo): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "TapDroid-${info.version}.apk")
        _state.value = State.Downloading(info, 0f)
        val conn = URL(info.apkUrl).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "TapDroid/${BuildConfig.VERSION_NAME}")
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("Download answered ${conn.responseCode}")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: info.apkSize
            conn.inputStream.use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(1 shl 16)
                    var done = 0L
                    var lastPct = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastPct) { lastPct = pct; _state.value = State.Downloading(info, done.toFloat() / total) }
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        return out
    }

    /** Called by the install receiver with the final outcome. */
    fun onInstallResult(success: Boolean, message: String?) {
        val info = (_state.value as? State.Installing)?.info
        _state.value = if (success) State.Idle else State.Failed(message ?: "Install was cancelled", info)
    }

    fun reset() { _state.value = State.Idle }
}
