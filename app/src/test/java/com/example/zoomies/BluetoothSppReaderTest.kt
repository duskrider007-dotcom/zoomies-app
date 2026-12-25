package com.example.zoomies

import com.example.zoomies.data.obd.pumpReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.LinkedBlockingQueue

/**
 * Regression tests for the crash on the raw SppReader thread: an InterruptedException escaping
 * the reader killed the whole process ("Zoomies stopped" while the app was closed). The reader
 * must always end quietly and always append EOF.
 */
class BluetoothSppReaderTest {

    private val eof = ByteArray(0)

    private class FakeStream(private val reads: MutableList<() -> Int>) : InputStream() {
        override fun read(): Int =
            if (reads.isEmpty()) -1 else reads.removeAt(0)()
    }

    @Test
    fun forwardsBytesThenOffersEof() {
        val queue = LinkedBlockingQueue<ByteArray>()
        var stopped = false
        val input = FakeStream(mutableListOf({ 0x41 }, { 0x42 }, { -1 }))

        pumpReader(input, queue, eof) { stopped = true }

        assertTrue(stopped)
        assertEquals(2, queue.size)
        val chunk = queue.poll()!!
        assertEquals("AB", String(chunk, Charsets.US_ASCII))
        assertSame("EOF sentinel wakes a waiting sendAndReceive", eof, queue.poll())
    }

    @Test
    fun interruptedThreadDoesNotThrow() {
        var uncaught: Throwable? = null
        val queue = LinkedBlockingQueue<ByteArray>()
        // A socket read is not interruptible; a stream that surfaces the leftover flag as an
        // IOException (or any other failure) must still end the reader cleanly. Throwing a
        // checked InterruptedException from read() is not possible, so this models the same
        // state: the thread is interrupted when it reaches the read.
        val input = FakeStream(mutableListOf({
            Thread.currentThread().interrupt()
            throw IOException("closed after interrupt")
        }))

        val thread = Thread({ pumpReader(input, queue, eof) { } }, "SppReaderTest")
        thread.setUncaughtExceptionHandler { _, e -> uncaught = e }
        thread.start()
        thread.join(5_000)

        assertNull("No exception may escape the reader thread", uncaught)
        assertTrue("Reader ended", !thread.isAlive)
        assertSame(eof, queue.poll())
    }

    @Test
    fun unexpectedRuntimeExceptionIsContained() {
        var uncaught: Throwable? = null
        val queue = LinkedBlockingQueue<ByteArray>()
        val input = FakeStream(mutableListOf({ throw IllegalStateException("unexpected") }))

        val thread = Thread({ pumpReader(input, queue, eof) { } }, "SppReaderTest")
        thread.setUncaughtExceptionHandler { _, e -> uncaught = e }
        thread.start()
        thread.join(5_000)

        assertNull("A Throwable from read() must not reach the uncaught handler", uncaught)
        assertSame(eof, queue.poll())
    }

    @Test
    fun failingCleanupStillOffersEof() {
        val queue = LinkedBlockingQueue<ByteArray>()
        val input = FakeStream(mutableListOf({ -1 }))

        pumpReader(input, queue, eof) { throw IllegalStateException("cleanup failed") }

        assertSame(eof, queue.poll())
    }
}
