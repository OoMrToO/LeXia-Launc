package tv.lexia.launcher

import java.text.Collator
import java.util.Locale

/**
 * Names in Turkish alphabetical order: Ç after C, Ö after O, İ beside I, upper and lower case alike. A plain
 * comparison put every name beginning with Ç, Ö, Ş, Ü or İ after Z (25 Aralık: "Çizgi" came after "Zoom").
 */
internal object Abc {
    private val tr: Collator = Collator.getInstance(Locale.forLanguageTag("tr-TR")).apply { strength = Collator.SECONDARY }

    /** Orders by [name], as a dictionary would. */
    fun <T> by(name: (T) -> String): Comparator<T> = Comparator { a, b -> tr.compare(name(a).trim(), name(b).trim()) }
}
