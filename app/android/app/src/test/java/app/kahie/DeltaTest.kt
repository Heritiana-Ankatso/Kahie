package app.kahie

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.DeflaterOutputStream

/** Delta.kt reads the patches that app/android/ci/delta.py writes (see ci/test_delta.py). */
class DeltaTest {
    private fun zlib(b: ByteArray) = ByteArrayOutputStream().also { o -> DeflaterOutputStream(o).use { it.write(b) } }.toByteArray()

    private fun longs(vararg v: Long) = ByteBuffer.allocate(8 * v.size).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putLong(it) } }.array()

    private fun patch(newSize: Long, ctrl: ByteArray, diff: ByteArray, extra: ByteArray): ByteArray {
        val c = zlib(ctrl)
        val d = zlib(diff)
        return "KAHIEDF1".toByteArray() + longs(newSize, c.size.toLong(), d.size.toLong()) + c + d + zlib(extra)
    }

    private fun run(old: ByteArray, patch: ByteArray): ByteArray {
        val dir = createTempDirectory()
        val o = File(dir, "old").apply { writeBytes(old) }
        val p = File(dir, "patch").apply { writeBytes(patch) }
        val out = File(dir, "out")
        try {
            Delta.apply(o, p, out)
            return out.readBytes()
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun createTempDirectory(): File = kotlin.io.path.createTempDirectory("delta").toFile()

    @Test fun sameAsPythonHandMadePatch() {
        val diff = byteArrayOf(0, 0, 0, 0, 1, 0, 0, 0, 0, 0)
        val p = patch(11, longs(5, 1, 6, 5, 0, 0), diff, "!".toByteArray())
        assertArrayEquals("hellp!world".toByteArray(), run("hello, old world".toByteArray(), p))
    }

    @Test fun bytesWrapAround() {
        val p = patch(2, longs(2, 0, 0), byteArrayOf(1, -1), ByteArray(0))
        assertArrayEquals(byteArrayOf(0, 1), run(byteArrayOf(-1, 2), p))
    }

    @Test fun largeCopiesCrossBufferBoundaries() {
        val old = ByteArray(300_000) { (it * 31).toByte() }
        val diff = ByteArray(200_000) { if (it % 1000 == 0) 1 else 0 }
        val extra = ByteArray(70_000) { 7 }
        val p = patch(270_000, longs(200_000, 70_000, 50_000), diff, extra)
        val want = ByteArray(270_000) { i -> if (i < 200_000) (old[i] + diff[i]).toByte() else 7 }
        assertArrayEquals(want, run(old, p))
    }

    @Test fun rejectsBadPatches() {
        val old = "abc".toByteArray()
        val good = patch(3, longs(3, 0, 0), ByteArray(3), ByteArray(0))
        assertArrayEquals(old, run(old, good))
        val bad = listOf(
            "BSDIFF40".toByteArray() + good.copyOfRange(8, good.size),
            patch(4, longs(3, 0, 0), ByteArray(3), ByteArray(0)),
            patch(3, longs(4, 0, 0), ByteArray(4), ByteArray(0)),
            patch(3, longs(0, 3, 0), ByteArray(0), "ab".toByteArray()),
            patch(3, longs(-1, 4, 0), ByteArray(0), "abcd".toByteArray()),
        )
        for (b in bad) assertThrows(IOException::class.java) { run(old, b) }
    }
}
