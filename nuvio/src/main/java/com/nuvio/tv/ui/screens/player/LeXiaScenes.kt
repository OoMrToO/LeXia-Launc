// LeXia: not Nuvio code.
package com.nuvio.tv.ui.screens.player

import androidx.compose.runtime.mutableStateOf

/**
 * "Sahneler" in "⋯ Diğer". The scenes are the file's own list, read once as the film starts; a slow moment then, or
 * a file without one, and the line was simply not there: nobody could tell why (26 Aralık). Now the line is always
 * there and says what is so, and the file is asked once more when the list is opened without them.
 */
internal object LeXiaScenes {
    /** The file is being asked now. */
    val looking = mutableStateOf(false)
    private var asked = ""

    suspend fun again(c: PlayerRuntimeController) {
        // The other player lists them itself, all the time.
        val url = c.currentStreamUrl
        if (c._uiState.value.chapters.isNotEmpty() || asked == url || c.isUsingMpvEngine()) return
        looking.value = true
        try {
            // The first reading may still be on its way.
            c.exoChapterLoadJob?.join()
            if (c._uiState.value.chapters.isEmpty()) {
                c.loadExoChapters()
                c.exoChapterLoadJob?.join()
            }
            asked = url
        } finally {
            looking.value = false
        }
    }
}
