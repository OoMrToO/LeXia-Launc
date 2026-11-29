package tv.lexia.launcher

import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * A page's background workers. Once the page is closed (shutdownNow), a late request (a picture,
 * a search) is quietly dropped instead of crashing LeXia (TV, 29 Kasım: crashes leaving pages).
 */
internal object Workers {
    fun single(): ExecutorService = fixed(1)

    fun fixed(n: Int): ExecutorService =
        ThreadPoolExecutor(n, n, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue(), ThreadPoolExecutor.DiscardPolicy())

    fun cached(): ExecutorService =
        ThreadPoolExecutor(0, Int.MAX_VALUE, 60L, TimeUnit.SECONDS, SynchronousQueue(), ThreadPoolExecutor.DiscardPolicy())
}
