package com.indika.tvlauncher

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.drawable.Drawable
import android.os.Build

data class AppEntry(
    val key: String,
    val label: String,
    val banner: Drawable?,
    val icon: Drawable?,
    val launchIntent: Intent,
    val hidden: Boolean,
)

/** Finds the installed TV apps and remembers the order and hidden apps you choose. */
class AppRepository(private val ctx: Context) {

    private val prefs = ctx.getSharedPreferences("apps", Context.MODE_PRIVATE)

    fun load(includeHidden: Boolean): List<AppEntry> {
        val pm = ctx.packageManager
        val hidden = hiddenSet()
        val found = LinkedHashMap<String, AppEntry>()

        fun scan(category: String, userAppsOnly: Boolean) {
            for (ri in query(pm, Intent(Intent.ACTION_MAIN).addCategory(category))) {
                val ai = ri.activityInfo ?: continue
                val pkg = ai.packageName
                if (pkg == ctx.packageName || found.containsKey(pkg)) continue
                val appInfo = ai.applicationInfo
                if (userAppsOnly && appInfo != null &&
                    (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                ) continue
                val isHidden = pkg in hidden
                if (isHidden && !includeHidden) continue

                val launch = Intent(Intent.ACTION_MAIN)
                    .addCategory(category)
                    .setClassName(pkg, ai.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)

                val banner = ai.loadBanner(pm) ?: appInfo?.loadBanner(pm)
                found[pkg] = AppEntry(
                    key = pkg,
                    label = ri.loadLabel(pm).toString(),
                    banner = banner,
                    icon = ri.loadIcon(pm),
                    launchIntent = launch,
                    hidden = isHidden,
                )
            }
        }

        // TV apps first, then phone-style apps you sideloaded yourself.
        scan(Intent.CATEGORY_LEANBACK_LAUNCHER, userAppsOnly = false)
        scan(Intent.CATEGORY_LAUNCHER, userAppsOnly = true)

        // SmartTube's tile wears the banner of the YouTube app installed on this TV.
        val tubePkg = HomeButtonService.smartTubeIntent(ctx)?.component?.packageName
        val tube = tubePkg?.let { found[it] }
        if (tube != null) {
            val ytBanner = youTubeBanner(pm)
            if (ytBanner != null) found[tube.key] = tube.copy(banner = ytBanner)
        }

        val rank = savedOrder().withIndex().associate { it.value to it.index }
        return found.values.sortedWith(
            compareBy<AppEntry>({ rank[it.key] ?: Int.MAX_VALUE }, { it.label.lowercase() })
        )
    }

    fun saveOrder(keys: List<String>) {
        // Keep hidden apps' positions too, so un-hiding puts them back where they were.
        val old = savedOrder().filter { it !in keys }
        prefs.edit().putString(KEY_ORDER, (keys + old).joinToString(",")).apply()
    }

    fun setHidden(key: String, hide: Boolean) {
        val set = hiddenSet().toMutableSet()
        if (hide) set.add(key) else set.remove(key)
        prefs.edit().putStringSet(KEY_HIDDEN, set).apply()
    }

    /** YouTube's banner, also when the YouTube app is switched off. */
    @Suppress("DEPRECATION")
    private fun youTubeBanner(pm: PackageManager): Drawable? = try {
        val query = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            .setPackage(HomeButtonService.YOUTUBE)
        val ai = pm.queryIntentActivities(query, PackageManager.MATCH_DISABLED_COMPONENTS).firstOrNull()?.activityInfo
        ai?.loadBanner(pm)
            ?: pm.getApplicationInfo(HomeButtonService.YOUTUBE, PackageManager.MATCH_DISABLED_COMPONENTS).loadBanner(pm)
    } catch (_: Exception) {
        null
    }

    private fun savedOrder(): List<String> =
        prefs.getString(KEY_ORDER, "").orEmpty().split(",").filter { it.isNotBlank() }

    private fun hiddenSet(): Set<String> = prefs.getStringSet(KEY_HIDDEN, emptySet()) ?: emptySet()

    private fun query(pm: PackageManager, intent: Intent): List<ResolveInfo> =
        if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            queryLegacy(pm, intent)
        }

    @Suppress("DEPRECATION")
    private fun queryLegacy(pm: PackageManager, intent: Intent): List<ResolveInfo> =
        pm.queryIntentActivities(intent, 0)

    private companion object {
        const val KEY_ORDER = "order"
        const val KEY_HIDDEN = "hidden"
    }
}
