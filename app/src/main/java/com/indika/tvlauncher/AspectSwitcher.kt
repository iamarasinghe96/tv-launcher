package com.indika.tvlauncher

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Toggles the TV picture between 16:9 and Zoom 2 through TCL's own display
 * library (com.tcl.tv.display), the same one TCL's settings menu uses.
 */
object AspectSwitcher {
    private const val TAG = "AspectSwitcher"
    private var manager: Any? = null
    private var getter: Method? = null

    /** Returns a short message for a toast: the new setting, or why it failed. */
    fun toggle(context: Context): String {
        return try {
            val (inst, get) = find(context) ?: return "Aspect switch: TCL picture library not found"
            val now = read(inst, get) ?: return "Aspect switch: could not read the current setting"
            val enumCls = now.javaClass
            val wantZoom = !isZoom2(now.toString())
            val target = enumCls.enumConstants?.firstOrNull {
                val n = it.toString().uppercase()
                if (wantZoom) isZoom2(n) else n.endsWith("16X9")
            } ?: return "Aspect switch: option not found"
            val err = set(inst, enumCls, target)
            val after = read(inst, get)
            when {
                after?.toString() == target.toString() -> if (wantZoom) "Zoom 2" else "16:9"
                else -> "Aspect switch failed: ${err ?: "no change"}"
            }
        } catch (t: Throwable) {
            Log.w(TAG, "toggle", t)
            "Aspect switch failed: ${t.cause ?: t}"
        }
    }

    private fun isZoom2(n: String): Boolean {
        val u = n.uppercase()
        return (u.contains("ZOOM_2") || u.contains("ZOOM2")) && !u.contains("WIDE")
    }

    private fun find(context: Context): Pair<Any?, Method>? {
        val g = getter
        if (g != null) return manager to g
        val libs = context.packageManager.getApplicationInfo(
            context.packageName, PackageManager.GET_SHARED_LIBRARY_FILES,
        ).sharedLibraryFiles?.toList().orEmpty()
        for (lib in libs) {
            @Suppress("DEPRECATION")
            val e = try { dalvik.system.DexFile(lib).entries() } catch (_: Throwable) { continue }
            while (e.hasMoreElements()) {
                val cn = e.nextElement()
                if (!cn.startsWith("com.tcl.tv.display")) continue
                val cls = try { Class.forName(cn, false, context.classLoader) } catch (_: Throwable) { continue }
                val get = try { cls.declaredMethods.firstOrNull { it.name == "getAspectRatio" } } catch (_: Throwable) { null } ?: continue
                val inst = instanceOf(cls, context)
                if (inst == null && !Modifier.isStatic(get.modifiers)) continue
                get.isAccessible = true
                if (read(inst, get) == null) continue
                manager = inst; getter = get
                Log.i(TAG, "using ${cls.name}")
                return inst to get
            }
        }
        return null
    }

    private fun instanceOf(cls: Class<*>, ctx: Context): Any? {
        for (m in cls.declaredMethods) {
            if (!Modifier.isStatic(m.modifiers) || !m.name.lowercase().contains("instance")) continue
            try {
                m.isAccessible = true
                val o = when {
                    m.parameterTypes.isEmpty() -> m.invoke(null)
                    m.parameterTypes.size == 1 && Context::class.java.isAssignableFrom(m.parameterTypes[0]) -> m.invoke(null, ctx)
                    else -> null
                }
                if (o != null) return o
            } catch (_: Throwable) { }
        }
        return null
    }

    private fun read(inst: Any?, get: Method): Any? {
        val p = get.parameterTypes
        val tries: List<Array<Any?>> = when {
            p.isEmpty() -> listOf(arrayOf())
            p.all { it == Int::class.javaPrimitiveType } -> listOf(21, 31, 0).map { id -> Array<Any?>(p.size) { id } }
            else -> emptyList()
        }
        for (a in tries) {
            try { return get.invoke(inst, *a) } catch (_: Throwable) { }
        }
        return null
    }

    /**
     * Tries each setAspectRatio overload that takes the aspect-ratio type. Other enum
     * arguments (such as which picture window) are filled with each of their values,
     * "MAIN" first, until reading back shows the change. Returns the last error.
     */
    private fun set(inst: Any?, enumCls: Class<*>, value: Any): String? {
        val cls = inst?.javaClass ?: getter!!.declaringClass
        val setters = cls.methods.filter { it.name == "setAspectRatio" && it.parameterTypes.contains(enumCls) }
            .sortedBy { it.parameterTypes.size }
        if (setters.isEmpty()) return "no setter"
        var err: String? = null
        for (m in setters) {
            m.isAccessible = true
            val options: List<List<Any?>> = m.parameterTypes.map { t ->
                when {
                    t == enumCls -> listOf(value)
                    t == Int::class.javaPrimitiveType -> listOf(0)
                    t == Boolean::class.javaPrimitiveType -> listOf(true)
                    t.isEnum -> t.enumConstants!!.sortedBy { c ->
                        val n = c.toString().uppercase()
                        when { "MAIN" in n -> 0; "PIP" in n || "SUB" in n -> 2; else -> 1 }
                    }
                    else -> emptyList()
                }
            }
            if (options.any { it.isEmpty() }) { err = "setter needs ${m.parameterTypes.joinToString { it.simpleName }}"; continue }
            var combos: List<List<Any?>> = listOf(emptyList())
            for (o in options) combos = combos.flatMap { c -> o.map { c + it } }
            for (args in combos.take(12)) {
                try {
                    m.invoke(inst, *args.toTypedArray())
                    if (read(inst, getter!!)?.toString() == value.toString()) {
                        Log.i(TAG, "set via ${m.name}(${args.joinToString()})")
                        return null
                    }
                    err = "no change with ${args.joinToString()}"
                } catch (t: Throwable) { err = (t.cause ?: t).toString().take(160) }
            }
        }
        return err
    }
}
