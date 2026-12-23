package com.indika.livetv

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * A small web page the TV shows on the home Wi-Fi, so a phone can send it Surfshark's connection
 * file. The address ends in a random code that is only shown on the TV; nothing answers without it,
 * and after [MAX_WRONG] wrong tries the page closes. It also closes after [OPEN_MS], or when [stop]
 * is called. The file goes straight from the phone to the TV, never over the internet.
 *
 * [onText] gets the file's text and returns null if it's fine, or what is wrong with it.
 */
class PhoneSetup(private val onText: (String) -> String?) {
    private var server: ServerSocket? = null
    private val code = "%06d".format(SecureRandom().nextInt(1_000_000))
    private val wrong = AtomicInteger()

    /** Opens the page and returns its address, or null when the TV isn't on a home network. */
    fun start(ip: InetAddress? = homeAddress()): String? {
        if (ip == null) return null
        val s = try { ServerSocket(PORT, 5, ip) } catch (_: Exception) {
            try { ServerSocket(0, 5, ip) } catch (_: Exception) { return null }
        }
        server = s
        val closeAt = System.currentTimeMillis() + OPEN_MS
        thread(name = "phone-setup", isDaemon = true) {
            while (!s.isClosed && System.currentTimeMillis() < closeAt) {
                try {
                    s.soTimeout = (closeAt - System.currentTimeMillis()).coerceAtLeast(1).toInt()
                    val socket = s.accept()
                    // One thread each, because phones open spare connections they may never use.
                    thread(name = "phone-setup-one", isDaemon = true) {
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
        if (length <= 0 || length > MAX_BYTES) return reply(socket, 400, "That isn't a Surfshark WireGuard file.")
        val body = ByteArray(length.toInt())
        var at = 0
        while (at < body.size) {
            val n = input.read(body, at, body.size - at)
            if (n < 0) return
            at += n
        }
        val problem = onText(body.toString(Charsets.UTF_8))
        reply(socket, if (problem == null) 200 else 400, problem ?: "Done. Look at the TV.")
        if (problem == null) stop()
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
        private const val OPEN_MS = 30 * 60_000L
        private const val MAX_WRONG = 10
        private const val MAX_BYTES = 20_000L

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
<title>Connect Live TV to Surfshark</title><style>
body{font:17px/1.5 system-ui,sans-serif;background:#0b1220;color:#fff;margin:0;padding:28px 22px}
h1{font-size:25px;margin:0 0 6px}p,li{color:#c5d0d8}ol{padding-left:22px;margin:0 0 22px}li{margin:0 0 10px}b{color:#fff}a{color:#4fc3f7}
label,button,textarea{display:block;width:100%;box-sizing:border-box;padding:16px;border-radius:12px;font:inherit;text-align:center;margin:0 0 14px}
label{border:1px solid #5a6b78;overflow-wrap:anywhere}button{border:0;background:#4fc3f7;color:#0b1220;font-weight:600}button:disabled{opacity:.4}
textarea{background:#16202e;color:#fff;border:1px solid #5a6b78;font-size:16px}#f{position:absolute;opacity:0;width:1px;height:1px}
#f:focus-visible+label{outline:3px solid #4fc3f7}#m{font-weight:600;color:#fff}[hidden]{display:none!important}</style></head><body>
<h1>Connect Live TV to Surfshark</h1><p>You only do this once.</p>
<ol><li>Open <a href="https://my.surfshark.com/" target="_blank" rel="noreferrer">Surfshark's website</a> and sign in.</li>
<li>Tap <b>VPN</b>, <b>Manual setup</b>, <b>Desktop or mobile</b>, then <b>WireGuard</b>.</li>
<li>Tap <b>I don't have a key pair</b>, type the name <b>TV</b>, then tap <b>Generate a new key pair</b>. Copy the <b>private key</b>, in case it's asked for below.</li>
<li>Open the <b>Locations</b> tab. Find <b>Sri Lanka</b> and tap its download icon.</li>
<li>Come back to this page and choose the file you downloaded.</li></ol>
<input type="file" id="f"><label for="f" id="n">Choose the file</label>
<textarea id="k" rows="2" placeholder="Paste the private key here" autocapitalize="off" autocorrect="off" spellcheck="false" hidden></textarea>
<button id="b" disabled>Send to the TV</button><p id="m" role="status"></p>
<script>
const q=i=>document.getElementById(i),f=q('f'),n=q('n'),k=q('k'),b=q('b'),m=q('m'),KEY=/^[A-Za-z0-9+\/]{43}=/;
let t='';
function ready(){const p=/PrivateKey[ \t]*=[ \t]*(\S*)/.exec(t),has=p&&KEY.test(p[1]);
k.hidden=!t||!!has;b.disabled=!t||(!has&&!KEY.test(k.value.trim()));return has}
f.onchange=async()=>{const x=f.files[0];m.textContent='';t='';
if(x){n.textContent=x.name;if(x.size>20000){m.textContent="That isn't the Surfshark file."}else{t=await x.text();
if(!t.includes('[Interface]')){t='';m.textContent="That isn't the Surfshark file. Its name ends in .conf."}}}
if(!ready()&&t)m.textContent='This file has no private key in it. Paste the one you copied in step 3.'};
k.oninput=ready;
b.onclick=async()=>{b.disabled=true;m.textContent='Sending...';let s=t;
if(!ready()){const v='PrivateKey = '+k.value.trim();s=/PrivateKey[ \t]*=.*/.test(t)?t.replace(/PrivateKey[ \t]*=.*/,()=>v):t.replace('[Interface]',()=>'[Interface]\n'+v)}
b.disabled=true;
try{const r=await fetch(location.pathname,{method:'POST',body:s});m.textContent=await r.text();b.disabled=r.ok}
catch(e){m.textContent='The TV didn\'t answer. Check that it still shows the address, then try again.';b.disabled=false}};
</script></body></html>""".trimIndent()
    }
}
