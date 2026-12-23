package com.indika.tvlauncher

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Updates the launcher from the TV, no computer needed. GitHub publishes version.json
 * next to tv-launcher.apk with every build; when it's newer than this copy, the
 * launcher offers the update, downloads it, and hands it to Android's own installer,
 * which asks "Install?" on the TV.
 */
object Updater {
    private const val TAG = "FamilyHome"
    private const val BASE = "https://github.com/iamarasinghe96/tv-launcher/releases/download/latest/"
    private const val LIVE_TV = "com.indika.livetv"
    private const val CHECK_EVERY_MS = 6 * 60 * 60_000L

    class Latest(val code: Int, val name: String)

    fun currentCode(c: Context): Int = try {
        val info = c.packageManager.getPackageInfo(c.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else @Suppress("DEPRECATION") info.versionCode
    } catch (_: Exception) {
        0
    }

    fun currentName(c: Context): String = try {
        c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: ""
    } catch (_: Exception) {
        ""
    }

    private fun prefs(c: Context) = c.getSharedPreferences("updates", Context.MODE_PRIVATE)

    /** The newer version on GitHub, or null. Checks at most every few hours unless [force]. Off the main thread. */
    fun check(c: Context, force: Boolean = false): Latest? {
        val p = prefs(c)
        val now = System.currentTimeMillis()
        if (!force && p.contains("live_code") && now - p.getLong("checked_at", 0) < CHECK_EVERY_MS) {
            val code = p.getInt("latest_code", 0)
            return if (code > currentCode(c)) Latest(code, p.getString("latest_name", "") ?: "") else null
        }
        return try {
            val body = get(BASE + "version.json").toString(Charsets.UTF_8)
            val o = JSONObject(body)
            val latest = Latest(o.getInt("versionCode"), o.optString("versionName"))
            p.edit().putLong("checked_at", now).putInt("latest_code", latest.code)
                .putInt("live_code", o.optInt("liveTvCode")).putString("live_name", o.optString("liveTvName"))
                .putString("latest_name", latest.name).apply()
            if (latest.code > currentCode(c)) latest else null
        } catch (e: Exception) {
            Log.w(TAG, "update check failed", e)
            null
        }
    }

    /** A newer Live TV than the one on this TV, as of the last [check]. Null when it isn't installed. */
    fun liveTv(c: Context): Latest? {
        val p = prefs(c)
        val code = p.getInt("live_code", 0)
        val have = try {
            val info = c.packageManager.getPackageInfo(LIVE_TV, 0)
            if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else @Suppress("DEPRECATION") info.versionCode
        } catch (_: Exception) {
            return null
        }
        return if (code > have) Latest(code, p.getString("live_name", "") ?: "") else null
    }

    /** Downloads the new launcher and asks Android to install it. Off the main thread. */
    fun install(c: Context): Boolean {
        return try {
            val apk = File(c.cacheDir, "update.apk")
            apk.writeBytes(get(BASE + "tv-launcher.apk"))
            commit(c, apk, c.packageName)
            apk.delete()
            true
        } catch (e: Exception) {
            Log.w(TAG, "update failed", e)
            false
        }
    }

    fun installLiveTv(c: Context) = installExtra(c, "live-tv.apk", LIVE_TV)

    /** Downloads one of our other apps from the same release and asks Android to install it. Off the main thread. */
    private fun installExtra(c: Context, file: String, pkg: String): String? {
        val apk = File(c.cacheDir, file)
        return try {
            apk.writeBytes(get(BASE + file))
            commit(c, apk, pkg)
            null
        } catch (e: Exception) {
            Log.w(TAG, "couldn't download $file", e)
            "Couldn't download it. Check the TV's internet and try again."
        } finally {
            apk.delete()
        }
    }

    /** Hands [apk] to Android's installer, which asks before installing. */
    private fun commit(c: Context, apk: File, pkg: String) {
        val installer = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(pkg)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(c, 7, Intent(c, Result::class.java), flags)
            session.commit(pi.intentSender)
        }
    }

    private fun get(url: String): ByteArray {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 60_000
            instanceFollowRedirects = true
        }
        try {
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    /** Android's installer reports back here; the first time it needs you to press Install. */
    class Result : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    val confirm = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                    c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                PackageInstaller.STATUS_SUCCESS -> Toast.makeText(c, "Installed", Toast.LENGTH_LONG).show()
                PackageInstaller.STATUS_FAILURE_CONFLICT -> Toast.makeText(
                    c, "Another copy of this app is on the TV. Uninstall it, then try again.", Toast.LENGTH_LONG,
                ).show()
                else -> Toast.makeText(
                    c,
                    "Didn't install: " + (i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown"),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }
}
