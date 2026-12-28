package com.nuvio.tv

import android.app.ActivityManager
import android.content.Context

/**
 * LeXia: not Nuvio code. How much of a film the player keeps in memory. Its stock setting takes up to 137 MB whatever
 * the TV, and the pieces fetched side by side ([LeXiaFourK]: 48 to 64 MB) came on top: about 200 MB, with which the TV
 * ran out of memory and closed LeXia (TV photo, 28 Aralık: 378 MB in all). Now both together fit [totalMb].
 */
object LeXiaFilmMemory {
    /** The player's own most: what a TV with plenty of memory keeps having. */
    private const val STOCK_MB = 137
    /** Never less ahead than this beside the pieces: about 6 seconds of a heavy 4K film, half a minute of a 1080p one. */
    internal const val LEAST_MB = 36

    /** For the film and its pieces together, by the TV's memory (what Android calls it is less than on the box). */
    internal fun totalMb(tvMb: Long): Int = when {
        tvMb <= 0L -> 110
        tvMb < 1_500L -> 84
        tvMb < 2_400L -> 110
        tvMb < 3_300L -> 150
        else -> STOCK_MB + 64
    }

    fun filmMb(tvMb: Long, piecesMb: Int): Int = (totalMb(tvMb) - piecesMb).coerceIn(LEAST_MB, STOCK_MB)

    /** The most of the film kept ahead, in bytes, beside [piecesMb] of pieces. */
    fun bytes(context: Context, piecesMb: Int): Int {
        val tvMb = try {
            val info = ActivityManager.MemoryInfo()
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
            info.totalMem / 1024 / 1024
        } catch (_: Exception) {
            0L
        }
        return filmMb(tvMb, piecesMb) * 1024 * 1024
    }
}
