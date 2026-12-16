package com.indika.tvlauncher

import android.content.Context
import android.content.pm.PackageManager
import java.io.File
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * READ-ONLY test: can this app talk to TCL's picture service and read the
 * current aspect ratio? It never calls any "set" method.
 * Writes a full report to Android/data/com.indika.tvlauncher/files/aspect-test.txt
 * and returns a short verdict for the screen.
 */
object AspectProbe {

    fun run(context: Context): Pair<String, String> {
        val r = StringBuilder()
        var verdict = "Could not read the aspect ratio (see report)."

        // 1. Is TCL's display library attached to this app?
        val libs = try {
            context.packageManager.getApplicationInfo(
                context.packageName, PackageManager.GET_SHARED_LIBRARY_FILES,
            ).sharedLibraryFiles?.toList().orEmpty()
        } catch (t: Throwable) { r.appendLine("libs error: $t"); emptyList() }
        r.appendLine("== Shared libraries given to the app ==")
        libs.forEach { r.appendLine(it) }

        // 2. List the classes inside them.
        val classNames = mutableListOf<String>()
        for (lib in libs) {
            try {
                @Suppress("DEPRECATION")
                val dex = dalvik.system.DexFile(lib)
                val e = dex.entries()
                while (e.hasMoreElements()) {
                    val n = e.nextElement()
                    if (n.startsWith("com.tcl.tv.display")) classNames += n
                }
            } catch (t: Throwable) { r.appendLine("dex $lib: $t") }
        }
        r.appendLine("== Classes ==")
        classNames.forEach { r.appendLine(it) }

        // 3. Show the useful methods and try the read-only getters.
        val loader = context.classLoader
        for (cn in classNames) {
            val cls = try { Class.forName(cn, false, loader) } catch (t: Throwable) {
                r.appendLine("load $cn: $t"); continue
            }
            val methods = try { cls.declaredMethods.toList() } catch (t: Throwable) { emptyList() }
            val interesting = methods.filter {
                val n = it.name.lowercase()
                "aspect" in n || "instance" in n || "zoom" in n || "autoformat" in n ||
                    "windowid" in n || "displaymode" in n
            }
            if (interesting.isEmpty()) continue
            r.appendLine("-- $cn")
            interesting.forEach { r.appendLine("   " + it.toGenericString()) }

            val get = interesting.firstOrNull { it.name == "getAspectRatio" } ?: continue
            val inst = instanceOf(cls, context, r) ?: if (Modifier.isStatic(get.modifiers)) null else continue
            val v = tryGetter(get, inst, r)
            if (v != null) verdict = "READ OK: current aspect ratio = $v  (via ${cls.simpleName})"
        }

        // 4. Raw service handle, for the record.
        try {
            val sm = Class.forName("android.os.ServiceManager")
            val b = sm.getMethod("getService", String::class.java).invoke(null, "tcl_tv_display")
            r.appendLine("== tcl_tv_display binder: ${b ?: "null (blocked)"}")
        } catch (t: Throwable) { r.appendLine("== binder lookup: $t") }

        r.insert(0, "Verdict: $verdict\n\n")
        try {
            val f = File(context.getExternalFilesDir(null), "aspect-test.txt")
            f.writeText(r.toString())
        } catch (_: Throwable) { }
        return verdict to r.toString()
    }

    private fun instanceOf(cls: Class<*>, ctx: Context, r: StringBuilder): Any? {
        for (m in cls.declaredMethods) {
            if (!Modifier.isStatic(m.modifiers) || !m.name.lowercase().contains("instance")) continue
            try {
                m.isAccessible = true
                val o = when {
                    m.parameterTypes.isEmpty() -> m.invoke(null)
                    m.parameterTypes.size == 1 && Context::class.java.isAssignableFrom(m.parameterTypes[0]) -> m.invoke(null, ctx)
                    else -> null
                }
                if (o != null) { r.appendLine("   instance via ${m.name}: ok"); return o }
            } catch (t: Throwable) { r.appendLine("   ${m.name}: ${t.cause ?: t}") }
        }
        return null
    }

    /** Calls a getter with no arguments, or with int arguments set to the IDs seen in the TV log. */
    private fun tryGetter(m: Method, inst: Any?, r: StringBuilder): Any? {
        m.isAccessible = true
        val p = m.parameterTypes
        val attempts: List<Array<Any?>> = when {
            p.isEmpty() -> listOf(arrayOf())
            p.all { it == Int::class.javaPrimitiveType } -> listOf(21, 31, 0).map { id -> Array<Any?>(p.size) { id } }
            else -> emptyList()
        }
        for (a in attempts) {
            try {
                val v = m.invoke(inst, *a)
                r.appendLine("   getAspectRatio(${a.joinToString()}) = $v")
                return v
            } catch (t: Throwable) { r.appendLine("   getAspectRatio(${a.joinToString()}): ${t.cause ?: t}") }
        }
        return null
    }
}
