package com.indika.livetv

import android.content.Context
import org.json.JSONObject

/** The remembered sign-in. */
class SavedLogin(c: Context) {
    class Login(val mobile: String, val password: String)

    private val vault = Vault(c, "login")

    fun load(): Login? = vault.load()?.let {
        val o = JSONObject(it)
        Login(o.getString("mobile"), o.getString("password"))
    }

    fun save(login: Login) =
        vault.save(JSONObject().put("mobile", login.mobile).put("password", login.password).toString())

    fun clear() = vault.clear()
}
