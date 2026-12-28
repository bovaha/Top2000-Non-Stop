package nl.top2000.radio2skipper.data

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Calendar
import java.util.TimeZone

data class Top2000Track2026(
    val position: Int,
    val previousPosition: Int,
    val changeType: String, // "risen" | "fallen" | "new" | "stale"
    val dayOfMonth: Int,    // 25..31
    val hourOfDay: Int,     // 0..23
    val timeLabel: String,  // "16:10"
    val broadcastUnixMs: Long,
    val artist: String,
    val title: String,
    val coverUrl: String,
) {
    /** Positive = rose this many places; negative = dropped this many places. */
    val delta: Int
        get() = if (previousPosition > 0) previousPosition - position else 0

    val dayLabel: String
        get() = when (dayOfMonth) {
            25 -> "vr 25 dec"
            26 -> "za 26 dec"
            27 -> "zo 27 dec"
            28 -> "ma 28 dec"
            29 -> "di 29 dec"
            30 -> "wo 30 dec"
            31 -> "do 31 dec"
            else -> "$dayOfMonth dec"
        }
}

data class Top2000HourSlot(
    val dayOfMonth: Int,
    val hourOfDay: Int,
    val isLiveEditionNow: Boolean,
)

object Top2000Edition2026Repository {

    @Volatile
    private var cachedTracks: List<Top2000Track2026>? = null

    fun loadFromAssets(context: Context): List<Top2000Track2026> {
        cachedTracks?.let { return it }
        val parsed = runCatching {
            context.assets.open("top2000_2026.tsv").use { stream ->
                val list = ArrayList<Top2000Track2026>(2000)
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).forEachLine { line ->
                    if (line.isBlank()) return@forEachLine
                    val parts = line.split('\t')
                    if (parts.size < 8) return@forEachLine
                    val pos = parts[0].toIntOrNull() ?: return@forEachLine
                    val prev = parts[1].toIntOrNull() ?: 0
                    val type = parts[2].trim()
                    val btime = parts[3].trim() // "2026-12-31T23:51:03+01:00"
                    val bunix = parts[4].toLongOrNull() ?: 0L
                    val artist = parts[5].trim()
                    val title = parts[6].trim()
                    val cover = parts[7].trim()

                    val day = btime.substringAfter("-12-", "").take(2).toIntOrNull() ?: 31
                    val hhmm = btime.substringAfter("T", "").take(5)
                    val hour = hhmm.take(2).toIntOrNull() ?: 0

                    list.add(
                        Top2000Track2026(
                            position = pos,
                            previousPosition = prev,
                            changeType = type,
                            dayOfMonth = day,
                            hourOfDay = hour,
                            timeLabel = hhmm.ifBlank { "${hour.toString().padStart(2, '0')}:00" },
                            broadcastUnixMs = bunix,
                            artist = artist,
                            title = title,
                            coverUrl = cover,
                        )
                    )
                }
                list.toList()
            }
        }.getOrDefault(emptyList())
        if (parsed.isNotEmpty()) {
            cachedTracks = parsed
        }
        return parsed
    }

    fun currentHourSlot(now: Calendar = Calendar.getInstance(TimeZone.getTimeZone("Europe/Amsterdam"))): Top2000HourSlot {
        val nlCal = Calendar.getInstance(TimeZone.getTimeZone("Europe/Amsterdam")).apply {
            timeInMillis = now.timeInMillis
        }
        val month = nlCal.get(Calendar.MONTH)
        val day = nlCal.get(Calendar.DAY_OF_MONTH)
        val hour = nlCal.get(Calendar.HOUR_OF_DAY)
        val isLive = month == Calendar.DECEMBER && day in 25..31
        return Top2000HourSlot(
            dayOfMonth = if (isLive) day else 31,
            hourOfDay = hour,
            isLiveEditionNow = isLive,
        )
    }

    fun tracksForHour(all: List<Top2000Track2026>, day: Int, hour: Int): List<Top2000Track2026> {
        return all
            .filter { it.dayOfMonth == day && it.hourOfDay == hour }
            .sortedBy { it.broadcastUnixMs }
    }

    fun top10(all: List<Top2000Track2026>): List<Top2000Track2026> {
        return all.filter { it.position in 1..10 }.sortedBy { it.position }
    }

    fun biggestRisers(all: List<Top2000Track2026>, limit: Int = 100): List<Top2000Track2026> {
        return all.filter { it.changeType == "risen" && it.delta > 0 }
            .sortedByDescending { it.delta }
            .take(limit)
    }

    fun biggestFallers(all: List<Top2000Track2026>, limit: Int = 100): List<Top2000Track2026> {
        return all.filter { it.changeType == "fallen" && it.delta < 0 }
            .sortedBy { it.delta }
            .take(limit)
    }

    fun newEntries(all: List<Top2000Track2026>): List<Top2000Track2026> {
        return all.filter { it.changeType == "new" }.sortedBy { it.position }
    }

    fun search(all: List<Top2000Track2026>, rawQuery: String): List<Top2000Track2026> {
        val q = rawQuery.trim()
        if (q.isBlank()) return emptyList()
        val numQuery = q.removePrefix("#").toIntOrNull()
        val lower = q.lowercase()
        return all.filter { t ->
            (numQuery != null && t.position == numQuery) ||
                t.title.lowercase().contains(lower) ||
                t.artist.lowercase().contains(lower)
        }.sortedBy { it.position }.take(120)
    }
}
