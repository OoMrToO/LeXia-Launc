package tv.lexia.launcher

/** Names that came from outside (add-ons, providers, sites) as they are shown: never the borrowed engine's name. */
object Names {
    private val engine = Regex("(?i)\\bnuvio\\b[\\s:·|-]*")

    fun shown(raw: String): String {
        val s = raw.replace(engine, "").trim()
        return s.ifEmpty { if (raw.isBlank()) raw else "Sağlayıcı" }
    }

    /**
     * An error as the user reads it: LeXia's own Turkish message as it is, the system's English
     * ones ("Unable to resolve host …", "timeout") said in plain Turkish, anything else [fallback].
     */
    fun why(e: Throwable?, fallback: String): String {
        var c: Throwable? = e
        repeat(4) {
            when (c) {
                null -> return fallback
                is java.net.UnknownHostException -> return "İnternet bağlantısı yok."
                is java.net.SocketTimeoutException -> return "Sunucu zamanında cevap vermedi."
                is java.net.ConnectException -> return "Sunucuya bağlanılamadı."
                is javax.net.ssl.SSLException -> return "Güvenli bağlantı kurulamadı."
            }
            val m = c?.message?.trim().orEmpty()
            if (m.isNotEmpty() && turkish.containsMatchIn(m)) return Names.shown(m)
            c = c?.cause
        }
        return fallback
    }

    private val turkish = Regex("[çğıöşüÇĞİÖŞÜ]|\\b(gir|eklenti|sunucu|adres|kaynak|depo)\\b", RegexOption.IGNORE_CASE)
}
