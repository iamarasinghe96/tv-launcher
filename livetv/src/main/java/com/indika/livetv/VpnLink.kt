package com.indika.livetv

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.wireguard.android.backend.BackendException
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import com.wireguard.config.Interface
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Live TV's own connection to the owner's Surfshark account, through Surfshark's manual
 * WireGuard setup. Only this app's traffic uses it; the rest of the TV stays as it was.
 * The connection details come from the owner's phone and are kept locked on this TV.
 */
class VpnLink private constructor(private val app: Context) {
    private val vault = Vault(app, "vpn")
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val backend by lazy { GoBackend(app) }

    /** Goes up with every connect and disconnect, so an older one knows it's no longer wanted. */
    private val turn = AtomicInteger()

    @Volatile var up = false
        private set
    @Volatile var busy = false
        private set

    val isSet get() = vault.isSet

    private val tunnel = object : Tunnel {
        override fun getName() = "livetv"
        override fun onStateChange(s: Tunnel.State) {
            // Also called when another VPN app takes over.
            if (s == Tunnel.State.DOWN) up = false
        }
    }

    /** Checks and keeps the details from the phone. Returns what's wrong with them, or null. */
    fun save(text: String): String? {
        val clean = text.removePrefix("\uFEFF").trim()
        if (!clean.contains("[Interface]") || !clean.contains("[Peer]"))
            return "That isn't a Surfshark WireGuard file. Its name ends in .conf."
        if (!Regex("PrivateKey\\s*=\\s*[A-Za-z0-9+/]{43}=").containsMatchIn(clean))
            return "The private key is missing. Paste the one Surfshark showed when it made your key pair."
        val config = try { parse(clean) } catch (e: Exception) {
            return "The TV can't read that file. Download it from Surfshark again."
        }
        val host = config.peers.firstOrNull()?.endpoint?.orElse(null)?.host
            ?: return "That file has no server in it. Download it from Surfshark again."
        if (Regex("[a-z]{2}-[a-z]{3}\\..*").matches(host) && !host.startsWith("lk-"))
            return "That file is for another country ($host). Download the one for Sri Lanka."
        vault.save(clean)
        return if (isSet) null else "The TV couldn't save it. Please try again."
    }

    fun clear() {
        disconnect()
        vault.clear()
    }

    /** Connects off the main thread, then calls [done] on it with null, or with what went wrong. */
    fun connect(done: (String?) -> Unit) {
        val mine = turn.incrementAndGet()
        busy = true
        io.execute {
            val problem = try { bringUp(mine) } catch (e: Exception) {
                Log.w("LiveTv", "vpn", e)
                if ((e as? BackendException)?.reason == BackendException.Reason.DNS_RESOLUTION_FAILURE)
                    "The TV isn't connected to the internet."
                else "Surfshark couldn't start on this TV."
            }
            if (turn.get() != mine) return@execute
            if (problem != null) down()
            up = problem == null
            main.post {
                if (turn.get() == mine) {
                    busy = false
                    done(problem)
                }
            }
        }
    }

    fun disconnect() {
        turn.incrementAndGet()
        busy = false
        up = false
        io.execute { down() }
    }

    private fun down() {
        try { backend.setState(tunnel, Tunnel.State.DOWN, null) } catch (e: Exception) { Log.w("LiveTv", "vpn down", e) }
    }

    private fun bringUp(mine: Int): String? {
        if (turn.get() != mine) return null
        val config = parse(vault.load() ?: return "Surfshark needs setting up again.")
        backend.setState(tunnel, Tunnel.State.UP, config)
        // "Up" only means Android made the connection. It works once Surfshark has answered.
        val key = config.peers.first().publicKey
        val until = System.currentTimeMillis() + 15_000
        var asked = 0L
        while (turn.get() == mine && System.currentTimeMillis() < until) {
            val answered = backend.getStatistics(tunnel).peer(key)?.latestHandshakeEpochMillis() ?: 0
            if (answered > 0) return null
            if (System.currentTimeMillis() - asked > 3000) {
                asked = System.currentTimeMillis()
                // Something has to be sent for the two ends to start talking.
                thread(isDaemon = true) { try { InetAddress.getByName("www.peomobile.com") } catch (_: Exception) {} }
            }
            Thread.sleep(150)
        }
        return "Surfshark didn't answer."
    }

    /** The owner's file, limited to this app. */
    private fun parse(text: String): Config {
        val c = Config.parse(text.byteInputStream())
        val i = c.`interface`
        val mine = Interface.Builder()
            .setKeyPair(i.keyPair)
            .addAddresses(i.addresses)
            .addDnsServers(i.dnsServers.ifEmpty { setOf(InetAddress.getByName("1.1.1.1")) })
            .includeApplication(app.packageName)
        i.mtu.ifPresent { mine.setMtu(it) }
        return Config.Builder().setInterface(mine.build()).addPeers(c.peers).build()
    }

    companion object {
        private var one: VpnLink? = null

        /** One per app: Android allows a single connection, and it outlives a screen that is reopened. */
        fun get(c: Context): VpnLink = one ?: VpnLink(c.applicationContext).also { one = it }
    }
}
