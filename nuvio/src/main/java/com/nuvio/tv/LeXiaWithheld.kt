package com.nuvio.tv

import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response

/**
 * What may be why a source did not open, when [LeXiaPlaybackSecurity] kept a header at home (22 Aralık):
 * the site that refused (401/403) and the *names* of the headers it did not get. That the missing header
 * is the reason is never certain, so it is only said to be possible. It only watches: no request,
 * answer, retry or choice of source depends on it.
 *
 * No value, address, query or password is kept in a note, and nothing is logged. Notes live in memory,
 * one per film, for its last answer only: they go away when the same address opens after all, when the
 * film is refused in any other way, when it plays and when a player opens it anew.
 */
object LeXiaWithheld {

    /** [site]: the registered name alone (cdn.example.com is example.com). */
    class Note(val site: String, val code: Int, val headers: List<String>) {
        val short get() = "$site (HTTP $code)"
        val text get() = "$short  ·  Güvenlik nedeniyle gönderilmeyen başlık: ${headers.joinToString()}. Bu durum hataya neden olmuş olabilir."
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
            // A step on the way, not the answer.
            if (response.code in 300..399) return
            val film = sent.tag(Film::class.java)?.url ?: asked.url
            // Refused for another reason than last time: what was noted then says nothing about it.
            synchronized(notes) { if (notes.isNotEmpty()) notes.remove(key(film)) }
            if (!left || response.code != 401 && response.code != 403) return
            // Also those OkHttp itself takes off on the way (Authorization).
            val lost = asked.headers.names().filter { name ->
                asked.headers.values(name).let { given ->
                    given != sent.headers.values(name) && given.any { !LeXiaPlaybackSecurity.isHarmless(name, it) }
                }
            }
            val names = names(synchronized(held) { held[call]?.toList() }.orEmpty() + lost)
            if (names.isEmpty()) return
            val note = Note(siteName(sent.url.host), response.code, names)
            synchronized(notes) { notes[key(film)] = Kept(note, asked.url) }
        } catch (_: Exception) {
            // Only an explanation: never in the film's way.
        }
    }

    private fun key(url: HttpUrl) = url.newBuilder().username("").password("").fragment(null).build().toString()

    fun of(film: String?): Note? {
        val url = film?.toHttpUrlOrNull() ?: return null
        return synchronized(notes) { notes[key(url)]?.note }
    }

    /** It plays, or a player opens it anew: whatever stops it from now on has a reason of its own. */
    fun forget(film: String?) {
        val url = film?.toHttpUrlOrNull() ?: return
        synchronized(notes) { if (notes.isNotEmpty()) notes.remove(key(url)) }
    }

    private val HTTP = Regex("""(?i)\bHTTP(?:\s+error)?\s*:?\s*(\d{3})\b""")
    private val ERROR_NAME = Regex("ERROR_CODE_[A-Z_]+")
    private val OTHER_REASON = Regex("(?i)time[d]?[ -]?out|decod(er|ing)|unable to resolve|unknownhost|connection (reset|refused)|failed to connect")

    /**
     * The note of [film] when it may explain [error], the player's last message: only when that message
     * reports the very refusal that was noted. One that names another reason beside it or instead
     * (another HTTP code, the connection, a time limit, the decoder), or none at all, stays as it is.
     */
    fun explains(film: String?, error: String?): Note? {
        if (error.isNullOrBlank() || error == LeXiaPlayerActivity.REASON_TIMEOUT || error == LeXiaPlayerActivity.REASON_WRONG) return null
        val note = of(film) ?: return null
        val codes = HTTP.findAll(error).map { it.groupValues[1] }.toSet()
        if (codes != setOf(note.code.toString())) return null
        if (ERROR_NAME.findAll(error).any { it.value != "ERROR_CODE_IO_BAD_HTTP_STATUS" }) return null
        return note.takeUnless { OTHER_REASON.containsMatchIn(error) }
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
