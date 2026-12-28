package nl.top2000.radio2skipper.audio

import java.util.ArrayDeque

/**
 * Thread-safe monotonic-clock ring buffer of raw MP3 chunks from the live Icecast stream.
 *
 * Serves Sonos Wi-Fi, Chromecast, DLNA, and local ExoPlayer delayed behind live analysis.
 * On initial connect, bursts ~2.5s of buffered audio (just like a real Icecast server's
 * burst-size) so hardware speakers like Sonos immediately fill their internal playback
 * cushion and never suffer 5-second underrun stalls from Wi-Fi jitter or clock drift.
 */
class DelayedMp3Buffer(
    private val maxMillis: Long = 35_000L,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {

    data class Chunk(val seq: Long, val timestampMs: Long, val data: ByteArray)

    private val lock = Object()
    private val chunks = ArrayDeque<Chunk>()
    private var nextSeq = 0L

    fun push(data: ByteArray) {
        val now = clockMs()
        synchronized(lock) {
            nextSeq += 1
            chunks.addLast(Chunk(nextSeq, now, data))
            val cutoff = now - maxMillis
            while (chunks.isNotEmpty() && chunks.first().timestampMs < cutoff) {
                chunks.removeFirst()
            }
            lock.notifyAll()
        }
    }

    fun clear() {
        synchronized(lock) {
            chunks.clear()
            lock.notifyAll()
        }
    }

    fun bufferedSeconds(): Float {
        synchronized(lock) {
            if (chunks.size < 2) return 0f
            return ((chunks.last().timestampMs - chunks.first().timestampMs).coerceAtLeast(0L)) / 1000f
        }
    }

    /**
     * Blocking streaming helper used by LocalStreamServer client threads.
     *
     * Sends an initial [burstMillis] burst on connect without creating a gap afterwards:
     * - Warm buffer (>= delay + burst): starts at `now - delay - burst` and bursts up to
     *   `now - delay`, then paces smoothly at `now - delay`.
     * - Cold start (< delay + burst): waits briefly until at least ~1.8s is buffered (or
     *   2.5s passes), bursts from the oldest chunk up to `now - effectiveDelay`, and keeps
     *   that gap-free `effectiveDelay` so Sonos immediately gets a full playback cushion.
     */
    fun streamDelayed(
        getDelaySeconds: () -> Float,
        isRunning: () -> Boolean,
        onBytes: (ByteArray) -> Unit,
        burstMillis: Long = DEFAULT_BURST_MS,
    ) {
        var cursorSeq: Long? = null
        var sessionDelayMs = 0L
        var initialDesiredDelayMs = 0L
        val connectedAtMs = clockMs()

        while (isRunning()) {
            val desiredDelayMs = (getDelaySeconds().coerceIn(0f, 15f) * 1000f).toLong()
            val now = clockMs()
            val toSend = ArrayList<ByteArray>()
            var waitMs = 120L

            synchronized(lock) {
                if (chunks.isNotEmpty()) {
                    if (cursorSeq == null) {
                        val oldestTs = chunks.first().timestampMs
                        val newestTs = chunks.last().timestampMs
                        val availableMs = (newestTs - oldestTs).coerceAtLeast(0L)
                        val minStartBuffer = minOf(burstMillis, 1_800L)
                        val waitedEnough = (now - connectedAtMs) >= 2_500L

                        if (availableMs < minStartBuffer && !waitedEnough && desiredDelayMs > 0L) {
                            waitMs = 80L
                        } else {
                            initialDesiredDelayMs = desiredDelayMs
                            if (availableMs >= desiredDelayMs + burstMillis) {
                                sessionDelayMs = desiredDelayMs
                                val burstStartTs = now - sessionDelayMs - burstMillis
                                var chosen = chunks.first()
                                for (c in chunks) {
                                    if (c.timestampMs <= burstStartTs) chosen = c else break
                                }
                                cursorSeq = chosen.seq
                            } else {
                                // Cold start: immediately burst from oldest chunk so Sonos gets maximum cushion
                                sessionDelayMs = (availableMs - burstMillis).coerceIn(0L, desiredDelayMs)
                                cursorSeq = chunks.first().seq
                            }
                        }
                    } else if (desiredDelayMs != initialDesiredDelayMs) {
                        // User explicitly changed delaySeconds in Settings during playback
                        initialDesiredDelayMs = desiredDelayMs
                        sessionDelayMs = desiredDelayMs
                    }

                    val cur = cursorSeq
                    if (cur != null) {
                        val targetMs = now - sessionDelayMs
                        val oldest = chunks.first().seq
                        var seq = if (cur < oldest) oldest else cur
                        for (c in chunks) {
                            if (c.seq < seq) continue
                            if (c.timestampMs <= targetMs) {
                                toSend.add(c.data)
                                seq = c.seq + 1
                            } else {
                                waitMs = (c.timestampMs - targetMs).coerceIn(20L, 200L)
                                break
                            }
                        }
                        cursorSeq = seq
                    }
                }

                if (toSend.isEmpty()) {
                    try {
                        lock.wait(waitMs)
                    } catch (_: InterruptedException) {
                        return
                    }
                }
            }

            for (bytes in toSend) {
                onBytes(bytes)
            }
        }
    }

    companion object {
        const val DEFAULT_BURST_MS = 2_500L
    }
}
