package tv.lexia.launcher

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.lang.reflect.InvocationTargetException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Subtitles some sites serve as a ZIP (Nuvio upstream d10939d8a, taken 20 Aralık): the subtitle
 * inside is read instead of the archive's bytes (which left the subtitle blank). The reader is
 * internal to the player module, so it is reached by name.
 */
class SubtitleZipTest {
    private val srt = "1\n00:00:01,000 --> 00:00:02,000\nMerhaba dünya\n"

    private fun decode(body: ResponseBody): String {
        val cls = Class.forName("com.nuvio.tv.core.player.SubtitleDownloadBody")
        val instance = cls.getField("INSTANCE").get(null)
        // The last one: the episode playing, for an archive with a whole season in it (1.2.0).
        val m = cls.getDeclaredMethod("decode", ResponseBody::class.java, String::class.java, Integer::class.java,
            Class.forName("com.nuvio.tv.core.player.SubtitleEpisode"))
        return try {
            m.invoke(instance, body, "tr", null, null) as String
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
    }

    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, bytes) in files) {
                z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun body(bytes: ByteArray) = bytes.toResponseBody("application/x-subrip".toMediaType())

    @Test fun plainSubtitleIsUnchanged() {
        assertEquals(srt, decode(body(srt.toByteArray(Charsets.UTF_8))))
    }

    @Test fun subtitleInsideZipIsRead() {
        val text = decode(body(zip("readme.txt" to "x".toByteArray(), "film.tr.srt" to srt.toByteArray(Charsets.UTF_8))))
        assertTrue(text, "Merhaba dünya" in text)
    }

    /** Several subtitles: the largest (a forced-only file is small). macOS leftovers are skipped. */
    @Test fun largestSubtitleWinsAndMacLeftoversAreSkipped() {
        val forced = "1\n00:00:01,000 --> 00:00:02,000\nX\n"
        val text = decode(
            body(
                zip(
                    "__MACOSX/._film.srt" to ByteArray(4000) { 1 },
                    "forced.srt" to forced.toByteArray(),
                    "full.srt" to srt.toByteArray(Charsets.UTF_8)
                )
            )
        )
        assertTrue(text, "Merhaba dünya" in text)
    }

    /** RAR and an empty ZIP are refused at once (no retry, no blank subtitle). */
    @Test fun unusableArchivesAreRefused() {
        val rar = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1a, 0x07, 0x00, 0x01)
        for (bytes in listOf(rar, zip("notes.txt" to "x".toByteArray()))) {
            try {
                decode(body(bytes))
                fail("expected a refusal")
            } catch (e: java.io.IOException) {
                assertEquals("com.nuvio.tv.core.player.SubtitleArchiveException", e.javaClass.name)
            }
        }
    }
}
