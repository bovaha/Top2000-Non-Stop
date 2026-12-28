package nl.top2000.radio2skipper.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class DelayedMp3BufferTest {

    @Test
    fun `warm buffer bursts full 2500ms immediately on Sonos connect and paces smoothly`() {
        val fakeClock = AtomicLong(10_000L)
        val buf = DelayedMp3Buffer(maxMillis = 35_000L, clockMs = { fakeClock.get() })

        // Push 10 seconds of chunks (every 500ms: t=10000..19500)
        for (i in 0 until 20) {
            fakeClock.set(10_000L + i * 500L)
            buf.push(byteArrayOf(i.toByte()))
        }
        // Now at t = 20_000ms, delay = 4.0s (targetMs = 16_000ms), burst = 2.5s (start = 13_500ms)
        fakeClock.set(20_000L)

        val received = mutableListOf<Int>()
        val running = AtomicBoolean(true)
        buf.streamDelayed(
            getDelaySeconds = { 4.0f },
            isRunning = { running.get() },
            onBytes = { chunk ->
                received.add(chunk[0].toInt())
                // Stop right after initial burst completes (chunks at 13500, 14000, 14500, 15000, 15500, 16000 -> indices 7..12)
                if (received.size >= 6) running.set(false)
            },
            burstMillis = 2_500L,
        )

        assertEquals(listOf(7, 8, 9, 10, 11, 12), received)
    }

    @Test
    fun `cold start with 3s buffered bursts 2500ms immediately without stalling`() {
        val fakeClock = AtomicLong(1_000L)
        val buf = DelayedMp3Buffer(maxMillis = 35_000L, clockMs = { fakeClock.get() })

        // Push 3 seconds of chunks (every 500ms: t=1000..3500 -> indices 0..5)
        for (i in 0 until 6) {
            fakeClock.set(1_000L + i * 500L)
            buf.push(byteArrayOf(i.toByte()))
        }
        fakeClock.set(4_000L)

        val received = mutableListOf<Int>()
        val running = AtomicBoolean(true)
        buf.streamDelayed(
            getDelaySeconds = { 4.0f },
            isRunning = { running.get() },
            onBytes = { chunk ->
                received.add(chunk[0].toInt())
                if (received.size >= 5) running.set(false)
            },
            burstMillis = 2_500L,
        )

        // Should immediately burst from oldest chunk (index 0) upward, giving Sonos >= 2.5s cushion right away!
        assertEquals(0, received.first())
        assertTrue(received.size >= 5)
    }
}
