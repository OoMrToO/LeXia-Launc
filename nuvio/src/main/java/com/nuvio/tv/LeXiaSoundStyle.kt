package com.nuvio.tv

/**
 * "Ses tarzı" (26 Aralık, the owner: "4. Okey"): the sound's settings chosen as one, with a name that says what
 * is heard; what each of them does alone is under "İnce ayar". The player's panel and Ayarlar show the same four.
 */
class LeXiaSoundStyle private constructor(val name: String, val hint: String, val mix: Mix) {

    /** The settings themselves: "TV hoparlörü modu", "Filme göre ses", "Salon hissi", "Diyalog netleştirme" (0, 3 or 6 dB), "Gece sesi". */
    data class Mix(val speaker: Boolean, val character: Boolean, val hall: Boolean, val dialogue: Int, val night: String)

    companion object {
        val ALL = listOf(
            LeXiaSoundStyle("Filmdeki gibi", "Sese hiç dokunulmaz, film nasıl yapıldıysa öyle gelir.", Mix(false, false, false, 0, "off")),
            LeXiaSoundStyle("Sinema", "Salon gibi: müzik ve efektler yankılanıp çevrene yayılır, konuşma önde ve net kalır.", Mix(true, true, true, 3, "off")),
            LeXiaSoundStyle("Net konuşma", "Biri konuşunca müzik ve efektler iyice geri çekilir, tek kelime kaçmaz.", Mix(true, false, false, 6, "off")),
            LeXiaSoundStyle("Gece", "Patlamalar kısılır, fısıltılar yükselir, bas duvardan geçmez.", Mix(true, false, false, 3, "medium"))
        )

        /** What the settings are called when they are none of [ALL]. */
        const val OWN = "Kendi ayarın"
        const val OWN_HINT = "İnce ayarda tek tek seçtiklerin."

        /** Which of [ALL] these settings are; -1: the viewer's own. */
        fun of(mix: Mix): Int = ALL.indexOfFirst { it.mix == mix }
    }
}
