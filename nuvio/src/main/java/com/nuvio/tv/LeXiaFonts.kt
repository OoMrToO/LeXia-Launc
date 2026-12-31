// LeXia's own (not Nuvio code): the player's letters are the home screen's.
package com.nuvio.tv

import android.content.Context
import android.graphics.Typeface
import androidx.compose.ui.text.font.AndroidFont
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

/**
 * Manrope (the font family is still named `Inter` where the player asks for it) from the very files the home screen reads (`Ui.font`), a file for each weight (kullanıcı, 25 Aralık:
 * "playeri vs, görünümleri eşlemediğimiz yer kalmamalı"). Android keeps a font once read, so the player
 * opens with the ones home already has instead of reading and shaping its own changeable one.
 */
object LeXiaFonts {
    private class Letter(val file: String, override val weight: FontWeight) : AndroidFont(FontLoadingStrategy.Blocking, Loader, FontVariation.Settings()) {
        override val style get() = FontStyle.Normal
        override fun equals(other: Any?) = other is Letter && other.file == file
        override fun hashCode() = file.hashCode()
    }

    private object Loader : AndroidFont.TypefaceLoader {
        override fun loadBlocking(context: Context, font: AndroidFont): Typeface? = try {
            Typeface.createFromAsset(context.applicationContext.assets, "fonts/${(font as Letter).file}.ttf")
        } catch (_: Exception) {
            Typeface.create(Typeface.SANS_SERIF, if (font.weight.weight >= 600) Typeface.BOLD else Typeface.NORMAL)
        }

        override suspend fun awaitLoad(context: Context, font: AndroidFont): Typeface? = loadBlocking(context, font)
    }

    val Inter = FontFamily(
        Letter("Manrope_400Regular", FontWeight.Normal),
        Letter("Manrope_500Medium", FontWeight.Medium),
        Letter("Manrope_600SemiBold", FontWeight.SemiBold),
        Letter("Manrope_700Bold", FontWeight.Bold),
        Letter("Manrope_800ExtraBold", FontWeight.ExtraBold)
    )
}
