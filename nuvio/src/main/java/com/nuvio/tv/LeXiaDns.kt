package com.nuvio.tv

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * LeXia: not Nuvio code. Where addresses are looked up (Ayarlar › Hız ve bakım › "Engelli adreslere
 * eriş"): the TV's own DNS ([mode] 0), or Cloudflare (1) or Google (2) over HTTPS, which an
 * internet provider's block does not reach. IPv4 first, as Nuvio's IPv4FirstDns; when the chosen
 * one does not answer, the TV's own DNS is asked, so the internet never stops for it.
 */
object LeXiaDns : Dns {
    /** 0 the TV's own, 1 Cloudflare, 2 Google; set by the app from its settings. */
    @Volatile var mode: Int = 0
        set(v) {
            field = v.coerceIn(0, 2)
        }

    private val bootstrap by lazy {
        OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).build()
    }

    private val cloudflare by lazy {
        DnsOverHttps.Builder().client(bootstrap)
            .url("https://cloudflare-dns.com/dns-query".toHttpUrl())
            .bootstrapDnsHosts(InetAddress.getByName("1.1.1.1"), InetAddress.getByName("1.0.0.1"))
            .includeIPv6(false)
            .build()
    }

    private val google by lazy {
        DnsOverHttps.Builder().client(bootstrap)
            .url("https://dns.google/dns-query".toHttpUrl())
            .bootstrapDnsHosts(InetAddress.getByName("8.8.8.8"), InetAddress.getByName("8.8.4.4"))
            .includeIPv6(false)
            .build()
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val chosen = when (mode) {
            1 -> cloudflare
            2 -> google
            else -> null
        }
        val found = chosen?.let { runCatching { it.lookup(hostname) }.getOrNull() }?.takeIf { it.isNotEmpty() }
            ?: Dns.SYSTEM.lookup(hostname)
        return found.sortedBy { if (it is Inet4Address) 0 else 1 }
    }

    /** "Bağlantıyı dene": how long the chosen DNS took to find a known address, or null. */
    fun test(): Long? {
        val t = System.nanoTime()
        val chosen = when (mode) {
            1 -> cloudflare
            2 -> google
            else -> Dns.SYSTEM
        }
        return runCatching { chosen.lookup("www.google.com") }.getOrNull()
            ?.takeIf { it.isNotEmpty() }?.let { (System.nanoTime() - t) / 1_000_000 }
    }
}
