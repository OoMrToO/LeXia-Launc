package com.nuvio.tv.ui.screens.player.autosync

/**
 * LeXia (29 Aralık): how deep an MP4 file's boxes are read one inside the other. The reader calls itself for each, so
 * a file made with a hundred thousand of them ran out of stack and would close LeXia. A film's own are four deep.
 */
internal object LeXiaMp4Depth {
    private const val MOST = 32

    fun tooDeep(depth: Int): Boolean = depth > MOST
}
