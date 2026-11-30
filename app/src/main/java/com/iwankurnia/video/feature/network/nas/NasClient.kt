package com.iwankurnia.video.feature.network.nas

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * One share, as Video uses it: list folders and read files at any position. Every call blocks
 * (the player's loader thread, the folder page and the download service all run off the main thread) and every failure leaves as a worded [IOException] (see [NasErrors]).
 */
interface NasClient : java.io.Closeable {
    val share: NasShare
    val isConnected: Boolean
    val isRetired: Boolean

    fun list(path: String): List<NasEntry>
    fun stat(path: String): NasEntry?

    /** Random access; [knownLength] (from a listing) saves a round trip where the protocol needs one. */
    fun openRandom(path: String, knownLength: Long = -1): RandomReader
    fun openRead(path: String): InputStream

    fun closeIfIdle(now: Long)
    fun retire()
}

/**
 * One reused connection per share (SMB session, SSH session): made on first use, dropped after
 * [IDLE_MS] without use (never while a reader is open or a call runs), and made again once when it
 * turns out to be dead. The same scheme as Files' PooledSource.
 */
abstract class PooledClient<C : Any>(final override val share: NasShare) : NasClient {
    private var conn: C? = null
    @Volatile private var lastUsed = 0L
    private val openReaders = AtomicInteger(0)
    private val inFlight = AtomicInteger(0)
    @Volatile private var retired = false

    protected abstract fun connect(): C
    protected abstract fun isAlive(c: C): Boolean
    protected abstract fun disconnect(c: C)

    /** True when [e] means the connection itself died (worth one reconnect), not a refusal. */
    protected abstract fun isConnectionFailure(e: Throwable): Boolean

    override val isConnected: Boolean get() = synchronized(this) { conn?.let { runCatching { isAlive(it) }.getOrDefault(false) } == true }
    override val isRetired: Boolean get() = retired

    @Synchronized
    private fun connection(): Pair<C, Boolean> {
        conn?.let { c ->
            if (runCatching { isAlive(c) }.getOrDefault(false)) {
                lastUsed = System.currentTimeMillis()
                return c to false
            }
            conn = null
            runCatching { disconnect(c) }
        }
        val fresh = try {
            connect()
        } catch (e: Throwable) {
            if (e is InterruptedException) throw e
            throw NasErrors.map(e, share)
        }
        conn = fresh
        lastUsed = System.currentTimeMillis()
        return fresh to true
    }

    @Synchronized
    protected fun drop() {
        conn?.let { runCatching { disconnect(it) } }
        conn = null
    }

    /** Runs [block] on the connection; reconnects once if an older connection turns out dead. */
    protected fun <T> io(block: (C) -> T): T {
        inFlight.incrementAndGet()
        try {
            val (c, fresh) = connection()
            try {
                return block(c)
            } catch (e: Throwable) {
                if (e is InterruptedException) throw e
                if (fresh || !isConnectionFailure(e)) throw NasErrors.map(e, share)
                drop()
            }
            val (again, _) = connection()
            try {
                return block(again)
            } catch (e: Throwable) {
                if (e is InterruptedException) throw e
                if (isConnectionFailure(e)) drop()
                throw NasErrors.map(e, share)
            }
        } finally {
            inFlight.decrementAndGet()
            touch()
        }
    }

    protected fun touch() {
        lastUsed = System.currentTimeMillis()
    }

    /** A reader that counts as "in use" while open and words its errors. */
    protected fun guard(length: Long, readAt: (Long, ByteArray, Int, Int) -> Int, onClose: () -> Unit): RandomReader {
        openReaders.incrementAndGet()
        val closed = AtomicBoolean(false)
        return object : RandomReader {
            override val length: Long = length

            @Synchronized
            override fun read(position: Long, buffer: ByteArray, offset: Int, len: Int): Int {
                if (position >= this.length) return -1
                if (len == 0) return 0
                touch()
                return wrap { readAt(position, buffer, offset, len) }
            }

            override fun close() {
                if (!closed.compareAndSet(false, true)) return
                try {
                    runCatching(onClose)
                } finally {
                    openReaders.decrementAndGet()
                    touch()
                }
            }
        }
    }

    protected fun guard(input: InputStream, onClose: () -> Unit): InputStream {
        openReaders.incrementAndGet()
        val closed = AtomicBoolean(false)
        return object : FilterInputStream(input) {
            override fun read(): Int = wrap { super.read() }
            override fun read(b: ByteArray, off: Int, len: Int): Int = wrap { touch(); super.read(b, off, len) }
            override fun skip(n: Long): Long = wrap { super.skip(n) }
            override fun close() {
                if (!closed.compareAndSet(false, true)) return
                try {
                    runCatching { super.close() }
                } finally {
                    runCatching(onClose)
                    openReaders.decrementAndGet()
                    touch()
                }
            }
        }
    }

    private inline fun <T> wrap(block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw NasErrors.map(e, share)
    } catch (e: RuntimeException) {
        throw NasErrors.map(e, share)
    }

    @Synchronized
    override fun closeIfIdle(now: Long) {
        if (conn == null || openReaders.get() > 0 || inFlight.get() > 0) return
        val limit = if (retired) RETIRED_MS else IDLE_MS
        if (now - lastUsed > limit) drop()
    }

    override fun retire() {
        retired = true
    }

    override fun close() = drop()

    companion object {
        const val IDLE_MS = 60_000L
        const val RETIRED_MS = 5_000L
    }
}
