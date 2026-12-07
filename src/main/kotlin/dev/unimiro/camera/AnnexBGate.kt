package dev.unimiro.camera

import java.io.OutputStream

/**
 * Filters the raw H.264 Annex-B byte stream of the GK3 Pro camera before it reaches the player.
 *
 * - Nothing is passed on until the first SPS arrives, so the player never starts on a slice it cannot decode.
 * - After packet loss ([resync], called by [H264Depacketizer]) the damaged NAL is discarded and no slice is passed on
 *   until the next IDR. The stream has no B frames and only one reference frame, so a lost slice makes every later
 *   picture smear until then; the player keeps showing its last good picture instead.
 *
 * NAL boundaries are found in the byte stream itself (start codes), because the printer's RTP fragments do not
 * always start at them. One NAL is held back until the next start code shows that it is complete.
 */
class AnnexBGate(
    private val out: OutputStream,
) : OutputStream() {
    private var buf = ByteArray(1 shl 18)
    private var len = 0
    private var scanned = 0
    private var startAt = -1

    private var started = false
    private var waitingForIdr = false
    private var discardCurrent = false

    /** Times the stream was held back after packet loss. */
    var resyncs = 0L
        private set

    /** Slices not passed on (held back or before the first SPS). */
    var dropped = 0L
        private set

    /** Packets were lost: drop the NAL being received and hold slices back until the next IDR. */
    fun resync() {
        if (!started) return
        if (!waitingForIdr) resyncs++
        waitingForIdr = true
        discardCurrent = true
    }

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(
        b: ByteArray,
        off: Int,
        count: Int,
    ) {
        if (len + count > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, len + count))
        System.arraycopy(b, off, buf, len, count)
        len += count
        // Find start codes (00 00 01); every complete NAL lies between two of them.
        var i = maxOf(scanned - 2, 0)
        while (i + 2 < len) {
            if (buf[i].toInt() == 0 && buf[i + 1].toInt() == 0 && buf[i + 2].toInt() == 1) {
                if (startAt >= 0) handle(startAt + 3, i)
                startAt = i
                i += 3
            } else {
                i++
            }
        }
        scanned = len
        if (startAt > 0) {
            // keep only the NAL that is still incomplete
            System.arraycopy(buf, startAt, buf, 0, len - startAt)
            len -= startAt
            scanned = len
            startAt = 0
        } else if (startAt < 0 && len > MAX_WITHOUT_START_CODE) {
            len = 0 // not a video stream: do not grow forever
            scanned = 0
        }
    }

    override fun flush() = out.flush()

    override fun close() = out.close()

    /** Handles the NAL in buf[from, to) (to may include trailing zero bytes of the next 4-byte start code). */
    private fun handle(
        from: Int,
        toRaw: Int,
    ) {
        var to = toRaw
        while (to > from && buf[to - 1].toInt() == 0) to--
        if (to <= from) return
        val type = buf[from].toInt() and 0x1f
        if (discardCurrent) {
            discardCurrent = false
            if (type == NAL_SLICE || type == NAL_IDR) dropped++
            return
        }
        val pass =
            when (type) {
                NAL_SPS -> {
                    started = true
                    true
                }
                NAL_IDR -> {
                    waitingForIdr = false
                    started
                }
                NAL_SLICE -> (started && !waitingForIdr).also { if (!it) dropped++ }
                else -> started
            }
        if (pass) {
            out.write(START_CODE)
            out.write(buf, from, to - from)
            out.flush()
        }
    }

    private companion object {
        val START_CODE = byteArrayOf(0, 0, 0, 1)
        const val MAX_WITHOUT_START_CODE = 1 shl 24
        const val NAL_SLICE = 1
        const val NAL_IDR = 5
        const val NAL_SPS = 7
    }
}
