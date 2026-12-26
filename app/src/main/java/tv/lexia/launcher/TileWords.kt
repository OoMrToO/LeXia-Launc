package tv.lexia.launcher

/**
 * The last line of a source's tile, which has room for some seventeen letters (26 Aralık: "Altyazılı · 3 seçe…",
 * "Bu TV'de takılab…"). The whole sentence is said where there is room for it: in the message and in the site's list.
 */
internal object TileWords {
    private val SHORT = mapOf(
        "Bu TV'de renkleri bozuk görünebilir" to "Rengi bozulabilir",
        "Bu TV'de takılabilir" to "Takılabilir",
        "Bu TV'de sesi çıkmayabilir" to "Sesi çıkmayabilir",
        "Bir süre denenmiyor" to "Biraz ara verildi",
        "Oynatırken denendi, açılmadı" to "Denendi, açılmadı",
        "Kaynak zamanında açılmadı" to "Geç yanıt verdi",
        "Kaynak başka bir film ya da bölüm açtı" to "Başka film açtı",
        "Kaynağın bağlantı süresi dolmuş" to "Süresi dolmuş",
        "Kaynak bu dosyayı kaldırmış" to "Kaldırılmış",
        "Kaynak şu an çok yoğun" to "Şu an çok yoğun",
        "Kaynağın sunucusu yanıt vermedi" to "Yanıt vermedi",
        "Kaynağın sunucusuna ulaşılamadı" to "Ulaşılamadı",
        "İnternet bağlantısı koptu" to "İnternet koptu",
        "Bu TV bu görüntü biçimini açamadı" to "TV açamadı",
        "Kaynak video yerine başka bir şey gönderdi" to "Video değilmiş",
        "Kaynak açılmadı" to "Açılmadı"
    )

    /** Why this source may not play, in the tile's few letters. */
    fun warning(whole: String): String = SHORT[whole] ?: whole

    /** What one hears and how many files the site has: "Altyazılı · 3 adet". */
    fun heard(sound: String, files: Int): String = when {
        files <= 1 -> sound
        sound.isBlank() -> "$files adet"
        // The longest of them leaves room for the number alone, and for one digit of it.
        sound.length > 10 -> if (files < 10) "$sound · $files" else sound
        else -> "$sound · $files adet"
    }
}
