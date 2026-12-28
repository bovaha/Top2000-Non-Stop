package nl.top2000.radio2skipper.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.top2000.radio2skipper.data.Top2000Edition2026Repository
import nl.top2000.radio2skipper.data.Top2000Track2026
import nl.top2000.radio2skipper.model.NowPlayingInfo
import nl.top2000.radio2skipper.ui.theme.BgDark
import nl.top2000.radio2skipper.ui.theme.RadioRed
import nl.top2000.radio2skipper.ui.theme.SpotifyGreen
import nl.top2000.radio2skipper.ui.theme.TextMuted
import nl.top2000.radio2skipper.ui.theme.TopGoldLight
import java.net.URL
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

private enum class Top2000FilterTab {
    NOW_HOUR,
    PICK_HOUR,
    TOP10,
    RISERS,
    NEW_ENTRIES,
    FALLERS,
}

private val thumbnailCache = ConcurrentHashMap<String, ImageBitmap>()

@Composable
fun Top2000ListScreen(
    radioNowPlaying: NowPlayingInfo,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var allTracks by remember { mutableStateOf<List<Top2000Track2026>>(emptyList()) }
    val initialSlot = remember { Top2000Edition2026Repository.currentHourSlot() }

    var activeTab by remember { mutableStateOf(Top2000FilterTab.NOW_HOUR) }
    var selectedDay by remember { mutableIntStateOf(initialSlot.dayOfMonth) }
    var selectedHour by remember { mutableIntStateOf(initialSlot.hourOfDay) }
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        allTracks = withContext(Dispatchers.IO) {
            Top2000Edition2026Repository.loadFromAssets(context)
        }
    }

    val liveHourTracks = remember(allTracks, initialSlot.dayOfMonth, initialSlot.hourOfDay) {
        Top2000Edition2026Repository.tracksForHour(allTracks, initialSlot.dayOfMonth, initialSlot.hourOfDay)
    }
    val pickedHourTracks = remember(allTracks, selectedDay, selectedHour) {
        Top2000Edition2026Repository.tracksForHour(allTracks, selectedDay, selectedHour)
    }

    val activeTitleLower = radioNowPlaying.title.trim().lowercase()
    val activeArtistLower = radioNowPlaying.artist.trim().lowercase()
    fun matchesLiveRadio(t: Top2000Track2026): Boolean {
        if (activeTitleLower.isBlank()) return false
        return t.title.lowercase() == activeTitleLower &&
            (activeArtistLower.isBlank() || t.artist.lowercase().contains(activeArtistLower) || activeArtistLower.contains(t.artist.lowercase()))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to RadioRed.copy(alpha = 0.28f),
                        0.34f to BgDark,
                        1.0f to Color(0xFF060A0E),
                    )
                )
            )
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.10f))
                            .clickable(onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Terug",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Top 2000", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
                            Text("2026", color = TopGoldLight, fontWeight = FontWeight.Black, fontSize = 19.sp)
                        }
                        Text(
                            text = "${initialSlot.dayOfMonth} dec • ${initialSlot.hourOfDay.toString().padStart(2, '0')}:00 uur",
                            color = TextMuted,
                            fontSize = 11.5.sp,
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(if (showSearch) RadioRed else Color.White.copy(alpha = 0.10f))
                        .clickable {
                            showSearch = !showSearch
                            if (!showSearch) searchQuery = ""
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (showSearch) Icons.Rounded.Close else Icons.Rounded.Search,
                        contentDescription = "Zoeken",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            // Search bar (when toggled)
            if (showSearch) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Zoek nummer, artiest of #positie...", color = TextMuted, fontSize = 13.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RadioRed,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.16f),
                        focusedContainerColor = Color.White.copy(alpha = 0.06f),
                        unfocusedContainerColor = Color.White.copy(alpha = 0.05f),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                        .padding(bottom = 10.dp),
                )
            }

            // Lijst 3 Quick Filter Chips
            if (!showSearch || searchQuery.isBlank()) {
                val nowHourStr = "${initialSlot.hourOfDay.toString().padStart(2, '0')}:00"
                val chips = listOf(
                    Top2000FilterTab.NOW_HOUR to "● Nu ($nowHourStr)",
                    Top2000FilterTab.PICK_HOUR to "Kies uur",
                    Top2000FilterTab.TOP10 to "Top 10",
                    Top2000FilterTab.RISERS to "▲ Stijgers",
                    Top2000FilterTab.NEW_ENTRIES to "★ Nieuw",
                    Top2000FilterTab.FALLERS to "▼ Dalers",
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    chips.forEach { (tab, label) ->
                        val selected = activeTab == tab
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .background(if (selected) RadioRed else Color.White.copy(alpha = 0.08f))
                                .border(
                                    width = 1.dp,
                                    color = if (selected) RadioRed else Color.White.copy(alpha = 0.12f),
                                    shape = RoundedCornerShape(99.dp),
                                )
                                .clickable { activeTab = tab }
                                .padding(horizontal = 13.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = label,
                                color = if (selected) Color.White else Color.White.copy(alpha = 0.72f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                    }
                }
            }

            // Day & Hour Selector when "Kies uur" tab is active
            if (activeTab == Top2000FilterTab.PICK_HOUR && (!showSearch || searchQuery.isBlank())) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    (25..31).forEach { day ->
                        val active = day == selectedDay
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) Color.White.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.06f))
                                .border(1.dp, if (active) Color.White.copy(alpha = 0.35f) else Color.Transparent, RoundedCornerShape(10.dp))
                                .clickable { selectedDay = day }
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = "$day dec",
                                color = if (active) Color.White else TextMuted,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    (0..23).forEach { hr ->
                        val active = hr == selectedHour
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .background(if (active) TopGoldLight.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.05f))
                                .border(1.dp, if (active) TopGoldLight.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.08f), RoundedCornerShape(99.dp))
                                .clickable { selectedHour = hr }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = "${hr.toString().padStart(2, '0')}:00",
                                color = if (active) TopGoldLight else TextMuted,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Main scrollable list
            if (allTracks.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Top 2000 van 2026 laden...", color = TextMuted, fontSize = 14.sp)
                }
            } else if (showSearch && searchQuery.isNotBlank()) {
                val results = remember(allTracks, searchQuery) {
                    Top2000Edition2026Repository.search(allTracks, searchQuery)
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item {
                        Text(
                            text = "${results.size} resultaten in de Top 2000 van 2026",
                            color = TextMuted,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    items(results, key = { it.position }) { track ->
                        Top2000TrackRow(track = track, showDate = true, isLiveHighlight = matchesLiveRadio(track))
                    }
                }
            } else {
                when (activeTab) {
                    Top2000FilterTab.NOW_HOUR -> {
                        val nowMin = Calendar.getInstance(TimeZone.getTimeZone("Europe/Amsterdam")).get(Calendar.MINUTE)
                        val featured = liveHourTracks.firstOrNull { matchesLiveRadio(it) }
                            ?: liveHourTracks.lastOrNull {
                                val m = it.timeLabel.substringAfter(":", "0").toIntOrNull() ?: 0
                                m <= nowMin
                            }
                            ?: liveHourTracks.firstOrNull()
                        val upcoming = if (featured != null) liveHourTracks.filter { it.broadcastUnixMs > featured.broadcastUnixMs } else emptyList()
                        val earlier = if (featured != null) liveHourTracks.filter { it.broadcastUnixMs < featured.broadcastUnixMs }.reversed() else emptyList()

                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (!initialSlot.isLiveEditionNow) {
                                item {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Color.White.copy(alpha = 0.06f))
                                            .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                    ) {
                                        Text(
                                            text = "Vooruitblik 31 dec (${initialSlot.hourOfDay.toString().padStart(2, '0')}:00 uur) — van 25 t/m 31 dec opent dit automatisch op het live uitzenduur.",
                                            color = Color.White.copy(alpha = 0.78f),
                                            fontSize = 11.5.sp,
                                            lineHeight = 16.sp,
                                        )
                                    }
                                }
                            }

                            if (featured != null) {
                                item {
                                    FeaturedLiveTrackCard(
                                        track = featured,
                                        isLiveMatch = matchesLiveRadio(featured) || initialSlot.isLiveEditionNow,
                                    )
                                }
                            }

                            if (upcoming.isNotEmpty()) {
                                item {
                                    SectionKicker("KOMT ZO IN DIT UUR (${initialSlot.hourOfDay.toString().padStart(2, '0')}:00 – ${((initialSlot.hourOfDay + 1) % 24).toString().padStart(2, '0')}:00)")
                                }
                                items(upcoming, key = { "up_${it.position}" }) { track ->
                                    Top2000TrackRow(track = track, showDate = false, isLiveHighlight = matchesLiveRadio(track))
                                }
                            }

                            if (earlier.isNotEmpty()) {
                                item { SectionKicker("EERDER IN DIT UUR") }
                                items(earlier, key = { "prev_${it.position}" }) { track ->
                                    Top2000TrackRow(track = track, showDate = false, isLiveHighlight = matchesLiveRadio(track))
                                }
                            }

                            item { Spacer(Modifier.height(14.dp)) }
                        }
                    }

                    Top2000FilterTab.PICK_HOUR -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            item {
                                val nextHr = ((selectedHour + 1) % 24).toString().padStart(2, '0')
                                val curHr = selectedHour.toString().padStart(2, '0')
                                SectionKicker("$selectedDay DEC • $curHr:00 – $nextHr:00 (${pickedHourTracks.size} NUMMERS)")
                            }
                            items(pickedHourTracks, key = { it.position }) { track ->
                                Top2000TrackRow(track = track, showDate = false, isLiveHighlight = matchesLiveRadio(track))
                            }
                            item { Spacer(Modifier.height(14.dp)) }
                        }
                    }

                    Top2000FilterTab.TOP10 -> {
                        val top = remember(allTracks) { Top2000Edition2026Repository.top10(allTracks) }
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            item { SectionKicker("DE TOP 10 VAN 2026") }
                            items(top, key = { it.position }) { track ->
                                Top2000TrackRow(track = track, showDate = true, isLiveHighlight = matchesLiveRadio(track))
                            }
                            item { Spacer(Modifier.height(14.dp)) }
                        }
                    }

                    Top2000FilterTab.RISERS -> {
                        val risers = remember(allTracks) { Top2000Edition2026Repository.biggestRisers(allTracks) }
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            item { SectionKicker("GROOTSTE STIJGERS IN 2026") }
                            items(risers, key = { it.position }) { track ->
                                Top2000TrackRow(track = track, showDate = true, isLiveHighlight = matchesLiveRadio(track))
                            }
                            item { Spacer(Modifier.height(14.dp)) }
                        }
                    }

                    Top2000FilterTab.NEW_ENTRIES -> {
                        val entries = remember(allTracks) { Top2000Edition2026Repository.newEntries(allTracks) }
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            item { SectionKicker("NIEUWE BINNENKOMERS (${entries.size})") }
                            items(entries, key = { it.position }) { track ->
                                Top2000TrackRow(track = track, showDate = true, isLiveHighlight = matchesLiveRadio(track))
                            }
                            item { Spacer(Modifier.height(14.dp)) }
                        }
                    }

                    Top2000FilterTab.FALLERS -> {
                        val fallers = remember(allTracks) { Top2000Edition2026Repository.biggestFallers(allTracks) }
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            item { SectionKicker("GROOTSTE DALERS IN 2026") }
                            items(fallers, key = { it.position }) { track ->
                                Top2000TrackRow(track = track, showDate = true, isLiveHighlight = matchesLiveRadio(track))
                            }
                            item { Spacer(Modifier.height(14.dp)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionKicker(text: String) {
    Text(
        text = text,
        color = Color.White.copy(alpha = 0.50f),
        fontSize = 10.5.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
    )
}

@Composable
private fun FeaturedLiveTrackCard(
    track: Top2000Track2026,
    isLiveMatch: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.linearGradient(
                    listOf(RadioRed.copy(alpha = 0.34f), Color(0xFF141D28))
                )
            )
            .border(1.dp, RadioRed.copy(alpha = 0.65f), RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = if (isLiveMatch) "● NU OP RADIO 2 • #${track.position}" else "UITGELICHT IN DIT UUR • #${track.position}",
                color = Color(0xFFFF9AA0),
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.5.sp,
            )
            DeltaBadge(track)
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TrackThumbnail(url = track.coverUrl, sizeDp = 56)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = Color.White,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${track.artist} • ${track.dayLabel} ${track.timeLabel}",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun Top2000TrackRow(
    track: Top2000Track2026,
    showDate: Boolean,
    isLiveHighlight: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (isLiveHighlight) RadioRed.copy(alpha = 0.22f)
                else Color.White.copy(alpha = 0.045f)
            )
            .border(
                width = 1.dp,
                color = if (isLiveHighlight) RadioRed.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.08f),
                shape = RoundedCornerShape(14.dp),
            )
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "#${track.position}",
            color = if (isLiveHighlight) Color.White else TopGoldLight,
            fontWeight = FontWeight.Black,
            fontSize = 13.sp,
            modifier = Modifier.width(42.dp),
            maxLines = 1,
        )

        TrackThumbnail(url = track.coverUrl, sizeDp = 38)

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 13.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subTime = if (showDate) "${track.dayLabel} ${track.timeLabel}" else track.timeLabel
            Text(
                text = "${track.artist} • $subTime",
                color = TextMuted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        DeltaBadge(track)
    }
}

@Composable
private fun DeltaBadge(track: Top2000Track2026) {
    val (label, bg, fg) = when (track.changeType) {
        "risen" -> Triple("▲ +${track.delta}", SpotifyGreen.copy(alpha = 0.18f), Color(0xFF7BF2A6))
        "fallen" -> Triple("▼ ${track.delta}", RadioRed.copy(alpha = 0.22f), Color(0xFFFF8B92))
        "new" -> Triple("★ NIEUW", TopGoldLight.copy(alpha = 0.20f), TopGoldLight)
        else -> Triple("—", Color.White.copy(alpha = 0.07f), Color.White.copy(alpha = 0.45f))
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun TrackThumbnail(url: String, sizeDp: Int) {
    var bmp by remember(url) { mutableStateOf(thumbnailCache[url]) }

    LaunchedEffect(url) {
        if (bmp == null && url.startsWith("http")) {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    URL(url).openStream().use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
                }.getOrNull()
            }
            if (loaded != null) {
                thumbnailCache[url] = loaded
                bmp = loaded
            }
        }
    }

    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(
                Brush.linearGradient(listOf(Color(0xFF3E1820), Color(0xFF13222E)))
            )
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(9.dp)),
        contentAlignment = Alignment.Center,
    ) {
        val img = bmp
        if (img != null) {
            Image(
                bitmap = img,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text("♪", color = Color.White.copy(alpha = 0.45f), fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}
