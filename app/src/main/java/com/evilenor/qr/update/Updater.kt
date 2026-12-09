// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
package com.evilenor.qr.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.evilenor.qr.QrShareProvider
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Self-updater backed by GitHub Releases, same as LiteDocs. The only network requests the app
 * ever makes are the release check and the APK download itself.
 */
object Updater {

    private const val REPO = "Evilenor/LiteQR"
    private const val API_BASE = "https://api.github.com/repos/$REPO/releases"
    private const val DL_BASE = "https://github.com/$REPO/releases/download"
    private const val APK_NAME = "LiteQR.apk"
    private const val UA = "LiteQR-Updater"
    private const val MAX_APK_BYTES = 20L * 1024 * 1024

    class Info(
        val version: String,
        val notes: String,
        val apkUrl: String,
        val size: Long,
        val sha256: String?,
        val pageUrl: String
    )

    class Cancelled : IOException("cancelled")

    // ---- persistence: what we know about a pending update survives restarts ----

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("liteqr", Context.MODE_PRIVATE)

    /** Downloaded updates live here, away from any cache clean-ups. */
    fun updateDir(ctx: Context): File = File(ctx.filesDir, "update").apply { mkdirs() }

    fun savePending(ctx: Context, i: Info) {
        prefs(ctx).edit()
            .putString("upd_ver", i.version).putString("upd_notes", i.notes)
            .putString("upd_url", i.apkUrl).putLong("upd_size", i.size)
            .putString("upd_sha", i.sha256).putString("upd_page", i.pageUrl)
            .apply()
    }

    fun loadPending(ctx: Context): Info? {
        val p = prefs(ctx)
        val v = p.getString("upd_ver", null) ?: return null
        val url = p.getString("upd_url", null) ?: return null
        return Info(
            version = v, notes = p.getString("upd_notes", "") ?: "", apkUrl = url,
            size = p.getLong("upd_size", -1), sha256 = p.getString("upd_sha", null),
            pageUrl = p.getString("upd_page", "") ?: ""
        )
    }

    fun clearPending(ctx: Context) {
        prefs(ctx).edit().remove("upd_ver").remove("upd_notes").remove("upd_url")
            .remove("upd_size").remove("upd_sha").remove("upd_page").apply()
    }

    /** The APK we already downloaded for [info], if it is still there and still valid. Otherwise null. */
    @Suppress("DEPRECATION")
    fun readyFile(ctx: Context, info: Info): File? {
        val f = File(updateDir(ctx), "LiteQR-${info.version}.apk")
        if (!f.isFile) return null
        if (info.size > 0 && f.length() != info.size) { f.delete(); return null }
        @Suppress("DEPRECATION")
        val pi = ctx.packageManager.getPackageArchiveInfo(f.path, 0)
        // Newer means a higher version name, or the same name with a higher version code
        // (a rebuild). Anything else is stale.
        val nameCmp = compare(pi?.versionName ?: "0", installedVersion(ctx))
        val codeCmp = (pi?.versionCode ?: 0).compareTo(installedVersionCode(ctx))
        if (pi == null || pi.packageName != ctx.packageName ||
            nameCmp < 0 || (nameCmp == 0 && codeCmp <= 0)
        ) { f.delete(); return null }
        // A cached file is only trusted if its checksum still matches what the release said.
        if (info.sha256 != null && sha256Of(f) != info.sha256) { f.delete(); return null }
        return f
    }

    private fun sha256Of(f: File): String? = try {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(32 * 1024)
            var n = input.read(buf)
            while (n >= 0) { md.update(buf, 0, n); n = input.read(buf) }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    } catch (_: Exception) {
        null
    }

    /** After an update was installed: forget it and delete leftover files for versions we already have. */
    fun cleanup(ctx: Context) {
        val cur = installedVersion(ctx)
        val p = loadPending(ctx)
        if (p != null && compare(p.version, cur) <= 0) clearPending(ctx)
        updateDir(ctx).listFiles()?.forEach { f ->
            val v = f.name.removePrefix("LiteQR-").removeSuffix(".part").removeSuffix(".apk")
            if (compare(v, cur) <= 0) f.delete()
        }
    }

    fun installedVersion(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0"
    } catch (_: Exception) {
        "0"
    }

    @Suppress("DEPRECATION")
    fun installedVersionCode(ctx: Context): Int = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode
    } catch (_: Exception) {
        0
    }

    /**
     * Returns release info if a newer build than the installed one exists, otherwise null. Throws on network errors.
     *
     * Built to keep working when things go wrong:
     *  1. The newest tag comes from the redirect of the public "releases/latest" page: a few hundred bytes, and
     *     it does not use the GitHub API quota (which is shared by everyone behind the same IP address).
     *  2. Only when that tag is newer, the release details (notes, size, checksum) are fetched from the API.
     *  3. If the API is unavailable, the standard asset address and its .sha256 file are used instead.
     *  4. If the redirect itself fails, the API alone is tried.
     */
    fun check(ctx: Context): Info? {
        val installed = installedVersion(ctx)
        val tag = try { latestTag() } catch (_: IOException) { null }
        if (tag == null) return checkViaApi("$API_BASE/latest", installed)
        val version = tag.removePrefix("v").removePrefix("V")
        if (version.isEmpty() || compare(version, installed) <= 0) return null
        val viaApi = try { checkViaApi("$API_BASE/tags/$tag", installed) } catch (_: IOException) { null }
        if (viaApi != null) return viaApi
        return Info(
            version = version,
            notes = "",
            apkUrl = "$DL_BASE/$tag/$APK_NAME",
            size = -1,
            sha256 = fetchSha256("$DL_BASE/$tag/$APK_NAME.sha256"),
            pageUrl = "https://github.com/$REPO/releases/tag/$tag"
        )
    }

    /** The tag of the newest published release, read from where "releases/latest" redirects to. */
    private fun latestTag(): String {
        val c = open("https://github.com/$REPO/releases/latest")
        try {
            c.instanceFollowRedirects = false
            c.requestMethod = "HEAD"
            val code = c.responseCode
            val where = c.getHeaderField("Location")
            if (code !in 300..399 || where == null) throw IOException("HTTP $code")
            val tag = Uri.decode(where.substringAfterLast("/tag/", ""))
            if (tag.isEmpty() || tag.contains('/')) throw IOException("No release")
            return tag
        } finally {
            c.disconnect()
        }
    }

    private fun checkViaApi(url: String, installed: String): Info? {
        val c = open(url)
        try {
            c.setRequestProperty("Accept", "application/vnd.github+json")
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            val j = try {
                JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            } catch (e: JSONException) {
                throw IOException("Bad release data", e)
            }
            if (j.optBoolean("draft") || j.optBoolean("prerelease")) return null
            val tagName = j.optString("tag_name")
            val tag = tagName.removePrefix("v").removePrefix("V")
            if (tag.isEmpty() || compare(tag, installed) <= 0) return null
            val assets = j.optJSONArray("assets") ?: return null
            // Prefer the exact release asset; any other .apk is only a fallback.
            var firstApk: org.json.JSONObject? = null
            var exactApk: org.json.JSONObject? = null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name")
                if (!name.endsWith(".apk", ignoreCase = true)) continue
                if (firstApk == null) firstApk = a
                if (name == APK_NAME) { exactApk = a; break }
            }
            val a = exactApk ?: firstApk ?: return null
            val digest = a.optString("digest", "")
            val apk = a.getString("browser_download_url")
            return Info(
                version = tag,
                notes = j.optString("body", "").trim(),
                apkUrl = apk,
                size = a.optLong("size", -1),
                sha256 = if (digest.startsWith("sha256:")) digest.substring(7).lowercase()
                else fetchSha256("$apk.sha256"),
                pageUrl = j.optString("html_url")
            )
        } finally {
            c.disconnect()
        }
    }

    /** Reads a "<hex>  name" checksum file. Null when it is missing or not a SHA-256. */
    private fun fetchSha256(url: String): String? = try {
        val c = open(url)
        try {
            if (c.responseCode != 200) null
            else {
                val hex = c.inputStream.bufferedReader().use { it.readText() }.trim().substringBefore(' ').lowercase()
                if (hex.length == 64 && hex.all { it in '0'..'9' || it in 'a'..'f' }) hex else null
            }
        } finally {
            c.disconnect()
        }
    } catch (_: IOException) {
        null
    }

    /** Downloads the APK. Verifies size, SHA-256 and package identity; refuses a download with no checksum. */
    fun download(
        ctx: Context,
        info: Info,
        progress: (done: Long, total: Long) -> Unit,
        cancelled: () -> Boolean
    ): File {
        val dir = updateDir(ctx)
        dir.listFiles()?.forEach {
            if (it.name.endsWith(".part") || (it.name.endsWith(".apk") && it.name != "LiteQR-${info.version}.apk")) it.delete()
        }
        val part = File(dir, "LiteQR-${info.version}.apk.part")
        val out = File(dir, "LiteQR-${info.version}.apk")
        out.delete()
        val md = MessageDigest.getInstance("SHA-256")
        val c = open(info.apkUrl)
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            // URLConnection.contentLengthLong is only available on API 24+, while the
            // app supports API 21. APKs are far below Int.MAX_VALUE, so use the
            // compatible property and keep the updater working on older devices.
            val contentLength = c.contentLength
            val total = if (contentLength > 0) contentLength.toLong() else info.size
            if (total > MAX_APK_BYTES) throw IOException("Unexpectedly large update")
            var done = 0L
            var last = 0L
            c.inputStream.use { input ->
                FileOutputStream(part).use { os ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        if (cancelled()) throw Cancelled()
                        val n = input.read(buf)
                        if (n < 0) break
                        os.write(buf, 0, n)
                        md.update(buf, 0, n)
                        done += n
                        // The size check above only works when the length is known; a
                        // response without one must not stream unbounded into storage.
                        if (done > MAX_APK_BYTES) throw IOException("Unexpectedly large update")
                        val now = System.currentTimeMillis()
                        if (now - last > 120) { last = now; progress(done, total) }
                    }
                }
            }
            progress(done, total)
            if (info.size > 0 && part.length() != info.size) throw IOException("Incomplete download")
        } catch (t: Throwable) {
            part.delete()
            throw t
        } finally {
            c.disconnect()
        }

        val hex = md.digest().joinToString("") { "%02x".format(it) }
        // Fail closed: an update with no checksum to check against is refused, not
        // installed on size and package checks alone. Every release cut by the CI
        // workflow ships a .sha256 file and an API digest, so this never blocks a
        // real update; it only blocks a tampered or half-published one.
        if (info.sha256 == null) {
            part.delete()
            throw IOException("No checksum for this update")
        }
        if (info.sha256 != hex) {
            part.delete()
            throw IOException("Checksum mismatch")
        }
        if (!part.renameTo(out)) throw IOException("Cannot store update")

        // Sanity check: must be this app.
        @Suppress("DEPRECATION")
        val pi = ctx.packageManager.getPackageArchiveInfo(out.path, 0)
        if (pi == null || pi.packageName != ctx.packageName) {
            out.delete()
            throw IOException("Not a LiteQR package")
        }
        return out
    }

    /** True when the system lets this app hand the APK to the package installer. */
    fun canInstall(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    fun unknownSourcesIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))

    fun installIntent(file: File): Intent {
        val uri = QrShareProvider.uriFor(file.name)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /** Numeric dotted-version comparison: 1.10.0 > 1.9.3 > 1.9; a pre-release is lower than its release. */
    fun compare(a: String, b: String): Int {
        val x = a.split('.', '-').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        // Same numbers: "1.4.1-beta" is older than "1.4.1".
        val aPre = a.contains("-")
        val bPre = b.contains("-")
        return when {
            aPre == bPre -> 0
            aPre -> -1
            else -> 1
        }
    }

    private fun open(url: String): HttpURLConnection {
        // The updater only ever talks to GitHub over HTTPS; refuse anything else,
        // including an http URL smuggled in through a redirect or an API response.
        if (URL(url).protocol != "https") throw IOException("Not HTTPS: $url")
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 12_000
        c.readTimeout = 20_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", UA)
        return c
    }
}
