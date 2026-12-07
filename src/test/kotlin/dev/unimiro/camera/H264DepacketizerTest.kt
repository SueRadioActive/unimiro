package dev.unimiro.camera

import kotlin.test.Test
import kotlin.test.assertEquals

class H264DepacketizerTest {
    private fun rtp(
        seq: Int,
        vararg payload: Int,
    ): ByteArray =
        byteArrayOf(0x80.toByte(), 96, (seq shr 8).toByte(), seq.toByte(), 0, 0, 0, 0, 0, 0, 0, 1) +
            payload.map { it.toByte() }.toByteArray()

    private fun run(
        vararg packets: ByteArray,
        onLoss: () -> Unit = {},
    ): List<Int> {
        val out = java.io.ByteArrayOutputStream()
        val d = H264Depacketizer(out, onLoss)
        packets.forEach { d.add(it, it.size) }
        return out.toByteArray().map { it.toInt() and 0xFF }
    }

    @Test
    fun restoresThePrintersAnnexBStream() {
        // GK3 Pro: FU-A (0x1c) with type 0, payload continues the original "00 00 00 01 67 ..." stream
        val bytes =
            run(
                rtp(1, 0x1c, 0x80, 0, 0, 1, 0x67, 0xAA),
                rtp(2, 0x1c, 0x40, 0, 0, 0, 1, 0x68, 0xBB),
                rtp(3, 0x1c, 0x80, 0, 0, 1, 0x41, 0xCC),
            )
        assertEquals(listOf(0, 0, 0, 1, 0x67, 0xAA, 0, 0, 0, 1, 0x68, 0xBB, 0, 0, 0, 1, 0x41, 0xCC), bytes)
    }

    @Test
    fun keepsPlainAnnexBPackets() {
        // GK3 Pro sends its real SPS/PPS and some slices as plain Annex-B packets (first payload byte 0x00)
        val bytes =
            run(
                rtp(1, 0, 0, 0, 1, 0x67, 0xAA),
                rtp(2, 0, 0, 0, 1, 0x68, 0xBB),
                rtp(3, 0x1c, 0x80, 0, 0, 1, 0x41, 0xCC),
                rtp(4, 0, 0, 1, 0x41, 0xDD),
                rtp(5, 0, 7, 7, 7, 7), // type 0 without a start code: ignored
            )
        assertEquals(listOf(0, 0, 0, 1, 0x67, 0xAA, 0, 0, 0, 1, 0x68, 0xBB, 0, 0, 0, 1, 0x41, 0xCC, 0, 0, 1, 0x41, 0xDD), bytes)
    }

    @Test
    fun startsAtThePacketThatBeginsANal() {
        val bytes =
            run(
                rtp(1, 0x1c, 0x00, 0x09), // continuation of a NAL whose start we never saw: dropped
                rtp(2, 0x1c, 0x80, 0, 0, 1, 0x67, 0x02),
            )
        assertEquals(listOf(0, 0, 0, 1, 0x67, 0x02), bytes)
    }

    @Test
    fun dropsTheRestOfAFrameAfterLossAndReportsIt() {
        var losses = 0
        val bytes =
            run(
                rtp(1, 0x1c, 0x80, 0, 0, 1, 0x67, 0x02),
                rtp(3, 0x1c, 0x00, 0x03), // seq 2 lost: rest of the frame dropped
                rtp(4, 0x1c, 0x80, 0, 0, 1, 0x41, 0x04), // next NAL start: resumes
                onLoss = { losses++ },
            )
        assertEquals(listOf(0, 0, 0, 1, 0x67, 0x02, 0, 0, 0, 1, 0x41, 0x04), bytes)
        assertEquals(1, losses)
    }

    @Test
    fun handlesStandardPackets() {
        val bytes =
            run(
                rtp(1, 24, 0, 2, 0x67, 0x0A, 0, 2, 0x68, 0x0B), // STAP-A: SPS + PPS
                rtp(2, 0x7C, 0x85, 0x0C), // FU-A IDR start
                rtp(3, 0x7C, 0x45, 0x0D), // FU-A IDR end
                rtp(4, 0x41, 0x0E), // single slice
            )
        assertEquals(
            listOf(0, 0, 0, 1, 0x67, 0x0A, 0, 0, 0, 1, 0x68, 0x0B, 0, 0, 0, 1, 0x65, 0x0C, 0x0D, 0, 0, 0, 1, 0x41, 0x0E),
            bytes,
        )
    }
}
