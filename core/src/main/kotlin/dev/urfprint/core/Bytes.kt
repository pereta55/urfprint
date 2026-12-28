package dev.urfprint.core

import java.io.ByteArrayOutputStream
import java.io.OutputStream

internal fun OutputStream.writeUInt32BE(v: Int) {
    write((v ushr 24) and 0xFF)
    write((v ushr 16) and 0xFF)
    write((v ushr 8) and 0xFF)
    write(v and 0xFF)
}

/** Read a big-endian uint32 from [a] at [off]. */
internal fun ByteArray.readUInt32BE(off: Int): Int =
    ((this[off].toInt() and 0xFF) shl 24) or
        ((this[off + 1].toInt() and 0xFF) shl 16) or
        ((this[off + 2].toInt() and 0xFF) shl 8) or
        (this[off + 3].toInt() and 0xFF)

/** Read a big-endian uint32 from [a] at [off] as an unsigned Long. */
internal fun ByteArray.readUInt32BEUnsigned(off: Int): Long =
    ((this[off].toLong() and 0xFF) shl 24) or
        ((this[off + 1].toLong() and 0xFF) shl 16) or
        ((this[off + 2].toLong() and 0xFF) shl 8) or
        (this[off + 3].toLong() and 0xFF)

internal fun ByteArrayOutputStream.writeUInt32BE(v: Int) {
    (this as OutputStream).writeUInt32BE(v)
}
