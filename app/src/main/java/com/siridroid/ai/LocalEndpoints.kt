package com.siridroid.ai

import java.io.IOException
import java.net.URI

/**
 * Cleartext is only acceptable for a host the user can reach on their own LAN.
 * Internet providers must be https so a prompt is not sent in the clear.
 */
internal fun assertEndpointAllowed(endpoint: String) {
    val uri = try {
        URI(endpoint)
    } catch (e: Exception) {
        throw IOException("The provider URL is not valid.")
    }
    val host = uri.host ?: throw IOException("The provider URL is missing a host.")
    when (uri.scheme?.lowercase()) {
        "https" -> Unit
        "http" -> if (!isLocalNetworkHost(host)) {
            throw IOException(
                "Cleartext http is only allowed for a local address such as 192.168.x.x, 10.x.x.x, or localhost. Use https for internet servers.",
            )
        }
        else -> throw IOException("The provider URL must start with https:// or a local http:// address.")
    }
}

internal fun isLocalNetworkHost(host: String): Boolean {
    val h = host.trim().trimEnd('.').lowercase().removePrefix("[").removeSuffix("]")
    if (h.isEmpty()) return false
    if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local")) return true
    if (':' in h) return isPrivateIpv6(h)
    if ('.' !in h) return true
    return isPrivateIpv4Literal(h)
}

internal fun isPrivateIpv4Literal(host: String): Boolean {
    val parts = host.split('.')
    if (parts.size != 4) return false
    val nums = parts.map { part ->
        if (part.isEmpty() || part.any { !it.isDigit() }) return false
        val n = part.toIntOrNull() ?: return false
        if (n !in 0..255) return false
        n
    }
    val a = nums[0]
    val b = nums[1]
    return a == 10 ||
        a == 127 ||
        a == 0 ||
        (a == 192 && b == 168) ||
        (a == 172 && b in 16..31) ||
        (a == 169 && b == 254)
}

internal fun isPrivateIpv6(host: String): Boolean {
    val h = host.lowercase()
    if (h == "::1" || h == "0:0:0:0:0:0:0:1") return true
    val mapped = h.substringAfter("::ffff:", "")
    if (mapped.isNotEmpty() && mapped != h && isPrivateIpv4Literal(mapped)) return true
    // First hextet, with leading zeros restored. fc00::/7 and fe80::/10.
    val head = h.substringBefore(':')
    if (head.isEmpty() || head.any { it !in '0'..'9' && it !in 'a'..'f' }) return false
    val word = head.padStart(4, '0').toIntOrNull(16) ?: return false
    return word in 0xfc00..0xfdff || word in 0xfe80..0xfebf
}
