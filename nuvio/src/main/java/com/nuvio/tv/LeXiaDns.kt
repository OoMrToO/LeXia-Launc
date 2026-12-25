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
            silentAt = 0L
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
        return ask(hostname, chosen, Dns.SYSTEM).sortedBy { if (it is Inet4Address) 0 else 1 }
    }

    /** When the chosen DNS last kept an address waiting for nothing while the TV's own knew it (System.nanoTime; 0 not lately). */
    @Volatile private var silentAt = 0L

    /**
     * [chosen], else the TV's [own]. One that does not answer (an internet provider may block it too) took ten seconds of
     * every single address before the TV's own was asked, so every page and source came that much later: it is left alone
     * for [SILENT_MS] then. Only when the TV's own did answer: with the internet gone neither does, and that is not its fault.
     */
    internal fun ask(hostname: String, chosen: Dns?, own: Dns, now: () -> Long = System::nanoTime): List<InetAddress> {
        val began = now()
        val resting = silentAt != 0L && began - silentAt < SILENT_MS * 1_000_000
        if (chosen == null || resting) return own.lookup(hostname)
        val found = runCatching { chosen.lookup(hostname) }.getOrNull()
        if (!found.isNullOrEmpty()) { silentAt = 0L; return found }
        val waited = now() - began
        return own.lookup(hostname).also { if (it.isNotEmpty() && waited >= SLOW_MS * 1_000_000) silentAt = now() }
    }

    /** A "no" sooner than this is an answer (there is no such address), not a DNS that does not answer. */
    private const val SLOW_MS = 3_000L
    private const val SILENT_MS = 2 * 60_000L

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
