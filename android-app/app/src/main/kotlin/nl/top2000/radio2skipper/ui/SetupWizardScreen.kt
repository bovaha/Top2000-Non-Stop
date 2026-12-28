package nl.top2000.radio2skipper.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SpeakerGroup
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.top2000.radio2skipper.R
import nl.top2000.radio2skipper.data.NowPlayingFetcher
import nl.top2000.radio2skipper.model.AppSettings
import nl.top2000.radio2skipper.model.OutputMode
import nl.top2000.radio2skipper.model.RadioUiState
import nl.top2000.radio2skipper.service.Radio2Engine
import nl.top2000.radio2skipper.spotify.SpotifyConnectController
import nl.top2000.radio2skipper.ui.theme.BgDark
import nl.top2000.radio2skipper.ui.theme.BorderGold
import nl.top2000.radio2skipper.ui.theme.RadioRed
import nl.top2000.radio2skipper.ui.theme.SpotifyGreen
import nl.top2000.radio2skipper.ui.theme.SurfaceDark
import nl.top2000.radio2skipper.ui.theme.SurfaceDark2
import nl.top2000.radio2skipper.ui.theme.TextMuted
import nl.top2000.radio2skipper.ui.theme.TextPrimary
import nl.top2000.radio2skipper.ui.theme.TopGold
import nl.top2000.radio2skipper.ui.theme.TopGoldLight
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("BatteryLife")
@Composable
fun SetupWizardScreen(
    uiState: RadioUiState,
    engine: Radio2Engine,
    onFinish: () -> Unit,
) {
    val context = LocalContext.current
    var step by remember { mutableIntStateOf(0) }
    var notifGranted by remember { mutableStateOf(Build.VERSION.SDK_INT < 33) }
    var showManualSonosIp by remember { mutableStateOf(false) }
    var manualSonosIp by remember { mutableStateOf("") }

    BackHandler(enabled = step > 0) {
        step -= 1
    }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) notifGranted = true
    }

    val pm = remember { context.getSystemService(PowerManager::class.java) }
    var batteryUnrestricted by remember {
        mutableStateOf(pm?.isIgnoringBatteryOptimizations(context.packageName) == true)
    }

    LaunchedEffect(step, uiState.settings.outputMode) {
        if (step == 2 && uiState.settings.outputMode == OutputMode.SONOS && uiState.sonosSpeakers.isEmpty()) {
            engine.scanSonos()
        }
        if (step == 2 && uiState.settings.outputMode == OutputMode.DLNA_SPOTIFY_CONNECT && uiState.dlnaDevices.isEmpty()) {
            engine.scanDlnaDevices()
        }
        if (step == 2 && uiState.settings.outputMode == OutputMode.CHROMECAST && uiState.chromecastDevices.isEmpty()) {
            engine.scanChromecastDevices()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to RadioRed.copy(alpha = 0.28f),
                        0.36f to BgDark,
                        1.0f to Color(0xFF060A0E),
                    )
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // TOP BAR: 4 FOCUS DOTS + SKIP
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(4) { i ->
                        Box(
                            modifier = Modifier
                                .height(6.dp)
                                .width(if (i == step) 26.dp else 8.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        i == step -> RadioRed
                                        i < step -> Color.White.copy(alpha = 0.55f)
                                        else -> Color.White.copy(alpha = 0.18f)
                                    }
                                )
                        )
                    }
                }

                Text(
                    text = "Overslaan",
                    color = Color.White.copy(alpha = 0.52f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            engine.updateSettings { it.copy(setupCompleted = true) }
                            onFinish()
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }

            // CENTER CONTENT (1 CLEAR FOCUS QUESTION PER STEP)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 18.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                when (step) {
                    // STEP 1: QUICK PREP + OPTIONAL SPOTIFY BROADCAST STATUS WITH SHORTCUT
                    0 -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Image(
                                painter = painterResource(R.drawable.app_logo),
                                contentDescription = "Top 2000 Non-Stop",
                                modifier = Modifier
                                    .size(72.dp)
                                    .shadow(16.dp, RoundedCornerShape(18.dp))
                                    .clip(RoundedCornerShape(18.dp)),
                            )

                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = "Klaar in 30 seconden",
                                    color = Color.White,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 23.sp,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "Luister live naar NPO Radio 2 en wissel bij reclame automatisch naar jouw Spotify-muziek.",
                                    color = TextMuted,
                                    fontSize = 13.5.sp,
                                    lineHeight = 19.sp,
                                    textAlign = TextAlign.Center,
                                )
                            }

                            // Required background permissions card (compact, crisp)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color.White.copy(alpha = 0.055f))
                                    .border(1.dp, Color.White.copy(alpha = 0.11f), RoundedCornerShape(18.dp)),
                            ) {
                                if (Build.VERSION.SDK_INT >= 33) {
                                    SetupChecklistRow(
                                        icon = Icons.Rounded.NotificationsActive,
                                        title = "Meldingen",
                                        subtitle = "Nodig om op de achtergrond te draaien",
                                        done = notifGranted,
                                        actionLabel = "Sta toe",
                                        onAction = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                                    )
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 14.dp),
                                        color = Color.White.copy(alpha = 0.08f),
                                    )
                                }
                                SetupChecklistRow(
                                    icon = Icons.Rounded.BatteryChargingFull,
                                    title = "Batterij onbeperkt",
                                    subtitle = "Stopt niet wanneer je scherm uitgaat",
                                    done = batteryUnrestricted,
                                    actionLabel = "Sta toe",
                                    onAction = {
                                        runCatching {
                                            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                                data = Uri.parse("package:${context.packageName}")
                                            }
                                            context.startActivity(intent)
                                            batteryUnrestricted = true
                                        }
                                    },
                                )
                            }
                        }
                    }

                    // STEP 2: CHOOSE SPEAKER / OUTPUT (3 LARGE FOCUS CARDS)
                    1 -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = "Waarop wil je luisteren?",
                                    color = Color.White,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 23.sp,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(Modifier.height(5.dp))
                                Text(
                                    text = "Je kunt later in de speler altijd met 1 tik van speaker wisselen.",
                                    color = TextMuted,
                                    fontSize = 13.sp,
                                    textAlign = TextAlign.Center,
                                )
                            }

                            Spacer(Modifier.height(6.dp))

                            FocusOutputCard(
                                icon = Icons.Rounded.SpeakerGroup,
                                title = "Sonos (WiFi)",
                                subtitle = "Speelt Radio 2 en jouw Spotify-lijst rechtstreeks op je Sonos-boxen",
                                selected = uiState.settings.outputMode == OutputMode.SONOS,
                                onClick = { engine.updateSettings { it.copy(outputMode = OutputMode.SONOS) } },
                            )

                            FocusOutputCard(
                                icon = Icons.Rounded.CastConnected,
                                title = "WiFi-speaker",
                                subtitle = "WiiM, HEOS, Bluesound of andere Spotify Connect speaker",
                                selected = uiState.settings.outputMode == OutputMode.DLNA_SPOTIFY_CONNECT,
                                onClick = { engine.updateSettings { it.copy(outputMode = OutputMode.DLNA_SPOTIFY_CONNECT) } },
                            )

                            FocusOutputCard(
                                icon = Icons.Rounded.CastConnected,
                                title = "Chromecast",
                                subtitle = "Google Nest Audio/Mini, Chromecast of Google TV via Google Cast",
                                selected = uiState.settings.outputMode == OutputMode.CHROMECAST,
                                onClick = { engine.updateSettings { it.copy(outputMode = OutputMode.CHROMECAST) } },
                            )

                            FocusOutputCard(
                                icon = Icons.Rounded.BluetoothAudio,
                                title = "Telefoon / Bluetooth",
                                subtitle = "Telefoonspeaker, oortjes, auto of Bluetooth-speaker",
                                selected = uiState.settings.outputMode == OutputMode.PHONE_BLUETOOTH,
                                onClick = { engine.updateSettings { it.copy(outputMode = OutputMode.PHONE_BLUETOOTH) } },
                            )
                        }
                    }

                    // STEP 3: CONNECT MUSIC + RECOMMENDED PLAYLIST COVER
                    2 -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            when (uiState.settings.outputMode) {
                                OutputMode.PHONE_BLUETOOTH -> {
                                    Image(
                                        painter = painterResource(R.drawable.default_playlist_cover),
                                        contentDescription = AppSettings.DEFAULT_PLAYLIST_NAME,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(148.dp)
                                            .shadow(20.dp, RoundedCornerShape(20.dp))
                                            .clip(RoundedCornerShape(20.dp))
                                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(20.dp)),
                                    )

                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            text = "AANBEVOLEN AFSPEELLIJST",
                                            color = TopGoldLight,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            letterSpacing = 1.sp,
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = AppSettings.DEFAULT_PLAYLIST_NAME,
                                            color = Color.White,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 20.sp,
                                            textAlign = TextAlign.Center,
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            text = "Nummers die ooit in de Top 2000 stonden, maar nu net buiten de lijst vallen. Zo blijft het tijdens reclame 100% Top 2000-sfeer!",
                                            color = TextMuted,
                                            fontSize = 13.sp,
                                            lineHeight = 18.5.sp,
                                            textAlign = TextAlign.Center,
                                        )
                                    }

                                    Button(
                                        onClick = {
                                            engine.beginSpotifyWakeFlow(context, startRadioOnReturn = false)
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = SpotifyGreen,
                                            contentColor = Color(0xFF041D0C),
                                        ),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.fillMaxWidth().height(50.dp),
                                    ) {
                                        Icon(
                                            if (uiState.phoneSpotifyPrimed) Icons.Rounded.CheckCircle else Icons.AutoMirrored.Rounded.OpenInNew,
                                            null,
                                            Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = if (uiState.phoneSpotifyPrimed) "✓ Spotify staat klaar!" else "Zet lijst in 1 tik klaar op shuffle",
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 14.sp,
                                        )
                                    }

                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color.White.copy(alpha = 0.055f))
                                            .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                                            .padding(12.dp),
                                    ) {
                                        Text(
                                            text = "De lijst start vanzelf in Spotify. Controleer 1× dat 🔀 Shuffle aan staat en tik op de Terug-knop — wij pauzeren Spotify automatisch! (Je hoeft zelf niets te pauzeren.)",
                                            color = Color.White.copy(alpha = 0.80f),
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                }

                                OutputMode.SONOS -> {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text("Sonos & afspeellijst", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 21.sp)
                                                Text("Kies je Sonos-kamer en muziek tijdens reclame", color = TextMuted, fontSize = 12.5.sp)
                                            }
                                            OutlinedButton(onClick = { engine.scanSonos() }, enabled = !uiState.isScanningSonos) {
                                                if (uiState.isScanningSonos) {
                                                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                                } else {
                                                    Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                                                }
                                                Spacer(Modifier.width(4.dp))
                                                Text("Zoek", fontSize = 12.sp)
                                            }
                                        }

                                        // Recommended playlist showcase with real cover
                                        DefaultPlaylistShowcaseCard(
                                            compactHint = "Zet deze lijst in de Sonos-app bij 'Sonos Favorieten', dan kies je hem hieronder direct aan!",
                                            onOpenInSpotify = {
                                                NowPlayingFetcher.openSpotifyApp(context, AppSettings.DEFAULT_PLAYLIST_URL)
                                            },
                                        )

                                        // Discovered Sonos speakers
                                        if (uiState.sonosSpeakers.isNotEmpty()) {
                                            Text("1. Sonos-kamer", color = TopGoldLight, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                uiState.sonosSpeakers.forEach { spk ->
                                                    FilterChip(
                                                        selected = uiState.settings.sonosSpeakerIp == spk.ip,
                                                        onClick = {
                                                            engine.updateSettings {
                                                                it.copy(sonosSpeakerIp = spk.ip, sonosSpeakerName = spk.groupLabel)
                                                            }
                                                            engine.loadSonosFavorites(spk.ip)
                                                        },
                                                        label = { Text(spk.groupLabel) },
                                                        colors = FilterChipDefaults.filterChipColors(
                                                            selectedContainerColor = RadioRed,
                                                            selectedLabelColor = Color.White,
                                                        ),
                                                    )
                                                }
                                            }
                                        } else if (!uiState.isScanningSonos) {
                                            Text(
                                                "Geen Sonos gevonden? Controleer of je op hetzelfde WiFi zit of tik op 'Zoek'.",
                                                color = TextMuted,
                                                fontSize = 12.sp,
                                            )
                                            Text(
                                                text = if (showManualSonosIp) "▲ Handmatig IP verbergen" else "Handmatig Sonos IP invullen",
                                                color = TopGoldLight,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.clickable { showManualSonosIp = !showManualSonosIp },
                                            )
                                            AnimatedVisibility(showManualSonosIp) {
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                                    OutlinedTextField(
                                                        value = manualSonosIp,
                                                        onValueChange = { manualSonosIp = it },
                                                        placeholder = { Text("192.168.x.x") },
                                                        singleLine = true,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                    Button(onClick = { engine.scanSonos(manualSonosIp) }) { Text("Zoek") }
                                                }
                                            }
                                        }

                                        // Sonos Favorites
                                        if (uiState.sonosFavorites.isNotEmpty()) {
                                            Text("2. Afspeellijst (Sonos Favorieten)", color = TopGoldLight, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                uiState.sonosFavorites.forEach { fav ->
                                                    FilterChip(
                                                        selected = uiState.settings.sonosFavoriteTitle == fav.title,
                                                        onClick = { engine.selectSonosFavorite(fav.title) },
                                                        label = { Text(if (fav.isSpotify) "🎵 ${fav.title}" else fav.title) },
                                                        colors = FilterChipDefaults.filterChipColors(
                                                            selectedContainerColor = SpotifyGreen.copy(alpha = 0.25f),
                                                            selectedLabelColor = Color(0xFF7CF5A4),
                                                        ),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                OutputMode.DLNA_SPOTIFY_CONNECT -> {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text("WiFi-speaker koppelen", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 21.sp)
                                        DlnaSpotifyConnectSetupSection(uiState = uiState, engine = engine, isChromecast = false)
                                    }
                                }

                                OutputMode.CHROMECAST -> {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text("Chromecast koppelen", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 21.sp)
                                        DlnaSpotifyConnectSetupSection(uiState = uiState, engine = engine, isChromecast = true)
                                    }
                                }
                            }
                        }
                    }

                    // STEP 4: COMMERCIAL RULES + FAIL-SAFE + FULL CLEAR EXPLANATION
                    else -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = "Laatste check",
                                    color = Color.White,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 23.sp,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Jouw reclame-regels & noodrem (staan al optimaal ingesteld)",
                                    color = TextMuted,
                                    fontSize = 12.5.sp,
                                    textAlign = TextAlign.Center,
                                )
                            }

                            // Clean toggles + fail-safe slider
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color.White.copy(alpha = 0.055f))
                                    .border(1.dp, Color.White.copy(alpha = 0.11f), RoundedCornerShape(18.dp))
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                SetupSwitchLine(
                                    title = "Nieuws & verkeer overslaan",
                                    subtitle = "Blijf rond het hele uur op Spotify tot na het 2e reclameblok",
                                    checked = uiState.settings.skipNewsAndTraffic,
                                    onCheckedChange = { v -> engine.updateSettings { it.copy(skipNewsAndTraffic = v) } },
                                )

                                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

                                SetupSwitchLine(
                                    title = "Spotify-nummer hervatten",
                                    subtitle = "Ga bij het volgende blok verder waar je was gebleven",
                                    checked = uiState.settings.resumeTrackEachBreak,
                                    onCheckedChange = { v -> engine.updateSettings { it.copy(resumeTrackEachBreak = v) } },
                                )

                                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "Noodrem bij gemiste outro",
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp,
                                        )
                                        Text(
                                            text = "${"%.0f".format(uiState.settings.safetyTimeoutMinutes)} min / blok",
                                            color = TopGoldLight,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 13.5.sp,
                                        )
                                    }
                                    Slider(
                                        value = uiState.settings.safetyTimeoutMinutes,
                                        onValueChange = { v ->
                                            engine.updateSettings { it.copy(safetyTimeoutMinutes = (v * 2).roundToInt() / 2f) }
                                        },
                                        valueRange = 2f..15f,
                                        colors = SliderDefaults.colors(
                                            thumbColor = Color.White,
                                            activeTrackColor = RadioRed,
                                            inactiveTrackColor = Color.White.copy(alpha = 0.16f),
                                        ),
                                    )
                                }
                            }

                            // Crystal-clear explanation of Radio 2 breaks, detection, switching & fail-safe
                            FailSafeExplanationCard(
                                safetyMinutes = uiState.settings.safetyTimeoutMinutes,
                                initiallyExpanded = true,
                            )
                        }
                    }
                }
            }

            // BOTTOM NAVIGATION BAR
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (step > 0) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.09f))
                            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
                            .clickable { step -= 1 },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Terug",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                Button(
                    onClick = {
                        if (step < 3) {
                            step += 1
                        } else {
                            engine.updateSettings { it.copy(setupCompleted = true) }
                            onFinish()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (step == 3) RadioRed else Color.White,
                        contentColor = if (step == 3) Color.White else Color(0xFF0A1118),
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp),
                ) {
                    Text(
                        text = if (step == 3) "Start Top 2000 Non-Stop ▶" else "Doorgaan",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.sp,
                    )
                }
            }
        }
    }
}

@Composable
fun FailSafeExplanationCard(
    safetyMinutes: Float,
    initiallyExpanded: Boolean = true,
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    val minsText = "${"%.0f".format(safetyMinutes)} min"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .border(1.dp, TopGold.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Hoe werkt een reclameblok & de noodrem?",
                color = TopGoldLight,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = TopGoldLight,
                modifier = Modifier.size(20.dp),
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ExplainBullet(
                    lead = "1. Reclame op Radio 2: ",
                    body = "Rond het hele uur start blok 1 (~4 min vóór het uur) met een intro-jingle en stopt met een outro-jingle. Daarna komen nieuws & verkeer (~3 min), gevolgd door blok 2 (opnieuw intro → outro).",
                )
                ExplainBullet(
                    lead = "2. Herkenning: ",
                    body = "De app luistert een paar seconden vooruit op de livestream en herkent automatisch de vaste intro- en outro-jingles.",
                )
                ExplainBullet(
                    lead = "3. Automatisch wisselen: ",
                    body = "Bij de intro schakelt hij vloeiend over naar Spotify; bij de outro direct terug naar Radio 2. Staat 'Nieuws & verkeer overslaan' aan, dan wacht hij op de 2e outro.",
                )
                ExplainBullet(
                    lead = "4. Waarom de noodrem ($minsText / blok)? ",
                    body = "Mocht een outro door een uitzondering gemist worden (bijv. als een dj eroverheen praat), dan gaat de app na max. $minsText toch vanzelf terug naar Radio 2. Staat 'Nieuws & verkeer overslaan' aan, dan begint deze teller bij blok 2 automatisch opnieuw — hij breekt dus niet halverwege af!",
                )
            }
        }
    }
}

@Composable
private fun ExplainBullet(lead: String, body: String) {
    Text(
        text = buildAnnotatedString {
            withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) {
                append(lead)
            }
            withStyle(SpanStyle(color = Color.White.copy(alpha = 0.76f))) {
                append(body)
            }
        },
        fontSize = 12.sp,
        lineHeight = 17.sp,
    )
}

@Composable
private fun SetupChecklistRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    done: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !done, onClick = onAction)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = if (done) Icons.Rounded.CheckCircle else icon,
            contentDescription = null,
            tint = if (done) SpotifyGreen else TopGoldLight,
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(subtitle, color = TextMuted, fontSize = 11.5.sp)
        }
        if (done) {
            Text("✓ Aan", color = SpotifyGreen, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
        } else {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.12f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(actionLabel, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
            }
        }
    }
}

@Composable
private fun FocusOutputCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) RadioRed.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.055f))
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) RadioRed.copy(alpha = 0.80f) else Color.White.copy(alpha = 0.11f),
                shape = RoundedCornerShape(18.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(if (selected) RadioRed else Color.White.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(24.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = if (selected) Color.White.copy(alpha = 0.82f) else TextMuted, fontSize = 12.sp, lineHeight = 16.sp)
        }
        if (selected) {
            Icon(Icons.Rounded.CheckCircle, null, tint = Color(0xFFFF6B74), modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun SetupSwitchLine(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = TextMuted, fontSize = 11.5.sp, lineHeight = 15.5.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = SpotifyGreen,
                uncheckedThumbColor = Color.White.copy(alpha = 0.8f),
                uncheckedTrackColor = Color.White.copy(alpha = 0.16f),
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

@Composable
private fun SelectableRowCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) RadioRed.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.05f))
            .border(
                width = 1.dp,
                color = if (selected) RadioRed.copy(alpha = 0.70f) else Color.White.copy(alpha = 0.10f),
                shape = RoundedCornerShape(14.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) {
                Text(subtitle, color = TextMuted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (selected) {
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Rounded.CheckCircle, null, tint = SpotifyGreen, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
fun DefaultPlaylistShowcaseCard(
    compactHint: String,
    onOpenInSpotify: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.055f))
            .border(1.dp, TopGold.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Image(
                painter = painterResource(R.drawable.default_playlist_cover),
                contentDescription = AppSettings.DEFAULT_PLAYLIST_NAME,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(12.dp)),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text("AANBEVOLEN LIJST", color = TopGoldLight, fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp)
                Text(AppSettings.DEFAULT_PLAYLIST_NAME, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp)
                Text(
                    "Klassiekers die ooit in de Top 2000 stonden, maar nu net buiten de lijst vallen.",
                    color = TextMuted,
                    fontSize = 11.5.sp,
                    lineHeight = 15.5.sp,
                )
            }
        }
        Text(compactHint, color = Color.White.copy(alpha = 0.72f), fontSize = 11.5.sp, lineHeight = 16.sp)
        OutlinedButton(
            onClick = onOpenInSpotify,
            border = BorderStroke(1.dp, TopGoldLight.copy(alpha = 0.55f)),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Bekijk / bewaar lijst in Spotify ↗", color = TopGoldLight, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
    }
}

@Composable
fun DlnaSpotifyConnectSetupSection(
    uiState: RadioUiState,
    engine: Radio2Engine,
    isChromecast: Boolean = false,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var clientIdDraft by remember(uiState.settings.spotifyClientId) {
        mutableStateOf(uiState.settings.spotifyClientId)
    }
    var showManualCastIp by remember { mutableStateOf(false) }
    var manualCastIp by remember { mutableStateOf("") }

    if (isChromecast) {
        // STEP 1: Chromecast
        Text("1. Kies je Chromecast", color = TopGoldLight, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Google Nest Audio/Mini, Nest Hub, Chromecast & Google TV (Radio 2 via Google Cast, reclame via Spotify Connect).",
                color = TextMuted,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(onClick = { engine.scanChromecastDevices() }, enabled = !uiState.isScanningChromecast) {
                if (uiState.isScanningChromecast) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                }
                Spacer(Modifier.size(4.dp))
                Text("Zoek", fontSize = 12.sp)
            }
        }

        if (uiState.chromecastDevices.isEmpty() && !uiState.isScanningChromecast) {
            Text(
                "Geen Chromecasts gevonden. Controleer of je op hetzelfde WiFi zit of vul het IP handmatig in.",
                color = TextMuted,
                fontSize = 12.sp,
            )
            Text(
                text = if (showManualCastIp) "▲ Handmatig IP verbergen" else "Handmatig Chromecast IP invullen",
                color = TopGoldLight,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable { showManualCastIp = !showManualCastIp },
            )
            AnimatedVisibility(showManualCastIp) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = manualCastIp,
                        onValueChange = { manualCastIp = it },
                        placeholder = { Text("192.168.x.x") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = { engine.scanChromecastDevices(manualCastIp) }) { Text("Zoek") }
                }
            }
        }

        uiState.chromecastDevices.forEach { dev ->
            SelectableRowCard(
                title = dev.name,
                subtitle = "${dev.model} • ${dev.ip}:${dev.port}",
                selected = uiState.settings.chromecastIp == dev.ip && uiState.settings.chromecastPort == dev.port,
                onClick = { engine.selectChromecastDevice(dev) },
            )
        }
    } else {
        // STEP 1: WiFi-speaker
        Text("1. Kies je WiFi-speaker", color = TopGoldLight, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Werkt met WiiM, Denon, Yamaha, Bluesound, JBL, etc.", color = TextMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { engine.scanDlnaDevices() }, enabled = !uiState.isScanningDlna) {
                if (uiState.isScanningDlna) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                }
                Spacer(Modifier.size(4.dp))
                Text("Zoek", fontSize = 12.sp)
            }
        }

        if (uiState.dlnaDevices.isEmpty() && !uiState.isScanningDlna) {
            Text(
                "Geen WiFi-speakers gevonden. Zorg dat je telefoon op hetzelfde WiFi zit als je speaker.",
                color = TextMuted,
                fontSize = 12.sp,
            )
        }

        uiState.dlnaDevices.forEach { dev ->
            SelectableRowCard(
                title = dev.name,
                subtitle = "${dev.manufacturer.ifBlank { "WiFi-speaker" }} • ${dev.ip}",
                selected = uiState.settings.dlnaAvTransportUrl == dev.avTransportUrl,
                onClick = { engine.selectDlnaDevice(dev) },
            )
        }
    }

    Spacer(Modifier.height(6.dp))
    // STEP 2: Spotify Connect + required 1-minute own Client ID guide
    Text("2. Koppel Spotify Connect", color = TopGoldLight, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)

    if (!uiState.spotifyLoggedIn) {
        Card(
            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
            border = BorderStroke(1.dp, BorderGold.copy(alpha = 0.55f)),
            shape = RoundedCornerShape(14.dp),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Eenmalig: maak je eigen gratis Spotify Client ID (~1 min)",
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp,
                )
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("https://developer.spotify.com/dashboard"))
                            )
                        }
                    },
                    border = BorderStroke(1.dp, TopGoldLight),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("1. Open developer.spotify.com/dashboard ↗", color = TopGoldLight, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                }

                Text(
                    "2. Log in → Create app → plak deze Redirect URI bij 'Redirect URIs' → Add:",
                    color = TextPrimary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(SurfaceDark2)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        SpotifyConnectController.REDIRECT_URI,
                        color = TopGoldLight,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = {
                        clipboard.setText(AnnotatedString(SpotifyConnectController.REDIRECT_URI))
                        Toast.makeText(context, "Gekopieerd: ${SpotifyConnectController.REDIRECT_URI}", Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(Icons.Rounded.ContentCopy, null, Modifier.size(14.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("Kopieer", fontSize = 11.sp)
                    }
                }

                Text(
                    "3. Vink 'Web API' aan → Save → Settings → kopieer je Client ID hieronder:",
                    color = TextPrimary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )

                OutlinedTextField(
                    value = clientIdDraft,
                    onValueChange = {
                        clientIdDraft = it
                        engine.updateSettings { s -> s.copy(spotifyClientId = it.trim()) }
                    },
                    label = { Text("Jouw Spotify Client ID") },
                    placeholder = { Text("Plak hier de 32-tekens Client ID...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Button(
                    onClick = {
                        val clean = clientIdDraft.trim()
                        if (clean.length < 20) {
                            Toast.makeText(context, "Plak eerst jouw Spotify Client ID hierboven.", Toast.LENGTH_LONG).show()
                        } else {
                            context.startActivity(engine.buildSpotifyLoginIntent(clean))
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SpotifyGreen, contentColor = Color(0xFF041D0C)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Log in met Spotify Connect", fontWeight = FontWeight.ExtraBold)
                }
            }
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(SpotifyGreen.copy(alpha = 0.16f))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("✓ Ingelogd als ${uiState.spotifyUserName}", color = Color(0xFF7CF5A4), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { engine.refreshSpotifyConnectData() }, enabled = !uiState.isLoadingSpotify) {
                    Text("↻", fontSize = 13.sp)
                }
                OutlinedButton(onClick = { engine.logoutSpotifyConnect() }) {
                    Text("Uit", fontSize = 11.sp)
                }
            }
        }

        if (isChromecast) {
            Text(
                "Spotify Connect-apparaat voor reclame (optioneel): kies hieronder bijv. je Chromecast of een Spotify Connect-bridge zoals Music Assistant. Sommige Chromecasts weigeren directe login (fout 202) — dan werkt een Connect-apparaat of Google Home → Audio casten met Telefoon/Bluetooth wél.",
                color = TextMuted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
            SelectableRowCard(
                title = "Automatisch (op Chromecast-naam)",
                subtitle = "Zoekt automatisch naar '${uiState.settings.chromecastName.ifBlank { "Chromecast" }}' in Spotify Connect",
                selected = uiState.settings.spotifyConnectDeviceId.isBlank(),
                onClick = {
                    engine.updateSettings { it.copy(spotifyConnectDeviceId = "", spotifyConnectDeviceName = "") }
                },
            )
        }

        if (uiState.spotifyDevices.isEmpty()) {
            Text(
                "Geen actieve Spotify Connect-speaker zichtbaar. Tik in de Spotify-app even op je speaker om hem wakker te maken en tik op ↻.",
                color = TextMuted,
                fontSize = 12.sp,
            )
            OutlinedButton(onClick = { NowPlayingFetcher.openSpotifyApp(context) }, modifier = Modifier.fillMaxWidth()) {
                Text("Open Spotify om speaker wakker te maken")
            }
        } else {
            val visibleDevices = if (isChromecast) {
                uiState.spotifyDevices.filterNot { it.type.equals("Smartphone", ignoreCase = true) }
            } else {
                uiState.spotifyDevices
            }
            visibleDevices.forEach { dev ->
                SelectableRowCard(
                    title = "${dev.name} (${dev.type})",
                    subtitle = if (dev.isActive) "Actief • Volume ${dev.volumePercent}%" else "Beschikbaar",
                    selected = uiState.settings.spotifyConnectDeviceId == dev.id,
                    onClick = {
                        engine.updateSettings { it.copy(spotifyConnectDeviceId = dev.id, spotifyConnectDeviceName = dev.name) }
                    },
                )
            }
        }
    }

    Spacer(Modifier.height(6.dp))
    // STEP 3: Recommended playlist + own playlists
    Text("3. Afspeellijst tijdens reclame", color = TopGoldLight, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
    DefaultPlaylistShowcaseCard(
        compactHint = "Staat standaard geselecteerd. Zodra je bent ingelogd kun je hieronder ook een eigen lijst kiezen.",
        onOpenInSpotify = { NowPlayingFetcher.openSpotifyApp(context, AppSettings.DEFAULT_PLAYLIST_URL) },
    )

    if (uiState.spotifyLoggedIn) {
        SelectableRowCard(
            title = "⭐ ${AppSettings.DEFAULT_PLAYLIST_NAME}",
            subtitle = "Standaardlijst (verdwenen Top 2000-klassiekers)",
            selected = uiState.settings.spotifyConnectPlaylistUri == AppSettings.DEFAULT_PLAYLIST_URI,
            onClick = {
                engine.selectSpotifyConnectPlaylist(AppSettings.DEFAULT_PLAYLIST_URI, AppSettings.DEFAULT_PLAYLIST_NAME)
            },
        )
        uiState.spotifyPlaylists
            .filter { it.uri != AppSettings.DEFAULT_PLAYLIST_URI }
            .take(15)
            .forEach { pl ->
                SelectableRowCard(
                    title = "🎵 ${pl.name}",
                    subtitle = "${pl.trackCount} nummers",
                    selected = uiState.settings.spotifyConnectPlaylistUri == pl.uri,
                    onClick = { engine.selectSpotifyConnectPlaylist(pl.uri, pl.name) },
                )
            }
    }
}

@Composable
fun ToggleSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    SetupSwitchLine(title = title, subtitle = subtitle, checked = checked, onCheckedChange = onCheckedChange)
}
