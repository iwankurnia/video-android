package com.iwankurnia.video.feature.network.nas

import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile

/** Positioned reads, so the player can seek and the scanner can read tags without the whole file. */
interface RandomReader : Closeable {
    val length: Long

    /** Reads up to [len] bytes at [position]; -1 at the end. */
    fun read(position: Long, buffer: ByteArray, offset: Int, len: Int): Int
}

class FileRandomReader(file: File) : RandomReader {
    private val raf = RandomAccessFile(file, "r")
    override val length: Long = raf.length()

    @Synchronized
    override fun read(position: Long, buffer: ByteArray, offset: Int, len: Int): Int {
        if (position >= length) return -1
        raf.seek(position)
        return raf.read(buffer, offset, len)
    }

    override fun close() = raf.close()
}

/** An InputStream over a [RandomReader], from [start]. Closing it closes the reader. */
class RandomReaderInputStream(private val reader: RandomReader, start: Long = 0) : InputStream() {
    private var pos = start

    override fun read(): Int {
        val b = ByteArray(1)
        val n = read(b, 0, 1)
        return if (n <= 0) -1 else b[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        val n = reader.read(pos, b, off, len)
        if (n > 0) pos += n
        return n
    }

    override fun skip(n: Long): Long {
        val s = n.coerceAtMost(reader.length - pos).coerceAtLeast(0)
        pos += s
        return s
    }

    override fun available(): Int = (reader.length - pos).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()

    override fun close() = reader.close()
}

/**
 * Small block cache in front of a network reader: tag parsers make many tiny reads near the start
 * and the end of a file, which would each be a round trip to the NAS otherwise.
 */
class CachedReader(private val inner: RandomReader, private val blockSize: Int = 64 * 1024, private val maxBlocks: Int = 8) : RandomReader {
    override val length: Long get() = inner.length
    private val blocks = object : LinkedHashMap<Long, ByteArray>(maxBlocks, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean = size > maxBlocks
    }

    @Synchronized
    override fun read(position: Long, buffer: ByteArray, offset: Int, len: Int): Int {
        if (position >= length) return -1
        if (len == 0) return 0
        val index = position / blockSize
        val block = blocks[index] ?: load(index) ?: return -1
        val inBlock = (position - index * blockSize).toInt()
        if (inBlock >= block.size) return -1
        val n = minOf(len, block.size - inBlock)
        System.arraycopy(block, inBlock, buffer, offset, n)
        return n
    }

    private fun load(index: Long): ByteArray? {
        val start = index * blockSize
        val size = minOf(blockSize.toLong(), length - start).toInt()
        if (size <= 0) return null
        val buf = ByteArray(size)
        var got = 0
        while (got < size) {
            val n = inner.read(start + got, buf, got, size - got)
            if (n <= 0) break
            got += n
        }
        val block = if (got == size) buf else buf.copyOf(got)
        blocks[index] = block
        return block
    }

    override fun close() = inner.close()
}
