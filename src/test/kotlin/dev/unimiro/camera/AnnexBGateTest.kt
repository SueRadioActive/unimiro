package dev.unimiro.camera

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class AnnexBGateTest {
    private fun nal(
        type: Int,
        vararg body: Int,
    ) = byteArrayOf(0, 0, 0, 1, type.toByte()) + body.map { it.toByte() }.toByteArray()

    private val trailingStartCode = byteArrayOf(0, 0, 1) // completes the last NAL

    private fun run(block: (AnnexBGate) -> Unit): Pair<AnnexBGate, ByteArray> {
        val out = java.io.ByteArrayOutputStream()
        val gate = AnnexBGate(out)
        block(gate)
        return gate to out.toByteArray()
    }

    @Test
    fun passesNothingBeforeTheFirstSps() {
        val (gate, bytes) =
            run { it.write(nal(1, 9) + nal(5, 8) + nal(7, 1) + nal(8, 2) + nal(5, 3) + nal(1, 4) + trailingStartCode) }
        assertContentEquals(nal(7, 1) + nal(8, 2) + nal(5, 3) + nal(1, 4), bytes)
        assertEquals(1L, gate.dropped) // the slice before the SPS (an IDR before it is dropped silently as non-slice)
    }

    @Test
    fun holdsSlicesBackAfterLossUntilTheNextIdr() {
        val (gate, bytes) =
            run {
                it.write(nal(7, 1) + nal(8, 2) + nal(5, 3) + nal(1, 4) + nal(1, 5)) // last slice still incomplete
                it.resync() // packets lost while slice 5 was arriving
                it.write(nal(1, 6) + nal(1, 7) + nal(7, 1) + nal(8, 2) + nal(5, 8) + nal(1, 9) + trailingStartCode)
            }
        assertContentEquals(nal(7, 1) + nal(8, 2) + nal(5, 3) + nal(1, 4) + nal(7, 1) + nal(8, 2) + nal(5, 8) + nal(1, 9), bytes)
        assertEquals(1L, gate.resyncs)
        assertEquals(3L, gate.dropped) // slices 5, 6, 7
    }

    @Test
    fun dropsADamagedIdrAndWaitsForTheNext() {
        val (_, bytes) =
            run {
                it.write(nal(7, 1) + nal(8, 2) + nal(5, 3) + nal(1, 4)) // IDR 3 complete, slice 4 incomplete
                it.resync()
                it.write(nal(5, 5) + nal(1, 6) + trailingStartCode) // damaged slice 4 gone, IDR 5 is a fresh start
            }
        assertContentEquals(nal(7, 1) + nal(8, 2) + nal(5, 3) + nal(5, 5) + nal(1, 6), bytes)
    }

    @Test
    fun ignoresLossBeforeTheStreamStarted() {
        val (gate, bytes) =
            run {
                it.resync()
                it.write(nal(7, 1) + nal(5, 2) + trailingStartCode)
            }
        assertContentEquals(nal(7, 1) + nal(5, 2), bytes)
        assertEquals(0L, gate.resyncs)
    }

    @Test
    fun handlesNalsSplitAcrossWrites() {
        val all = nal(7, 1) + nal(8, 2) + nal(5, 3) + trailingStartCode
        val (_, bytes) = run { gate -> for (b in all) gate.write(byteArrayOf(b), 0, 1) }
        assertContentEquals(nal(7, 1) + nal(8, 2) + nal(5, 3), bytes)
    }
}
