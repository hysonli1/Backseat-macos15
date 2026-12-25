package dev.backseat.android.audio

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class VoiceSessionPipelineTest {

    private fun chunkOf(byteValue: Int, size: Int = 2_048): ByteArray =
        ByteArray(size) { ((byteValue + it) and 0xFF).toByte() }

    private fun concatAll(items: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        items.forEach { out.write(it) }
        return out.toByteArray()
    }

    @Test
    fun fastNetworkSendsChunksIndividuallyInOrder() = runBlocking {
        val received = mutableListOf<Pair<Int, ByteArray>>()
        val sentEvents = mutableListOf<Triple<Int, Long, Int>>()
        val pipeline = MicUploadPipeline(
            sendChunk = { seq, pcm -> received += seq to pcm },
            maxQueuedChunks = 16,
            maxBatchBytes = 32_768,
        )
        pipeline.start(
            scope = this,
            onSent = { chunks, bytes, coalesced -> sentEvents += Triple(chunks, bytes, coalesced) },
            onError = { error("unexpected error: $it") },
        )

        val expected = (0 until 5).map { idx -> chunkOf(idx * 17, 1_024) }
        expected.forEach { chunk ->
            assertTrue(pipeline.enqueue(chunk))
            delay(25)
        }
        pipeline.finishInput()
        pipeline.awaitDrain(2_000)

        assertEquals(listOf(0, 1, 2, 3, 4), received.map { it.first })
        assertEquals(0, pipeline.coalescedBatches)
        assertEquals(5, pipeline.chunksSent)
        assertEquals(4, pipeline.lastSeq())
        assertEquals(0L, pipeline.droppedBytes)
        assertArrayEquals(concatAll(expected), concatAll(received.map { it.second }))
        assertEquals(Triple(5, 5_120L, 0), sentEvents.last())
    }

    @Test
    fun slowNetworkCoalescesBackloggedChunksWithoutDroppingBytes() = runBlocking {
        val received = mutableListOf<Pair<Int, ByteArray>>()
        val pipeline = MicUploadPipeline(
            sendChunk = { seq, pcm ->
                delay(40)
                received += seq to pcm
            },
            maxQueuedChunks = 64,
            maxBatchBytes = 8_192,
        )
        pipeline.start(
            scope = this,
            onSent = { _, _, _ -> },
            onError = { error("unexpected error: $it") },
        )

        val expected = (0 until 12).map { idx -> chunkOf(idx * 13, 2_048) }
        expected.forEach { assertTrue(pipeline.enqueue(it)) }
        pipeline.finishInput()
        pipeline.awaitDrain(3_000)

        assertTrue("expected coalescing to occur", pipeline.coalescedBatches > 0)
        assertTrue("expected every batch <= maxBatchBytes", received.all { it.second.size <= 8_192 })
        assertEquals((0 until received.size).toList(), received.map { it.first })
        assertEquals(received.size - 1, pipeline.lastSeq())
        assertEquals(0L, pipeline.droppedBytes)
        assertArrayEquals(concatAll(expected), concatAll(received.map { it.second }))
    }

    @Test
    fun carryOverChunkExceedingMaxBatchBytesIsPreservedInNextBatch() = runBlocking {
        val received = mutableListOf<Pair<Int, ByteArray>>()
        val pipeline = MicUploadPipeline(
            sendChunk = { seq, pcm ->
                delay(20)
                received += seq to pcm
            },
            maxQueuedChunks = 16,
            maxBatchBytes = 5_000,
        )
        pipeline.start(
            scope = this,
            onSent = { _, _, _ -> },
            onError = { error("unexpected error: $it") },
        )

        val c0 = chunkOf(1, 2_048)
        val c1 = chunkOf(2, 2_048)
        val c2 = chunkOf(3, 2_048) // 2048+2048+2048 = 6144 > 5000 -> must carry over
        val c3 = chunkOf(4, 2_048)
        listOf(c0, c1, c2, c3).forEach { assertTrue(pipeline.enqueue(it)) }
        pipeline.finishInput()
        pipeline.awaitDrain(2_000)

        assertEquals(2, received.size)
        assertEquals(listOf(0, 1), received.map { it.first })
        assertArrayEquals(concatAll(listOf(c0, c1)), received[0].second)
        assertArrayEquals(concatAll(listOf(c2, c3)), received[1].second)
        assertEquals(0L, pipeline.droppedBytes)
    }

    @Test
    fun fullQueueDropsWithoutBlockingAndTracksDroppedBytes() = runBlocking {
        val pipeline = MicUploadPipeline(
            sendChunk = { _, _ -> },
            maxQueuedChunks = 2,
            maxBatchBytes = 8_192,
        )
        // Do not start consumer so queue fills immediately.
        assertTrue(pipeline.enqueue(chunkOf(1, 2_048)))
        assertTrue(pipeline.enqueue(chunkOf(2, 2_048)))
        assertFalse(pipeline.enqueue(chunkOf(3, 1_500)))

        assertEquals(5_596L, pipeline.capturedBytes)
        assertEquals(1_500L, pipeline.droppedBytes)
        assertEquals(2, pipeline.maxQueuedSeen)
    }

    @Test
    fun cancelNowAbortsWithoutDrainingQueuedChunks() = runBlocking {
        val received = mutableListOf<Int>()
        val pipeline = MicUploadPipeline(
            sendChunk = { seq, _ ->
                received += seq
                delay(200)
            },
            maxQueuedChunks = 16,
            maxBatchBytes = 2_048,
        )
        repeat(6) { assertTrue(pipeline.enqueue(chunkOf(it, 2_048))) }
        pipeline.start(scope = this, onSent = { _, _, _ -> }, onError = {})
        delay(20)
        pipeline.cancelNow()
        pipeline.awaitDrain(1_000)

        assertTrue("expected cancel to stop before draining all 6 chunks, got ${received.size}", received.size < 6)
    }

    @Test
    fun uploadExceptionCallsOnErrorAndStopsConsumer() = runBlocking {
        var reportedError: String? = null
        var attempts = 0
        val pipeline = MicUploadPipeline(
            sendChunk = { _, _ ->
                attempts++
                throw IllegalStateException("网络中断")
            },
            maxQueuedChunks = 8,
            maxBatchBytes = 2_048,
        )
        pipeline.start(
            scope = this,
            onSent = { _, _, _ -> error("should not report sent on failure") },
            onError = { reportedError = it },
        )
        assertTrue(pipeline.enqueue(chunkOf(1, 2_048)))
        assertTrue(pipeline.enqueue(chunkOf(2, 2_048)))
        pipeline.finishInput()
        pipeline.awaitDrain(2_000)

        assertEquals("网络中断", reportedError)
        assertEquals(1, attempts)
        assertEquals(0, pipeline.chunksSent)
    }

    @Test
    fun assessAudioIntegrityHandlesShortHealthyZeroSevereAndDroppedCases() {
        assertNull(assessAudioIntegrity(recordingMs = 500, capturedBytes = 0, sentBytes = 0, droppedBytes = 0))
        assertNull(assessAudioIntegrity(recordingMs = 4_000, capturedBytes = 121_600, sentBytes = 121_600, droppedBytes = 0))

        val zeroWarning = assessAudioIntegrity(recordingMs = 2_000, capturedBytes = 64_000, sentBytes = 0, droppedBytes = 0)
        assertNotNull(zeroWarning)
        assertTrue(zeroWarning!!.contains("未上传到任何音频"))

        val severeWarning = assessAudioIntegrity(recordingMs = 4_000, capturedBytes = 32_000, sentBytes = 32_000, droppedBytes = 0)
        assertNotNull(severeWarning)
        assertTrue("expected ~75% loss in '$severeWarning'", severeWarning!!.contains("75%"))

        val droppedWarning = assessAudioIntegrity(recordingMs = 4_000, capturedBytes = 128_000, sentBytes = 120_000, droppedBytes = 8_000)
        assertNotNull(droppedWarning)
        assertTrue(droppedWarning!!.contains("音频丢失"))
    }
}
