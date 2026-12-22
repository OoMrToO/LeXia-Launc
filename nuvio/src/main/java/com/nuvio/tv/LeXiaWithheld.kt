package com.nuvio.tv

import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response

/**
 * Why a source did not open, when [LeXiaPlaybackSecurity] kept a header at home (22 Aralık): the site
 * that refused (401/403) and the *names* of the headers it did not get. It only watches: no request,
 * answer, retry or choice of source depends on it.
 *
 * No value, address, query or password is kept in a note, and nothing is logged. Notes live in memory,
 * one per film, and go away when the same address opens after all or when the film plays.
 */
object LeXiaWithheld {

    /** [site]: the registered name alone (cdn.example.com is example.com). */
    class Note(val site: String, val code: Int, val headers: List<String>) {
        val short get() = "$site izin vermedi"
        val text get() = "$short (HTTP $code)  ·  Güvenlik için gönderilmeyen başlık: ${headers.joinToString()}"
        override fun toString() = text
    }

    /** On every request of a film's own client: the film it belongs to, also when a piece is asked elsewhere. */
    internal class Film(val url: HttpUrl)

    private class Kept(val note: Note, val asked: HttpUrl)

    /** By film; the oldest go first. */
    private val notes = object : LinkedHashMap<String, Kept>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Kept>?) = size > 16
    }

    /** What each running request was not given so far; an entry goes away with its request. */
    private val held = java.util.WeakHashMap<Call, MutableSet<String>>()

    internal fun hold(call: Call, names: Collection<String>) {
        if (names.isNotEmpty()) synchronized(held) { held.getOrPut(call) { LinkedHashSet() } += names }
    }

    /**
     * The answer to one step of [call]; [sent] is that step as it really went out, [left] whether it
     * was away from the provider's site by the security rule.
     */
    internal fun answered(call: Call, sent: Request, response: Response, left: Boolean) {
        try {
            val asked = call.request()
            if (response.isSuccessful) {
                synchronized(notes) { if (notes.isNotEmpty()) notes.values.removeAll { it.asked == asked.url } }
                return
            }
            if (!left || response.code != 401 && response.code != 403) return
            // Also those OkHttp itself takes off on the way (Authorization).
            val lost = asked.headers.names().filter { name ->
                asked.headers.values(name).let { given ->
                    given != sent.headers.values(name) && given.any { !LeXiaPlaybackSecurity.isHarmless(name, it) }
                }
            }
            val names = names(synchronized(held) { held[call]?.toList() }.orEmpty() + lost)
            if (names.isEmpty()) return
            val film = sent.tag(Film::class.java)?.url ?: asked.url
            val note = Note(siteName(sent.url.host), response.code, names)
            synchronized(notes) { key(film).let { notes.remove(it); notes[it] = Kept(note, asked.url) } }
        } catch (_: Exception) {
            // Only an explanation: never in the film's way.
        }
    }

    private fun key(url: HttpUrl) = url.newBuilder().username("").password("").fragment(null).build().toString()

    fun of(film: String?): Note? {
        val url = film?.toHttpUrlOrNull() ?: return null
        return synchronized(notes) { notes[key(url)]?.note }
    }

    /** It plays: whatever stops it later has another reason. */
    fun forget(film: String?) {
        val url = film?.toHttpUrlOrNull() ?: return
        synchronized(notes) { if (notes.isNotEmpty()) notes.remove(key(url)) }
    }

    private val HTTP = Regex("""(?i)\bHTTP(?:\s+error)?\s*:?\s*(\d{3})\b""")

    /**
     * The note of [film] when it explains [error], the player's last message. A message that names
     * another reason (another HTTP code, the connection, the decoder, LeXia's own time limit) wins;
     * the other engine, tried after a refusal, often names none.
     */
    fun explains(film: String?, error: String?): Note? {
        if (error.isNullOrBlank() || error == LeXiaPlayerActivity.REASON_TIMEOUT || error == LeXiaPlayerActivity.REASON_WRONG) return null
        val code = HTTP.find(error)?.groupValues?.get(1)
        if (code != null && code != "401" && code != "403") return null
        if (code == null && "ERROR_CODE_" in error) return null
        return of(film)
    }

    /** The name in front of the registered one can carry a user's key: it is left out. */
    fun siteName(host: String): String {
        val url = runCatching { HttpUrl.Builder().scheme("https").host(host).build() }.getOrNull() ?: return "Karşı site"
        return (url.topPrivateDomain() ?: url.host).take(60)
    }

    /** Header names as they are usually written, each once; anything that is not a plain name is left out, and Host (every site has its own). */
    fun names(raw: Collection<String>): List<String> = raw
        .filter { it.length <= 40 && PLAIN.matches(it) && !it.equals("Host", ignoreCase = true) }
        .map { it.lowercase().split('-').joinToString("-") { p -> p.replaceFirstChar(Char::uppercaseChar) } }
        .distinct().take(6)

    private val PLAIN = Regex("[A-Za-z0-9_-]+")
}
