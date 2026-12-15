package app.kahie

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.InflaterInputStream

/**
 * Rebuilds a new APK from the installed one and an update patch ("KAHIEDF1", written by
 * `app/android/ci/delta.py`, which documents the format: bsdiff 4 streams in zlib).
 *
 * The result is only trusted after the caller checks its SHA-256 against `update.json`;
 * any error here (or a wrong digest) makes the app download the full APK instead.
 */
object Delta {
    private val MAGIC = "KAHIEDF1".toByteArray(Charsets.US_ASCII)
    private const val BUF = 64 * 1024

    /** Writes the rebuilt file to [out]; [onProgress] gets the bytes written so far. */
    fun apply(old: File, patch: File, out: File, onProgress: (Long) -> Unit = {}) {
        RandomAccessFile(patch, "r").use { p ->
            val head = ByteArray(32)
            p.readFully(head)
            if (!head.copyOfRange(0, 8).contentEquals(MAGIC)) throw IOException("not a Kahie update patch")
            val b = ByteBuffer.wrap(head, 8, 24).order(ByteOrder.LITTLE_ENDIAN)
            val newSize = b.long
            val ctrlLen = b.long
            val diffLen = b.long
            val total = p.length()
            if (newSize < 0 || ctrlLen < 0 || diffLen < 0 || 32 + ctrlLen + diffLen > total) throw IOException("bad patch header")
            DataInputStream(inflate(patch, 32, ctrlLen)).use { ctrl ->
                inflate(patch, 32 + ctrlLen, diffLen).use { diff ->
                    inflate(patch, 32 + ctrlLen + diffLen, total - 32 - ctrlLen - diffLen).use { extra ->
                        RandomAccessFile(old, "r").use { o ->
                            BufferedOutputStream(FileOutputStream(out), BUF).use { w ->
                                run(o, ctrl, diff, extra, w, newSize, onProgress)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun run(
        old: RandomAccessFile, ctrl: DataInputStream, diff: InputStream, extra: InputStream,
        w: BufferedOutputStream, newSize: Long, onProgress: (Long) -> Unit,
    ) {
        val oldSize = old.length()
        val d = ByteArray(BUF)
        val o = ByteArray(BUF)
        var written = 0L
        var oldPos = 0L
        var lastReport = 0L
        val entry = ByteArray(24)
        val e = ByteBuffer.wrap(entry).order(ByteOrder.LITTLE_ENDIAN)
        while (written < newSize) {
            try {
                ctrl.readFully(entry)
            } catch (_: EOFException) {
                throw IOException("patch ends early")
            }
            e.rewind()
            val add = e.long
            val copy = e.long
            val seek = e.long
            if (add < 0 || copy < 0 || written + add + copy > newSize) throw IOException("bad control entry")
            if (oldPos < 0 || oldPos + add > oldSize) throw IOException("control entry out of range")
            old.seek(oldPos)
            var left = add
            while (left > 0) {
                val n = minOf(left, BUF.toLong()).toInt()
                readFully(diff, d, n)
                old.readFully(o, 0, n)
                for (i in 0 until n) d[i] = (d[i] + o[i]).toByte()
                w.write(d, 0, n)
                left -= n
            }
            oldPos += add
            left = copy
            while (left > 0) {
                val n = minOf(left, BUF.toLong()).toInt()
                readFully(extra, d, n)
                w.write(d, 0, n)
                left -= n
            }
            oldPos += seek
            written += add + copy
            if (written - lastReport >= 1 shl 20 || written == newSize) {
                lastReport = written
                onProgress(written)
            }
        }
    }

    private fun readFully(s: InputStream, buf: ByteArray, n: Int) {
        var off = 0
        while (off < n) {
            val r = s.read(buf, off, n - off)
            if (r < 0) throw IOException("patch ends early")
            off += r
        }
    }

    /** A zlib stream stored at [start] for [len] bytes of [file]. */
    private fun inflate(file: File, start: Long, len: Long): InputStream =
        InflaterInputStream(BufferedInputStream(Slice(RandomAccessFile(file, "r"), start, len), BUF))

    private class Slice(private val f: RandomAccessFile, start: Long, len: Long) : InputStream() {
        private var pos = start
        private val end = start + len
        override fun read(): Int {
            if (pos >= end) return -1
            f.seek(pos++)
            return f.read()
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos >= end) return -1
            f.seek(pos)
            val n = f.read(b, off, minOf(len.toLong(), end - pos).toInt())
            if (n > 0) pos += n
            return n
        }
        override fun close() = f.close()
    }
}
