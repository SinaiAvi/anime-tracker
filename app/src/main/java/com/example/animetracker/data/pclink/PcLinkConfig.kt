package com.example.animetracker.data.pclink

import java.net.URI
import java.net.URLDecoder

/**
 * How to reach the PC app (Video Capture → Settings → Phone): its addresses (home network first, then the
 * Tailscale 100.x one for away from home), port and pairing code. Comes from the PC's QR code:
 * `animetracker://pc-link?n=<pc name>&p=9615&h=192.168.1.20,100.101.102.103&t=<code>`.
 */
data class PcLinkConfig(
    val name: String,
    val hosts: List<String>,
    val port: Int,
    val token: String
) {
    fun baseUrl(host: String): String =
        if (host.contains(':') && !host.startsWith("[")) "http://[$host]:$port" else "http://$host:$port"

    fun toLink(): String =
        "animetracker://pc-link?n=${enc(name)}&p=$port&h=${hosts.joinToString(",") { enc(it) }}&t=${enc(token)}"

    companion object {
        const val DEFAULT_PORT = 9615
        const val SCHEME = "animetracker"
        const val HOST = "pc-link"

        /** The QR code's link, or null when it isn't one of ours / is incomplete. */
        fun parse(link: String?): PcLinkConfig? {
            if (link.isNullOrBlank()) return null
            val uri = try { URI(link.trim()) } catch (e: Exception) { return null }
            if (!uri.scheme.equals(SCHEME, true) || !uri.host.equals(HOST, true)) return null
            val q = (uri.rawQuery ?: return null).split('&').mapNotNull {
                val kv = it.split('=', limit = 2)
                if (kv.size == 2) kv[0] to dec(kv[1]) else null
            }.toMap()
            val hosts = q["h"].orEmpty().split(',').map { it.trim() }.filter { validHost(it) }
            val token = q["t"]?.trim().orEmpty()
            val port = q["p"]?.toIntOrNull() ?: DEFAULT_PORT
            if (hosts.isEmpty() || token.length < 8 || port !in 1..65535) return null
            return PcLinkConfig(q["n"]?.take(60)?.ifBlank { null } ?: "PC", hosts, port, token)
        }

        /** Typed in by hand: "192.168.1.20, 100.64.1.2" (or a Tailscale name), port, code. */
        fun manual(addresses: String, port: String, token: String, name: String = "PC"): PcLinkConfig? {
            val hosts = addresses.split(',', ' ', ';', '\n').map { it.trim() }.filter { validHost(it) }
            val p = port.trim().ifEmpty { "$DEFAULT_PORT" }.toIntOrNull() ?: return null
            val t = token.trim()
            if (hosts.isEmpty() || t.length < 8 || p !in 1..65535) return null
            return PcLinkConfig(name, hosts.distinct(), p, t)
        }

        fun validHost(h: String): Boolean =
            h.isNotEmpty() && h.length <= 253 && h.all { it.isLetterOrDigit() || it in ".-:[]" }

        /** 100.64.0.0/10 = Tailscale's addresses. */
        fun isTailscale(h: String): Boolean {
            val parts = h.split('.')
            if (parts.size != 4 || parts[0] != "100") return h.endsWith(".ts.net")
            val b = parts[1].toIntOrNull() ?: return false
            return b in 64..127
        }

        private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        private fun dec(s: String) = try { URLDecoder.decode(s, "UTF-8") } catch (e: Exception) { s }
    }
}
