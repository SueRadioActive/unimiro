package dev.unimiro.camera

import java.io.OutputStream

/**
 * Turns H.264 RTP packets into a raw Annex-B byte stream for a player.
 *
 * Handles standard RFC 6184 packets (single NAL, STAP-A, FU-A) and the two GK3 Pro quirks:
 * - The printer cuts its Annex-B stream into FU-A fragments and takes the first byte of the start code (0x00) as
 *   "NAL header", so the reconstructed header is 0x00 and the payload already contains start codes. Such
 *   fragments are written unchanged, which restores the printer's original byte stream.
 * - SPS, PPS and some slices are sent as plain Annex-B packets (payload starts with `00 00 01` or `00 00 00 01`,
 *   RTP "type 0", reserved in RFC 6184). They are written unchanged as well.
 *
 * Output starts at the first packet that begins a NAL. After packet loss the rest of the damaged frame is dropped
 * up to the next packet that begins one, and [onLoss] is called so the consumer can discard its partial NAL.
 */
class H264Depacketizer(
    private val out: OutputStream,
    private val onLoss: () -> Unit = {},
) {
    var packets = 0L
        private set
    var lost = 0L
        private set
    var droppedPackets = 0L
        private set

    private var expectedSeq = -1
    private var skipping = true // until the first packet that begins a NAL

    /** Processes one RTP packet ([len] bytes of [buf]). */
    fun add(
        buf: ByteArray,
        len: Int,
    ) {
        if (len < 13 || (buf[0].toInt() and 0xC0) != 0x80) return
        packets++
        val seq = ((buf[2].toInt() and 0xFF) shl 8) or (buf[3].toInt() and 0xFF)
        if (expectedSeq >= 0) {
            val diff = (seq - expectedSeq) and 0xFFFF
            if (diff >= 0x8000) return // late or duplicate
            if (diff > 0) {
                lost += diff
                skipping = true
                onLoss()
            }
        }
        expectedSeq = (seq + 1) and 0xFFFF

        var start = 12 + (buf[0].toInt() and 0x0F) * 4
        if (buf[0].toInt() and 0x10 != 0 && start + 4 <= len) {
            start += 4 + (((buf[start + 2].toInt() and 0xFF) shl 8) or (buf[start + 3].toInt() and 0xFF)) * 4
        }
        val end = len - if (buf[0].toInt() and 0x20 != 0) buf[len - 1].toInt() and 0xFF else 0
        if (start >= end) return

        when (buf[start].toInt() and 0x1F) {
            0 -> if (isAnnexB(buf, start, end)) unit { out.write(buf, start, end - start) } else droppedPackets++
            in 1..23 -> unit { writeNal(buf, start, end) }
            24 -> unit { writeStap(buf, start, end) }
            28 -> fuA(buf, start, end)
            else -> droppedPackets++
        }
    }

    private fun fuA(
        buf: ByteArray,
        start: Int,
        end: Int,
    ) {
        if (start + 2 > end) return
        val fu = buf[start + 1].toInt() and 0xFF
        if (fu and 0x80 == 0) { // continuation
            if (skipping) droppedPackets++ else out.write(buf, start + 2, end - start - 2)
            return
        }
        val header = (buf[start].toInt() and 0xE0) or (fu and 0x1F)
        unit {
            if (header and 0x1F != 0) out.write(START_CODE) // header 0x00 is the printer's start code byte, see above
            out.write(header)
            out.write(buf, start + 2, end - start - 2)
        }
    }

    /** Writes a unit that begins a new NAL, unless the data since the last loss is still being skipped. */
    private inline fun unit(write: () -> Unit) {
        skipping = false
        write()
    }

    private fun writeNal(
        buf: ByteArray,
        start: Int,
        end: Int,
    ) {
        out.write(START_CODE)
        out.write(buf, start, end - start)
    }

    private fun writeStap(
        buf: ByteArray,
        start: Int,
        end: Int,
    ) {
        var o = start + 1
        while (o + 2 <= end) {
            val size = ((buf[o].toInt() and 0xFF) shl 8) or (buf[o + 1].toInt() and 0xFF)
            if (size == 0 || o + 2 + size > end) break
            writeNal(buf, o + 2, o + 2 + size)
            o += 2 + size
        }
    }

    internal companion object {
        private val START_CODE = byteArrayOf(0, 0, 0, 1)

        /** True if buf[start, end) begins with an Annex-B start code (`00 00 01` or `00 00 00 01`). */
        fun isAnnexB(
            buf: ByteArray,
            start: Int,
            end: Int,
        ): Boolean =
            end - start >= 4 &&
                buf[start].toInt() == 0 &&
                buf[start + 1].toInt() == 0 &&
                (buf[start + 2].toInt() == 1 || (buf[start + 2].toInt() == 0 && buf[start + 3].toInt() == 1))
    }
}
