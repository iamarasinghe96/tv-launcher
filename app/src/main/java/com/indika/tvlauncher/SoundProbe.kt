package com.indika.tvlauncher

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import java.io.File
import java.lang.reflect.Modifier

/**
 * READ-ONLY: looks through TCL's libraries for the sound-output setting
 * (Internal speaker / Bluetooth + Internal / ARC ...) and reads its current value.
 * Never calls a "set" method. Report also saved to Android/data/.../files/sound-test.txt.
 */
object SoundProbe {
    private val CLASS_WORDS = listOf("sound", "audio", "speaker")
    private val METHOD_WORDS = listOf("output", "speaker", "bluetooth", "arc", "subwoofer", "soundout", "audioout", "sounddevice")

    fun run(context: Context): List<String> {
        val out = ArrayList<String>()
        val libs = try {
            context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_SHARED_LIBRARY_FILES)
                .sharedLibraryFiles?.toList().orEmpty()
        } catch (t: Throwable) { emptyList() }
        out += "Libraries: " + libs.joinToString { it.substringAfterLast('/') }

        for (lib in libs) {
            val names = try {
                @Suppress("DEPRECATION")
                dalvik.system.DexFile(lib).entries().toList()
            } catch (t: Throwable) { continue }
            for (cn in names) {
                val low = cn.lowercase()
                if (!low.startsWith("com.tcl") || CLASS_WORDS.none { it in low.substringAfterLast('.') }) continue
                val cls = try { Class.forName(cn, false, context.classLoader) } catch (_: Throwable) { continue }
                val ms = try { cls.declaredMethods.toList() } catch (_: Throwable) { continue }
                val hits = ms.filter { m -> METHOD_WORDS.any { it in m.name.lowercase() } }
                if (hits.isEmpty()) continue
                out += "■ ${cls.simpleName} (${lib.substringAfterLast('/')})"
                val inst = instanceOf(cls, context)
                for (m in hits.sortedBy { it.name }) {
                    val sig = m.name + "(" + m.parameterTypes.joinToString { it.simpleName } + "): " + m.returnType.simpleName
                    val isGetter = (m.name.startsWith("get") || m.name.startsWith("is")) && m.returnType != Void.TYPE
                    var value = ""
                    if (isGetter && (inst != null || Modifier.isStatic(m.modifiers))) {
                        value = try {
                            m.isAccessible = true
                            when {
                                m.parameterTypes.isEmpty() -> " = " + m.invoke(inst)
                                m.parameterTypes.size == 1 && m.parameterTypes[0] == Int::class.javaPrimitiveType -> " = " + m.invoke(inst, 0) + " (arg 0)"
                                else -> ""
                            }
                        } catch (t: Throwable) { " ! " + (t.cause ?: t).javaClass.simpleName }
                    }
                    out += "  $sig$value"
                    // Show enum choices once, so the option names are known.
                    if (m.returnType.isEnum && value.isNotEmpty()) {
                        out += "    options: " + m.returnType.enumConstants!!.joinToString()
                    }
                }
            }
        }

        // Settings that mention sound output, in case it lives there instead.
        for (table in listOf("global", "secure", "system")) {
            try {
                context.contentResolver.query(Uri.parse("content://settings/$table"), arrayOf("name", "value"), null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val n = c.getString(0) ?: continue
                        val l = n.lowercase()
                        if (("audio" in l || "sound" in l || "speaker" in l || "bluetooth_a" in l) && ("out" in l || "speaker" in l || "device" in l || "route" in l)) {
                            out += "setting $table/$n = ${c.getString(1)}"
                        }
                    }
                }
            } catch (t: Throwable) { out += "settings $table: ${t.javaClass.simpleName}" }
        }

        try { File(context.getExternalFilesDir(null), "sound-test.txt").writeText(out.joinToString("\n")) } catch (_: Throwable) { }
        return out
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
}
