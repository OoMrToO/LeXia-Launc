package tv.lexia.launcher

import com.nuvio.tv.LeXiaResume
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The player's file reader breaking ([LeXiaResume.readerFault]) is told from other errors. */
class ReaderFaultTest {
    @Test
    fun readerBugIsFound() {
        assertTrue(LeXiaResume.readerFault("Unexpected ArrayIndexOutOfBoundsException: length=19; index=29 [ERROR_CODE_IO_UNSPECIFIED]"))
        assertTrue(LeXiaResume.readerFault("Unexpected IllegalStateException [ERROR_CODE_IO_UNSPECIFIED]"))
    }

    @Test
    fun otherErrorsAreLeft() {
        assertFalse(LeXiaResume.readerFault(null))
        assertFalse(LeXiaResume.readerFault("Response code: 403 [ERROR_CODE_IO_BAD_HTTP_STATUS]"))
        assertFalse(LeXiaResume.readerFault("Unexpected end of stream"))
    }
}
