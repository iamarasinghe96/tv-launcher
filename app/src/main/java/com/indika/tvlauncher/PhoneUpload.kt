package com.indika.tvlauncher

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * A small web page the TV shows on the home Wi-Fi so a phone can send it one app file (.apk).
 * The address ends in a random code that is only shown on the TV; nothing answers without it,
 * and after [MAX_WRONG] wrong tries the page closes. It also closes after [OPEN_MS], or when [stop]
 * is called. The file goes straight from the phone to the TV, never over the internet.
 *
 * [onFile] checks the received file and returns null if it's being installed, or what is wrong with it.
 */
class PhoneUpload(
    private val target: File,
    private val onStart: () -> Unit,
    private val onFile: (File) -> String?,
) {
    private var server: ServerSocket? = null
    private val code = "%06d".format(SecureRandom().nextInt(1_000_000))
    private val wrong = AtomicInteger()
    private val receiving = AtomicBoolean()

    /** Opens the page and returns its address, or null when the TV isn't on a home network. */
    fun start(ip: InetAddress? = homeAddress()): String? {
        if (ip == null) return null
        val s = try { ServerSocket(PORT, 5, ip) } catch (_: Exception) {
            try { ServerSocket(0, 5, ip) } catch (_: Exception) { return null }
        }
        server = s
        val closeAt = System.currentTimeMillis() + OPEN_MS
        thread(name = "phone-upload", isDaemon = true) {
            while (!s.isClosed && System.currentTimeMillis() < closeAt) {
                try {
                    s.soTimeout = (closeAt - System.currentTimeMillis()).coerceAtLeast(1).toInt()
                    val socket = s.accept()
                    // One thread each, because phones open spare connections they may never use.
                    thread(name = "phone-upload-one", isDaemon = true) {
                        try { socket.use { it.soTimeout = 20_000; answer(it) } } catch (_: Exception) {}
                    }
                } catch (_: Exception) {
                    // The time limit, or closed: the loop decides whether to go on.
                }
            }
            stop()
        }
        return "http://${ip.hostAddress}:${s.localPort}/$code"
    }

    fun stop() {
        try { server?.close() } catch (_: Exception) {}
    }

    private fun answer(socket: Socket) {
        val input = socket.getInputStream().buffered()
        val request = line(input).split(" ")
        var length = -1L
        while (true) {
            val h = line(input)
            if (h.isEmpty()) break
            if (h.startsWith("content-length:", ignoreCase = true)) length = h.substringAfter(':').trim().toLongOrNull() ?: -1
        }
        val method = request.getOrNull(0)
        val path = request.getOrNull(1)
        if (path == "/favicon.ico" || path?.startsWith("/apple-touch-icon") == true) return reply(socket, 404, "")
        if (path != "/$code") {
            reply(socket, 404, "Check the address on the TV.")
            if (wrong.incrementAndGet() >= MAX_WRONG) stop()
            return
        }
        when (method) {
            "GET" -> reply(socket, 200, PAGE, "text/html")
            "POST" -> receive(socket, input, length)
            else -> reply(socket, 405, "")
        }
    }

    private fun receive(socket: Socket, input: InputStream, length: Long) {
        if (length <= 0 || length > MAX_BYTES) return reply(socket, 400, "That file is empty or too big.")
        if (target.parentFile!!.usableSpace < length * 2 + SPARE_BYTES) return reply(socket, 400, "The TV doesn't have enough free space.")
        if (!receiving.compareAndSet(false, true)) return reply(socket, 400, "Another file is already on its way.")
        try {
            onStart()
            var left = length
            target.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (left > 0) {
                    val n = input.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                    if (n < 0) return
                    out.write(buf, 0, n)
                    left -= n
                }
            }
            val problem = onFile(target)
            reply(socket, if (problem == null) 200 else 400, problem ?: "Sent. Now choose Install on the TV.")
            if (problem == null) stop()
        } finally {
            target.delete()
            receiving.set(false)
        }
    }

    private fun line(input: InputStream): String {
        val out = ByteArrayOutputStream()
        while (out.size() < 8_192) {
            val b = input.read()
            if (b < 0 || b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
        }
        return out.toString("UTF-8")
    }

    private fun reply(socket: Socket, status: Int, body: String, type: String = "text/plain") {
        val bytes = body.toByteArray()
        val head = "HTTP/1.1 $status ${if (status == 200) "OK" else "Error"}\r\nContent-Type: $type; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().apply { write(head.toByteArray()); write(bytes); flush() }
    }

    companion object {
        private const val PORT = 8080
        private const val OPEN_MS = 10 * 60_000L
        private const val MAX_WRONG = 10
        private const val MAX_BYTES = 500L * 1024 * 1024
        private const val SPARE_BYTES = 50L * 1024 * 1024

        /** The TV's address on the home network, never a VPN's. */
        fun homeAddress(): InetAddress? = try {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isPointToPoint && !it.name.startsWith("tun") }
                .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("eth")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
        } catch (_: Exception) {
            null
        }

        private val PAGE = """
<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Send an app to the TV</title><style>
body{font:17px/1.5 system-ui,sans-serif;background:#16181c;color:#fff;margin:0;padding:32px 24px}
h1{font-size:26px;margin:0 0 8px}p{color:#bdc1c6;margin:0 0 24px}
label,button{display:block;width:100%;box-sizing:border-box;padding:16px;border-radius:14px;font:inherit;text-align:center;margin:0 0 14px}
label{border:1px solid #5f6368;overflow-wrap:anywhere}button{border:0;background:#8ab4f8;color:#10233f;font-weight:600}
button:disabled{opacity:.4}input{position:absolute;opacity:0;width:1px;height:1px}input:focus-visible+label{outline:3px solid #8ab4f8}
progress{width:100%}</style></head><body>
<h1>Send an app to the TV</h1><p>Choose the app file (.apk), then send it. Keep this page open until it finishes.</p>
<input type="file" id="f"><label for="f" id="n">Choose the app file</label>
<button id="b" disabled>Send to the TV</button><progress id="p" max="1" value="0" hidden></progress><p id="m" role="status"></p>
<script>
const f=document.getElementById('f'),n=document.getElementById('n'),b=document.getElementById('b'),p=document.getElementById('p'),m=document.getElementById('m');
f.onchange=()=>{const x=f.files[0];n.textContent=x?x.name:'Choose the app file';b.disabled=!x;m.textContent=''};
b.onclick=()=>{const r=new XMLHttpRequest();b.disabled=true;p.hidden=false;m.textContent='Sending\u2026';
r.upload.onprogress=e=>{if(e.lengthComputable)p.value=e.loaded/e.total};
r.onload=()=>{m.textContent=r.responseText;p.hidden=true;b.disabled=r.status==200};
r.onerror=()=>{m.textContent='The connection dropped. Check that the TV still shows the address, then try again.';p.hidden=true;b.disabled=false};
r.open('POST',location.pathname);r.setRequestHeader('Content-Type','application/octet-stream');r.send(f.files[0])};
</script></body></html>""".trimIndent()
    }
}
