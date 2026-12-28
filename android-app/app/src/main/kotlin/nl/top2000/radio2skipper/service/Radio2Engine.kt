package nl.top2000.radio2skipper.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import nl.top2000.radio2skipper.audio.AudioFileDecoder
import nl.top2000.radio2skipper.audio.DelayedMp3Buffer
import nl.top2000.radio2skipper.audio.DetectionResult
import nl.top2000.radio2skipper.audio.JingleDetector
import nl.top2000.radio2skipper.audio.LiveMp3PcmDecoder
import nl.top2000.radio2skipper.audio.LocalStreamServer
import nl.top2000.radio2skipper.audio.WaveHitKind
import nl.top2000.radio2skipper.audio.WaveResult
import nl.top2000.radio2skipper.audio.WaveformJingleDetector
import nl.top2000.radio2skipper.data.NowPlayingFetcher
import nl.top2000.radio2skipper.data.SettingsRepository
import nl.top2000.radio2skipper.data.Top2000HistoryRepository
import nl.top2000.radio2skipper.cast.ChromecastController
import nl.top2000.radio2skipper.dlna.DlnaController
import nl.top2000.radio2skipper.model.AppSettings
import nl.top2000.radio2skipper.net.UpdateChecker
import nl.top2000.radio2skipper.model.ChromecastDeviceInfo
import nl.top2000.radio2skipper.model.DetectionMethod
import nl.top2000.radio2skipper.model.DlnaDeviceInfo
import nl.top2000.radio2skipper.model.LogEntry
import nl.top2000.radio2skipper.model.NewsStage
import nl.top2000.radio2skipper.model.NowPlayingInfo
import nl.top2000.radio2skipper.model.OutputMode
import nl.top2000.radio2skipper.model.PlaybackMode
import nl.top2000.radio2skipper.model.RadioUiState
import nl.top2000.radio2skipper.model.ScorePoint
import nl.top2000.radio2skipper.model.SonosSpeakerInfo
import nl.top2000.radio2skipper.model.StreamStatus
import nl.top2000.radio2skipper.playback.PhoneAudioController
import nl.top2000.radio2skipper.sonos.SonosController
import nl.top2000.radio2skipper.spotify.SpotifyConnectController
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.max

/**
 * Core singleton engine coordinating live Radio 2 analysis, delayed MP3 streaming,
 * clock-aware news/traffic skip, Sonos Wi-Fi control, and Phone/Bluetooth playback.
 */
class Radio2Engine private constructor(private val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val settingsRepo = SettingsRepository(appContext)
    private val detector = JingleDetector()
    private val waveDetector = WaveformJingleDetector()
    private val mp3Buffer = DelayedMp3Buffer()
    private val localServer = LocalStreamServer(
        buffer = mp3Buffer,
        getDelaySeconds = { _uiState.value.settings.delaySeconds },
        onStreamClientEvent = { msg ->
            if (_uiState.value.isRunning && _uiState.value.playbackMode == PlaybackMode.RADIO) {
                addLog("info", msg)
            }
        },
    )
    private val sonosController = SonosController(appContext)
    private val phoneController = PhoneAudioController(appContext)
    private val dlnaController = DlnaController(appContext)
    private val chromecastController = ChromecastController(appContext)
    private val spotifyConnect = SpotifyConnectController(appContext)
    @Volatile private var top2000History: Top2000HistoryRepository? = null

    private val _uiState = MutableStateFlow(
        settingsRepo.load().let { cfg ->
            RadioUiState(
                settings = cfg,
                blocksSkipped = cfg.savedBlocksSkipped,
                totalCommercialSeconds = cfg.savedCommercialSeconds,
                spotifyLoggedIn = spotifyConnect.isLoggedIn(),
                spotifyUserName = spotifyConnect.getUserName(),
            )
        }
    )
    val uiState: StateFlow<RadioUiState> = _uiState.asStateFlow()

    private var ingestJob: Job? = null
    private var telemetryJob: Job? = null
    private var switchJob: Job? = null
    private var spotifyCheckJob: Job? = null

    private var activeDetectionMethod: DetectionMethod? = null
    @Volatile private var lastIntroScore = 0f
    @Volatile private var lastIntroName = ""
    @Volatile private var lastOutroScore = 0f
    @Volatile private var lastOutroName = ""
    @Volatile private var lastAudioLevel = 0f
    private val introPeakWindow = ArrayDeque<Pair<Long, Float>>()
    private val outroPeakWindow = ArrayDeque<Pair<Long, Float>>()

    private val stateMachine = SwitchStateMachine()
    private var lastNearMissLogAtMs: Long = 0L
    private var cumulativeCommercialMs: Long = _uiState.value.settings.savedCommercialSeconds * 1000L
    private var blocksSkipped: Int = _uiState.value.settings.savedBlocksSkipped
    @Volatile private var peakIntroSeen: Float = 0f
    @Volatile private var peakOutroSeen: Float = 0f

    // Rolling 60-second micro-silence tracker for commercial spot-pause confirmation
    private var pauseSecStartMs: Long = 0L
    private var pauseSecSilMs: Int = 0
    private val pauseWindow60s = ArrayDeque<Pair<Long, Int>>()
    private var spotPauses60s: Int = 0
    @Volatile private var awaitingSpotifyWakeReturn: Boolean = false
    @Volatile private var startRadioAfterSpotifyWake: Boolean = false
    @Volatile private var spotifyBroadcastSeenDuringWake: Boolean = false

    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private fun enrichWithTop2000(info: NowPlayingInfo): NowPlayingInfo {
        val peak = top2000History?.lookup(info.artist, info.title)
        return info.copy(top2000Peak = peak)
    }

    private val spotifyMetaReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action != "com.spotify.music.metadatachanged" &&
                action != "com.spotify.music.playbackstatechanged" &&
                action != "com.spotify.music.queuechanged"
            ) return
            val track = intent.getStringExtra("track")?.trim().orEmpty()
            val artist = intent.getStringExtra("artist")?.trim().orEmpty()
            val isPlayingBroadcast = intent.getBooleanExtra("playing", false)
            if (isPlayingBroadcast) {
                spotifyBroadcastSeenDuringWake = true
                _uiState.update { it.copy(spotifySleepingWarning = false, phoneSpotifyPrimed = true) }
            }
            if (track.isNotBlank() || artist.isNotBlank()) {
                val enriched = enrichWithTop2000(
                    NowPlayingInfo(
                        source = "Spotify",
                        title = track,
                        artist = artist,
                        artworkUrl = "",
                    )
                )
                _uiState.update { it.copy(musicNowPlaying = enriched) }
                // Fetch crisp 600x600 HD cover art asynchronously for Phone/Bluetooth tracks
                scope.launch {
                    val hdArt = NowPlayingFetcher.fetchHdArtworkByQuery(artist, track)
                    if (hdArt.isNotBlank()) {
                        _uiState.update { st ->
                            if (st.musicNowPlaying.title == track && st.musicNowPlaying.artist == artist && st.musicNowPlaying.artworkUrl.isBlank()) {
                                st.copy(musicNowPlaying = st.musicNowPlaying.copy(artworkUrl = hdArt))
                            } else st
                        }
                    }
                }
            }
        }
    }

    init {
        runCatching {
            val filter = IntentFilter().apply {
                addAction("com.spotify.music.metadatachanged")
                addAction("com.spotify.music.playbackstatechanged")
                addAction("com.spotify.music.queuechanged")
            }
            ContextCompat.registerReceiver(
                appContext,
                spotifyMetaReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED,
            )
        }
        scope.launch {
            top2000History = Top2000HistoryRepository.loadFromAssets(appContext)
            // Re-enrich any track that arrived while assets were loading
            _uiState.update { st ->
                st.copy(
                    radioNowPlaying = if (st.radioNowPlaying.title.isNotBlank()) enrichWithTop2000(st.radioNowPlaying) else st.radioNowPlaying,
                    musicNowPlaying = if (st.musicNowPlaying.title.isNotBlank()) enrichWithTop2000(st.musicNowPlaying) else st.musicNowPlaying,
                )
            }
            reloadJingles()
            if (spotifyConnect.isLoggedIn()) {
                refreshSpotifyConnectData()
            }
            checkForUpdates(manual = false)
        }
        startNowPlayingLoop()
    }

    fun currentAppVersion(): String = runCatching {
        appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: "1.6.0"
    }.getOrDefault("1.6.0")

    fun checkForUpdates(manual: Boolean = false) {
        scope.launch {
            val cur = currentAppVersion()
            val upd = UpdateChecker.checkLatestRelease(cur)
            if (upd != null) {
                _uiState.update { it.copy(availableUpdate = upd) }
                if (manual) {
                    showToast("Update beschikbaar: v${upd.latestVersion}!")
                }
            } else if (manual) {
                showToast("Je gebruikt al de nieuwste versie (v$cur)")
            }
        }
    }

    fun dismissUpdateBanner() {
        _uiState.update { it.copy(availableUpdate = null) }
    }

    private fun startNowPlayingLoop() {
        scope.launch {
            var tick = 0
            while (isActive) {
                val st = _uiState.value
                // Poll NPO Radio 2 Now Playing every ~12 seconds (every 3rd loop tick)
                if (tick % 3 == 0) {
                    val r2 = NowPlayingFetcher.fetchRadio2NowPlaying()
                    if (r2 != null) {
                        _uiState.update { it.copy(radioNowPlaying = enrichWithTop2000(r2)) }
                    }
                }
                // Poll Sonos or Spotify Connect Now Playing every 4s
                if (st.playbackMode != PlaybackMode.RADIO) {
                    if (st.settings.outputMode == OutputMode.SONOS && st.settings.sonosSpeakerIp.isNotBlank()) {
                        val sonosTrack = sonosController.getNowPlaying(st.settings.sonosSpeakerIp)
                        if (sonosTrack != null) {
                            _uiState.update { it.copy(musicNowPlaying = enrichWithTop2000(sonosTrack)) }
                        }
                    } else if (spotifyConnect.isLoggedIn()) {
                        val spTrack = spotifyConnect.getCurrentlyPlaying()
                        if (spTrack != null) {
                            _uiState.update { it.copy(musicNowPlaying = enrichWithTop2000(spTrack)) }
                        }
                    }
                }
                tick += 1
                delay(4_000L)
            }
        }
    }

    fun selectSonosFavorite(title: String) {
        updateSettings { it.copy(sonosFavoriteTitle = title) }
        val st = _uiState.value
        if (st.isRunning && st.settings.outputMode == OutputMode.SONOS && st.playbackMode != PlaybackMode.RADIO) {
            scope.launch { executeSonosSwitch(st.playbackMode) }
        }
    }

    // ---------- Chromecast (Google Cast) actions ----------
    fun scanChromecastDevices(manualIp: String = "") {
        scope.launch {
            _uiState.update { it.copy(isScanningChromecast = true) }
            val devices = if (manualIp.isNotBlank()) {
                listOfNotNull(runCatching { chromecastController.probeManualIp(manualIp.trim()) }.getOrNull())
            } else {
                runCatching { chromecastController.discoverDevices() }.getOrDefault(emptyList())
            }
            var updatedSettings = _uiState.value.settings
            if (updatedSettings.chromecastIp.isBlank() && devices.isNotEmpty()) {
                val first = devices.first()
                updatedSettings = updatedSettings.copy(
                    chromecastName = first.name,
                    chromecastIp = first.ip,
                    chromecastPort = first.port,
                    chromecastModel = first.model,
                )
                settingsRepo.save(updatedSettings)
            }
            _uiState.update {
                it.copy(
                    isScanningChromecast = false,
                    chromecastDevices = devices,
                    settings = updatedSettings,
                )
            }
            if (updatedSettings.chromecastIp.isNotBlank()) {
                runCatching {
                    val vol = chromecastController.getVolume(updatedSettings.chromecastIp, updatedSettings.chromecastPort)
                    _uiState.update { it.copy(chromecastVolume = vol) }
                }
            }
            addLog("info", "${devices.size} Chromecast(s) gevonden op WiFi")
        }
    }

    fun selectChromecastDevice(dev: ChromecastDeviceInfo) {
        updateSettings {
            it.copy(
                chromecastName = dev.name,
                chromecastIp = dev.ip,
                chromecastPort = dev.port,
                chromecastModel = dev.model,
            )
        }
        scope.launch {
            runCatching {
                val vol = chromecastController.getVolume(dev.ip, dev.port)
                _uiState.update { it.copy(chromecastVolume = vol) }
            }
        }
        addLog("info", "Chromecast gekozen: ${dev.name} (${dev.ip})")
    }

    fun setChromecastVolume(volume: Int) {
        val clamped = volume.coerceIn(0, 100)
        _uiState.update { it.copy(chromecastVolume = clamped) }
        val cfg = _uiState.value.settings
        if (cfg.chromecastIp.isNotBlank()) {
            scope.launch {
                runCatching { chromecastController.setVolume(cfg.chromecastIp, cfg.chromecastPort, clamped) }
            }
        }
    }

    // ---------- DLNA + Spotify Connect actions ----------
    fun scanDlnaDevices() {
        scope.launch {
            _uiState.update { it.copy(isScanningDlna = true) }
            val devices = runCatching { dlnaController.discoverRenderers() }.getOrDefault(emptyList())
            var updatedSettings = _uiState.value.settings
            if (updatedSettings.dlnaAvTransportUrl.isBlank() && devices.isNotEmpty()) {
                val first = devices.first()
                updatedSettings = updatedSettings.copy(
                    dlnaDeviceName = first.name,
                    dlnaDeviceIp = first.ip,
                    dlnaAvTransportUrl = first.avTransportUrl,
                    dlnaRenderingUrl = first.renderingControlUrl,
                    dlnaManufacturer = first.manufacturer,
                )
                settingsRepo.save(updatedSettings)
            }
            _uiState.update { it.copy(isScanningDlna = false, dlnaDevices = devices, settings = updatedSettings) }
        }
    }

    fun selectDlnaDevice(dev: DlnaDeviceInfo) {
        updateSettings {
            it.copy(
                dlnaDeviceName = dev.name,
                dlnaDeviceIp = dev.ip,
                dlnaAvTransportUrl = dev.avTransportUrl,
                dlnaRenderingUrl = dev.renderingControlUrl,
                dlnaManufacturer = dev.manufacturer,
            )
        }
    }

    /**
     * Quick Spotify-Connect-style speaker/output switch directly from the player bottom sheet.
     * Seamlessly pauses the previous output and resumes current playback on the chosen speaker.
     */
    fun switchOutputQuick(
        targetOutput: OutputMode,
        sonosSpeaker: SonosSpeakerInfo? = null,
        dlnaDevice: DlnaDeviceInfo? = null,
        chromecastDevice: ChromecastDeviceInfo? = null,
    ) {
        val oldState = _uiState.value
        val oldCfg = oldState.settings
        val oldDlna = currentDlnaDevice()
        val oldCast = currentChromecastDevice()
        val wasRunning = oldState.isRunning
        val curPlaybackMode = oldState.playbackMode

        // 1. Save newly selected output + speaker
        updateSettings { cfg ->
            var next = cfg.copy(outputMode = targetOutput)
            if (sonosSpeaker != null) {
                next = next.copy(
                    sonosSpeakerIp = sonosSpeaker.ip,
                    sonosSpeakerName = sonosSpeaker.groupLabel,
                )
            }
            if (dlnaDevice != null) {
                next = next.copy(
                    dlnaDeviceName = dlnaDevice.name,
                    dlnaDeviceIp = dlnaDevice.ip,
                    dlnaAvTransportUrl = dlnaDevice.avTransportUrl,
                    dlnaRenderingUrl = dlnaDevice.renderingControlUrl,
                    dlnaManufacturer = dlnaDevice.manufacturer,
                )
            }
            if (chromecastDevice != null) {
                next = next.copy(
                    chromecastName = chromecastDevice.name,
                    chromecastIp = chromecastDevice.ip,
                    chromecastPort = chromecastDevice.port,
                    chromecastModel = chromecastDevice.model,
                )
            }
            next
        }

        if (sonosSpeaker != null) {
            _uiState.update { it.copy(sonosVolume = sonosSpeaker.volume) }
            loadSonosFavorites(sonosSpeaker.ip)
        }
        if (chromecastDevice != null) {
            scope.launch {
                runCatching {
                    val vol = chromecastController.getVolume(chromecastDevice.ip, chromecastDevice.port)
                    _uiState.update { it.copy(chromecastVolume = vol) }
                }
            }
        }

        val label = when (targetOutput) {
            OutputMode.SONOS -> "Sonos (${sonosSpeaker?.groupLabel ?: _uiState.value.settings.sonosSpeakerName})"
            OutputMode.DLNA_SPOTIFY_CONNECT -> "WiFi-speaker (${dlnaDevice?.name ?: _uiState.value.settings.dlnaDeviceName})"
            OutputMode.CHROMECAST -> "Chromecast (${chromecastDevice?.name ?: _uiState.value.settings.chromecastName})"
            OutputMode.PHONE_BLUETOOTH -> "Telefoon / Bluetooth"
        }
        addLog("info", "Geluidsoutput gewijzigd naar $label")

        if (!wasRunning) return

        // 2. Hand off live playback cleanly to the new speaker
        switchJob?.cancel()
        switchJob = scope.launch {
            val changedSonosIp = oldCfg.outputMode == OutputMode.SONOS &&
                (targetOutput != OutputMode.SONOS || (sonosSpeaker != null && sonosSpeaker.ip != oldCfg.sonosSpeakerIp))
            if (changedSonosIp && oldCfg.sonosSpeakerIp.isNotBlank()) {
                runCatching { sonosController.pause(oldCfg.sonosSpeakerIp) }
            }
            val changedDlna = oldCfg.outputMode == OutputMode.DLNA_SPOTIFY_CONNECT &&
                (targetOutput != OutputMode.DLNA_SPOTIFY_CONNECT || (dlnaDevice != null && dlnaDevice.ip != oldCfg.dlnaDeviceIp))
            if (changedDlna) {
                oldDlna?.let { runCatching { dlnaController.stop(it) } }
                if (oldCfg.spotifyConnectDeviceId.isNotBlank() && spotifyConnect.isLoggedIn()) {
                    runCatching { spotifyConnect.pauseOnDevice(oldCfg.spotifyConnectDeviceId) }
                }
            }
            val changedCast = oldCfg.outputMode == OutputMode.CHROMECAST &&
                (targetOutput != OutputMode.CHROMECAST || (chromecastDevice != null && chromecastDevice.ip != oldCfg.chromecastIp))
            if (changedCast) {
                oldCast?.let { runCatching { chromecastController.stop(it.ip, it.port) } }
                if (oldCfg.spotifyConnectDeviceId.isNotBlank() && spotifyConnect.isLoggedIn()) {
                    runCatching { spotifyConnect.pauseOnDevice(oldCfg.spotifyConnectDeviceId) }
                }
            }
            if (oldCfg.outputMode == OutputMode.PHONE_BLUETOOTH && targetOutput != OutputMode.PHONE_BLUETOOTH) {
                phoneController.stopAll()
            }

            val newCfg = _uiState.value.settings
            when (targetOutput) {
                OutputMode.SONOS -> {
                    cancelSpotifySleepCheck()
                    executeSonosSwitch(curPlaybackMode)
                }
                OutputMode.DLNA_SPOTIFY_CONNECT -> {
                    cancelSpotifySleepCheck()
                    executeDlnaSpotifySwitch(curPlaybackMode)
                }
                OutputMode.CHROMECAST -> {
                    cancelSpotifySleepCheck()
                    executeChromecastSwitch(curPlaybackMode)
                }
                OutputMode.PHONE_BLUETOOTH -> {
                    if (curPlaybackMode == PlaybackMode.RADIO) {
                        cancelSpotifySleepCheck()
                        phoneController.startRadio(localServer.port, newCfg.phoneRadioVolume, 0.8f)
                    } else {
                        phoneController.switchToMusicApp(newCfg.resumeTrackEachBreak, 0.5f)
                        startSpotifySleepCheck(1800L)
                    }
                }
            }
        }
    }

    fun buildSpotifyLoginIntent(clientId: String): Intent {
        updateSettings { it.copy(spotifyClientId = clientId.trim()) }
        return spotifyConnect.buildAuthorizeIntent(clientId)
    }

    fun handleSpotifyAuthCallback(uri: Uri, onDone: (Result<String>) -> Unit) {
        scope.launch {
            val res = spotifyConnect.handleCallbackUri(uri)
            res.onSuccess { userName ->
                _uiState.update { it.copy(spotifyLoggedIn = true, spotifyUserName = userName) }
                addLog("info", "Spotify Connect gekoppeld als $userName")
                refreshSpotifyConnectData()
            }.onFailure { err ->
                addLog("error", "Spotify Connect fout: ${err.message}")
            }
            onDone(res)
        }
    }

    fun logoutSpotifyConnect() {
        spotifyConnect.logout()
        _uiState.update {
            it.copy(
                spotifyLoggedIn = false,
                spotifyUserName = "",
                spotifyDevices = emptyList(),
                spotifyPlaylists = emptyList(),
            )
        }
    }

    fun refreshSpotifyConnectData() {
        if (!spotifyConnect.isLoggedIn()) return
        scope.launch {
            _uiState.update { it.copy(isLoadingSpotify = true) }
            val devices = runCatching { spotifyConnect.listDevices() }.getOrDefault(emptyList())
            val playlists = runCatching { spotifyConnect.listPlaylists() }.getOrDefault(emptyList())
            var updatedSettings = _uiState.value.settings
            if (updatedSettings.spotifyConnectDeviceId.isBlank() && devices.isNotEmpty()) {
                val eligible = if (updatedSettings.outputMode == OutputMode.CHROMECAST) {
                    devices.filterNot { it.type.equals("Smartphone", ignoreCase = true) }
                } else {
                    devices
                }
                val chosen = eligible.firstOrNull { it.isActive } ?: eligible.firstOrNull()
                if (chosen != null) {
                    updatedSettings = updatedSettings.copy(
                        spotifyConnectDeviceId = chosen.id,
                        spotifyConnectDeviceName = chosen.name,
                    )
                }
            }
            if (updatedSettings.spotifyConnectPlaylistUri.isBlank() && playlists.isNotEmpty()) {
                updatedSettings = updatedSettings.copy(
                    spotifyConnectPlaylistUri = playlists.first().uri,
                    spotifyConnectPlaylistName = playlists.first().name,
                )
            }
            settingsRepo.save(updatedSettings)
            val activeVol = devices.firstOrNull { it.id == updatedSettings.spotifyConnectDeviceId }?.volumePercent
                ?: _uiState.value.spotifyConnectVolume
            _uiState.update {
                it.copy(
                    isLoadingSpotify = false,
                    spotifyDevices = devices,
                    spotifyPlaylists = playlists,
                    spotifyConnectVolume = activeVol,
                    settings = updatedSettings,
                )
            }
        }
    }

    fun selectSpotifyConnectPlaylist(uri: String, name: String) {
        updateSettings { it.copy(spotifyConnectPlaylistUri = uri, spotifyConnectPlaylistName = name) }
        val st = _uiState.value
        if (st.isRunning && st.settings.outputMode == OutputMode.DLNA_SPOTIFY_CONNECT && st.playbackMode != PlaybackMode.RADIO) {
            scope.launch { executeDlnaSpotifySwitch(st.playbackMode) }
        }
    }

    fun setSpotifyConnectVolume(volume: Int) {
        val v = volume.coerceIn(0, 100)
        _uiState.update { it.copy(spotifyConnectVolume = v) }
        val devId = _uiState.value.settings.spotifyConnectDeviceId
        if (devId.isNotBlank() && spotifyConnect.isLoggedIn()) {
            scope.launch { spotifyConnect.setDeviceVolume(devId, v) }
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val updated = transform(_uiState.value.settings)
        settingsRepo.save(updated)
        _uiState.update { it.copy(settings = updated) }
    }

    fun reloadJingles() {
        detector.clearTemplates()
        waveDetector.clearTemplates()
        val am = appContext.assets
        for (kind in listOf("intro", "outro")) {
            val assetDir = "jingles/$kind"
            val names = runCatching { am.list(assetDir)?.toList() ?: emptyList() }.getOrDefault(emptyList())
            for (name in names.sorted()) {
                runCatching {
                    am.open("$assetDir/$name").use { stream ->
                        val pcm = JingleDetector.decodeWavStream(stream)
                        detector.addTemplateFromPcm(kind, name, pcm, isCustom = false)
                        waveDetector.addTemplate(kind, name, pcm)
                    }
                }.onFailure {
                    Log.w(TAG, "Kon standaard jingle $name niet laden: ${it.message}")
                }
            }

            val customDir = File(appContext.filesDir, "custom_jingles/$kind")
            customDir.listFiles()?.sortedBy { it.name }?.forEach { f ->
                runCatching {
                    f.inputStream().use { stream ->
                        val pcm = JingleDetector.decodeWavStream(stream)
                        detector.addTemplateFromPcm(kind, f.name, pcm, isCustom = true)
                        waveDetector.addTemplate(kind, f.name, pcm)
                    }
                }
            }
        }
        val list = detector.listJingles()
        _uiState.update { it.copy(jingles = list) }
        val nIntro = list.count { it.kind == "intro" }
        val nOutro = list.count { it.kind == "outro" }
        addLog("info", "Jingles geladen: $nIntro intro, $nOutro outro")
    }

    fun importCustomJingle(kind: String, uri: Uri, displayName: String, onDone: (Result<String>) -> Unit) {
        scope.launch {
            val res = runCatching {
                val pcm = AudioFileDecoder.decodeUriTo8kMono(appContext, uri)
                if (pcm.size < JingleDetector.SAMPLE_RATE) {
                    throw IllegalArgumentException("Bestand is te kort (< 1 seconde).")
                }
                val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_").substringBeforeLast('.') + ".wav"
                val outFile = File(appContext.filesDir, "custom_jingles/$kind/$safeName")
                AudioFileDecoder.write8kMonoWav(outFile, pcm)
                reloadJingles()
                safeName
            }
            res.onSuccess { addLog("info", "Eigen $kind-jingle toegevoegd: $it") }
            res.onFailure { addLog("error", "Kon jingle niet importeren: ${it.message}") }
            onDone(res)
        }
    }

    fun scanSonos(manualIp: String = "") {
        scope.launch {
            _uiState.update { it.copy(isScanningSonos = true) }
            val speakers = runCatching { sonosController.discoverSpeakers(manualIp) }.getOrDefault(emptyList())
            val curSettings = _uiState.value.settings
            var updatedSettings = curSettings

            val matched = speakers.firstOrNull { it.ip == curSettings.sonosSpeakerIp } ?: speakers.firstOrNull()
            if (matched != null && curSettings.sonosSpeakerIp.isBlank()) {
                updatedSettings = curSettings.copy(
                    sonosSpeakerIp = matched.ip,
                    sonosSpeakerName = matched.groupLabel,
                )
                settingsRepo.save(updatedSettings)
            }

            _uiState.update {
                it.copy(
                    isScanningSonos = false,
                    sonosSpeakers = speakers,
                    sonosVolume = matched?.volume ?: it.sonosVolume,
                    settings = updatedSettings,
                )
            }

            if (matched != null) {
                loadSonosFavorites(matched.ip)
            }
        }
    }

    fun loadSonosFavorites(speakerIp: String) {
        if (speakerIp.isBlank()) return
        scope.launch {
            val favs = runCatching { sonosController.listFavorites(speakerIp) }.getOrDefault(emptyList())
            var updatedSettings = _uiState.value.settings
            val hasMatchingSaved = favs.any { it.title.equals(updatedSettings.sonosFavoriteTitle, ignoreCase = true) }
            if (updatedSettings.sonosFavoriteTitle.isBlank() || !hasMatchingSaved) {
                val preferred = favs.firstOrNull {
                    it.uri.contains(AppSettings.DEFAULT_PLAYLIST_ID, ignoreCase = true) ||
                        it.title.contains("Verdwenen uit de Top 2000", ignoreCase = true)
                } ?: favs.firstOrNull { it.isSpotify } ?: favs.firstOrNull()
                if (preferred != null) {
                    updatedSettings = updatedSettings.copy(sonosFavoriteTitle = preferred.title)
                    settingsRepo.save(updatedSettings)
                }
            }
            _uiState.update { it.copy(sonosFavorites = favs, settings = updatedSettings) }
        }
    }

    fun setSonosVolume(volume: Int) {
        val ip = _uiState.value.settings.sonosSpeakerIp
        _uiState.update { it.copy(sonosVolume = volume.coerceIn(0, 100)) }
        if (ip.isBlank()) return
        scope.launch {
            runCatching { sonosController.setVolume(ip, volume) }
        }
    }

    fun setPhoneRadioVolume(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        updateSettings { it.copy(phoneRadioVolume = v) }
        phoneController.setRadioVolume(v)
    }

    /** Current speaker volume (0..100) for external Wi-Fi speakers (Sonos / Chromecast / DLNA). */
    fun getActiveSpeakerVolumePercent(): Int {
        val st = _uiState.value
        return when (st.settings.outputMode) {
            OutputMode.SONOS -> st.sonosVolume
            OutputMode.CHROMECAST -> st.chromecastVolume
            OutputMode.DLNA_SPOTIFY_CONNECT -> st.spotifyConnectVolume
            OutputMode.PHONE_BLUETOOTH -> (st.settings.phoneRadioVolume * 100f).toInt()
        }.coerceIn(0, 100)
    }

    /**
     * Sets volume (0..100) on the currently active external Wi-Fi speaker.
     * Returns false for PHONE_BLUETOOTH so Android handles system media volume natively.
     */
    fun setActiveSpeakerVolume(volume: Int): Boolean {
        val st = _uiState.value
        val v = volume.coerceIn(0, 100)
        return when (st.settings.outputMode) {
            OutputMode.SONOS -> {
                if (st.settings.sonosSpeakerIp.isBlank()) return false
                setSonosVolume(v)
                true
            }
            OutputMode.CHROMECAST -> {
                if (st.settings.chromecastIp.isBlank()) return false
                setChromecastVolume(v)
                true
            }
            OutputMode.DLNA_SPOTIFY_CONNECT -> {
                if (st.settings.spotifyConnectDeviceId.isBlank() || !spotifyConnect.isLoggedIn()) return false
                setSpotifyConnectVolume(v)
                true
            }
            OutputMode.PHONE_BLUETOOTH -> false
        }
    }

    /** Adjusts the active external Wi-Fi speaker volume by [deltaPercent] (e.g. +5 / -5). */
    fun adjustActiveSpeakerVolume(deltaPercent: Int): Boolean {
        val st = _uiState.value
        if (!st.isRunning || st.settings.outputMode == OutputMode.PHONE_BLUETOOTH) return false
        val next = (getActiveSpeakerVolumePercent() + deltaPercent).coerceIn(0, 100)
        return setActiveSpeakerVolume(next)
    }

    fun startListening() {
        if (_uiState.value.isRunning) return
        val cal = nlCalendar()
        val suggestCommercial = SwitchStateMachine.shouldSuggestCommercialSwitch(
            hourOfDay = cal.get(Calendar.HOUR_OF_DAY),
            minuteOfHour = cal.get(Calendar.MINUTE),
            skipNewsAndTraffic = _uiState.value.settings.skipNewsAndTraffic,
        )
        _uiState.update {
            it.copy(
                isRunning = true,
                playbackMode = PlaybackMode.RADIO,
                newsStage = NewsStage.NONE,
                streamStatus = StreamStatus.CONNECTING,
                streamError = "",
                showCommercialStartSuggestion = suggestCommercial,
            )
        }
        stateMachine.reset()
        if (suggestCommercial) {
            scope.launch {
                delay(45_000L)
                _uiState.update { it.copy(showCommercialStartSuggestion = false) }
            }
        }

        localServer.start()
        startIngestAndTelemetry()

        // Start playback once enough pre-roll buffer is ready so Sonos gets a solid ~2.5s burst
        scope.launch {
            val cfg = _uiState.value.settings
            val targetPreBufferSec = if (cfg.outputMode == OutputMode.SONOS && cfg.sonosUseDelayedStream) 2.6f else 1.2f
            val waitUntil = System.currentTimeMillis() + if (targetPreBufferSec > 2f) 4500L else 3500L
            while (mp3Buffer.bufferedSeconds() < targetPreBufferSec && System.currentTimeMillis() < waitUntil && _uiState.value.isRunning) {
                delay(150)
            }
            if (!_uiState.value.isRunning) return@launch

            when (cfg.outputMode) {
                OutputMode.SONOS -> executeSonosSwitch(PlaybackMode.RADIO)
                OutputMode.DLNA_SPOTIFY_CONNECT -> executeDlnaSpotifySwitch(PlaybackMode.RADIO)
                OutputMode.CHROMECAST -> executeChromecastSwitch(PlaybackMode.RADIO)
                OutputMode.PHONE_BLUETOOTH -> {
                    phoneController.startRadio(localServer.port, cfg.phoneRadioVolume, 1.0f)
                    addLog("info", "NPO Radio 2 gestart op telefoon / Bluetooth")
                }
            }
        }
    }

    fun stopListening() {
        switchJob?.cancel()
        ingestJob?.cancel()
        telemetryJob?.cancel()
        cancelSpotifySleepCheck()
        switchJob = null
        ingestJob = null
        telemetryJob = null

        val cfg = _uiState.value.settings
        if (_uiState.value.isRunning) {
            when (cfg.outputMode) {
                OutputMode.SONOS -> if (cfg.sonosSpeakerIp.isNotBlank()) {
                    scope.launch { runCatching { sonosController.pause(cfg.sonosSpeakerIp) } }
                }
                OutputMode.DLNA_SPOTIFY_CONNECT -> scope.launch {
                    currentDlnaDevice()?.let { dlnaController.stop(it) }
                    if (cfg.spotifyConnectDeviceId.isNotBlank() && spotifyConnect.isLoggedIn()) {
                        spotifyConnect.pauseOnDevice(cfg.spotifyConnectDeviceId)
                    }
                }
                OutputMode.CHROMECAST -> scope.launch {
                    currentChromecastDevice()?.let { runCatching { chromecastController.stop(it.ip, it.port) } }
                    if (cfg.spotifyConnectDeviceId.isNotBlank() && spotifyConnect.isLoggedIn()) {
                        runCatching { spotifyConnect.pauseOnDevice(cfg.spotifyConnectDeviceId) }
                    }
                }
                OutputMode.PHONE_BLUETOOTH -> phoneController.stopAll()
            }
        }

        localServer.stop()
        mp3Buffer.clear()
        detector.resetStreamState()
        waveDetector.resetStreamState()
        stateMachine.reset()

        _uiState.update {
            it.copy(
                isRunning = false,
                playbackMode = PlaybackMode.RADIO,
                newsStage = NewsStage.NONE,
                streamStatus = StreamStatus.STOPPED,
                bufferedSeconds = 0f,
                safetyRemainingSeconds = null,
                audioLevel = 0f,
                showCommercialStartSuggestion = false,
            )
        }
        addLog("info", "Luisteren gestopt")
    }

    fun dismissSpotifySleepingWarning() {
        _uiState.update { it.copy(spotifySleepingWarning = false) }
    }

    fun clearSwitchError() {
        _uiState.update { it.copy(lastSwitchError = "") }
    }

    private fun showToast(message: String, long: Boolean = false) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(
                appContext,
                message,
                if (long) android.widget.Toast.LENGTH_LONG else android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
    }

    fun skipPhoneSpotifyWakePrompt() {
        _uiState.update { it.copy(phoneSpotifyWakeSkipped = true) }
    }

    /**
     * 1-tap wake-up flow for Phone/Bluetooth: opens the user's Spotify playlist with `:play` so it starts
     * immediately. When the user presses Back to return to our app, [onAppResumed] automatically pauses
     * Spotify (if in Radio mode) and optionally starts Radio 2 right away.
     */
    fun beginSpotifyWakeFlow(context: Context, startRadioOnReturn: Boolean) {
        awaitingSpotifyWakeReturn = true
        startRadioAfterSpotifyWake = startRadioOnReturn
        spotifyBroadcastSeenDuringWake = false
        _uiState.update { it.copy(spotifySleepingWarning = false) }
        NowPlayingFetcher.openSpotifyApp(
            context = context,
            playlistUrlOrUri = _uiState.value.settings.phoneSpotifyPlaylistUrl,
            autoPlay = true,
        )
    }

    /** Called by MainActivity.onResume() to auto-pause Spotify when returning from our 1-tap wake flow. */
    fun onAppResumed(context: Context) {
        if (!awaitingSpotifyWakeReturn) return
        val shouldStartRadio = startRadioAfterSpotifyWake
        awaitingSpotifyWakeReturn = false
        startRadioAfterSpotifyWake = false

        scope.launch {
            delay(180L)
            val st = _uiState.value
            val inMusicMode = st.isRunning && st.playbackMode != PlaybackMode.RADIO
            val heardSpotify = phoneController.isExternalMusicPlaying() || spotifyBroadcastSeenDuringWake

            if (inMusicMode) {
                // Already in commercial / Spotify mode: let Spotify keep playing!
                _uiState.update { it.copy(phoneSpotifyPrimed = true, spotifySleepingWarning = false) }
                return@launch
            }

            // Pause Spotify automatically so user never has to tap Pause manually
            phoneController.pauseExternalMusic()
            _uiState.update {
                it.copy(
                    phoneSpotifyPrimed = true,
                    phoneSpotifyWakeSkipped = false,
                    spotifySleepingWarning = false,
                )
            }
            addLog(
                "info",
                if (heardSpotify) "Spotify wakker gemaakt en automatisch gepauzeerd — klaar voor reclame"
                else "Spotify geopend en gepauzeerd — klaar voor reclame",
            )

            if (shouldStartRadio && !_uiState.value.isRunning) {
                delay(320L)
                Radio2ForegroundService.start(context)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(
                        context,
                        "✓ Spotify staat klaar! Radio 2 start nu.",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            } else {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(
                        context,
                        "✓ Spotify staat klaar voor het eerste reclameblok!",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    private fun cancelSpotifySleepCheck() {
        spotifyCheckJob?.cancel()
        spotifyCheckJob = null
        if (_uiState.value.spotifySleepingWarning) {
            _uiState.update { it.copy(spotifySleepingWarning = false) }
        }
    }

    private fun startSpotifySleepCheck(initialDelayMs: Long) {
        spotifyCheckJob?.cancel()
        _uiState.update { it.copy(spotifySleepingWarning = false) }
        spotifyCheckJob = scope.launch {
            delay(initialDelayMs.coerceAtLeast(1000L))
            var loggedWarning = false
            while (isActive) {
                val st = _uiState.value
                if (!st.isRunning || st.settings.outputMode != OutputMode.PHONE_BLUETOOTH || st.playbackMode == PlaybackMode.RADIO) {
                    _uiState.update { it.copy(spotifySleepingWarning = false) }
                    break
                }
                val playing = phoneController.isExternalMusicPlaying()
                if (playing) {
                    if (st.spotifySleepingWarning || !st.phoneSpotifyPrimed) {
                        _uiState.update { it.copy(spotifySleepingWarning = false, phoneSpotifyPrimed = true) }
                        if (st.spotifySleepingWarning) {
                            addLog("info", "Spotify speelt nu actief door op de achtergrond")
                        }
                    }
                } else if (!loggedWarning) {
                    loggedWarning = true
                    _uiState.update { it.copy(spotifySleepingWarning = true) }
                    addLog("info", "Geen geluid van Spotify — open Spotify even handmatig en druk op Play")
                }
                delay(1500L)
            }
        }
    }

    fun dismissCommercialSuggestion() {
        _uiState.update { it.copy(showCommercialStartSuggestion = false) }
    }

    fun acceptCommercialSuggestion() {
        _uiState.update { it.copy(showCommercialStartSuggestion = false) }
        if (!_uiState.value.isRunning || _uiState.value.playbackMode != PlaybackMode.RADIO) return
        switchMode(
            newMode = PlaybackMode.COMMERCIAL,
            reason = "Direct naar Spotify (lopend reclameblok) — keert bij outro automatisch terug naar Radio 2",
            eventType = "manual",
            fadeDelayMs = 0L,
            isMidBreakStart = true,
        )
    }

    fun toggleManualMode() {
        val current = _uiState.value.playbackMode
        if (current == PlaybackMode.RADIO) {
            switchMode(
                newMode = PlaybackMode.MANUAL_MUSIC,
                reason = "Handmatig overgeschakeld naar eigen muziek",
                eventType = "manual",
                fadeDelayMs = 0L,
            )
        } else {
            switchMode(
                newMode = PlaybackMode.RADIO,
                reason = "Handmatig teruggeschakeld naar Radio 2",
                eventType = "manual",
                fadeDelayMs = 0L,
            )
        }
    }

    fun nextSpotifyTrack() {
        val st = _uiState.value
        if (st.playbackMode == PlaybackMode.RADIO) return
        val cfg = st.settings
        scope.launch {
            when (cfg.outputMode) {
                OutputMode.SONOS -> if (cfg.sonosSpeakerIp.isNotBlank()) {
                    sonosController.nextTrack(cfg.sonosSpeakerIp)
                }
                OutputMode.DLNA_SPOTIFY_CONNECT, OutputMode.CHROMECAST -> if (spotifyConnect.isLoggedIn()) {
                    spotifyConnect.nextTrack(cfg.spotifyConnectDeviceId.ifBlank { null })
                }
                OutputMode.PHONE_BLUETOOTH -> {
                    if (spotifyConnect.isLoggedIn()) {
                        spotifyConnect.nextTrack(null)
                    } else {
                        phoneController.nextTrack()
                    }
                }
            }
            delay(750L)
            refreshActiveMusicNowPlaying()
        }
    }

    fun previousSpotifyTrack() {
        val st = _uiState.value
        if (st.playbackMode == PlaybackMode.RADIO) return
        val cfg = st.settings
        scope.launch {
            when (cfg.outputMode) {
                OutputMode.SONOS -> if (cfg.sonosSpeakerIp.isNotBlank()) {
                    sonosController.previousTrack(cfg.sonosSpeakerIp)
                }
                OutputMode.DLNA_SPOTIFY_CONNECT, OutputMode.CHROMECAST -> if (spotifyConnect.isLoggedIn()) {
                    spotifyConnect.previousTrack(cfg.spotifyConnectDeviceId.ifBlank { null })
                }
                OutputMode.PHONE_BLUETOOTH -> {
                    if (spotifyConnect.isLoggedIn()) {
                        spotifyConnect.previousTrack(null)
                    } else {
                        phoneController.previousTrack()
                    }
                }
            }
            delay(750L)
            refreshActiveMusicNowPlaying()
        }
    }

    private fun refreshActiveMusicNowPlaying() {
        val st = _uiState.value
        if (st.playbackMode == PlaybackMode.RADIO) return
        if (st.settings.outputMode == OutputMode.SONOS && st.settings.sonosSpeakerIp.isNotBlank()) {
            val sonosTrack = sonosController.getNowPlaying(st.settings.sonosSpeakerIp)
            if (sonosTrack != null) {
                _uiState.update { it.copy(musicNowPlaying = enrichWithTop2000(sonosTrack)) }
            }
        } else if (spotifyConnect.isLoggedIn()) {
            val spTrack = spotifyConnect.getCurrentlyPlaying()
            if (spTrack != null) {
                _uiState.update { it.copy(musicNowPlaying = enrichWithTop2000(spTrack)) }
            }
        }
    }

    fun simulateIntro() {
        val now = System.currentTimeMillis()
        lastIntroScore = 0.92f
        lastIntroName = "simulatie"
        synchronized(introPeakWindow) { introPeakWindow.addLast(now to 0.92f) }

        val st = _uiState.value
        if (!st.isRunning) {
            showToast("Druk eerst op Play op het hoofdscherm voordat je Test Intro gebruikt.", long = true)
            return
        }
        if (st.playbackMode == PlaybackMode.COMMERCIAL && st.newsStage == NewsStage.NEWS_TRAFFIC) {
            val cal = nlCalendar()
            val cfg = currentPolicyConfig(st.settings)
            val act = stateMachine.evaluateDetection(
                DetectionTickInput(now, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), 0.92f, "simulatie", 0f, "", 0),
                cfg,
            )
            if (act is SwitchAction.UpdateNewsStage) {
                _uiState.update { it.copy(newsStage = act.stage) }
                addLog("intro", "Test: 2e reclame-intro (na nieuws/verkeer) — wacht op 2e outro")
                showToast("Test: 2e reclameblok — blijft op Spotify tot 2e outro")
                return
            }
        }
        switchMode(
            newMode = PlaybackMode.COMMERCIAL,
            reason = "Test-simulatie: reclame-intro herkend -> eigen muziek",
            eventType = "intro",
            fadeDelayMs = 0L,
        )
        showToast("Test Intro → schakelt over naar Spotify...")
    }

    fun simulateOutro() {
        val now = System.currentTimeMillis()
        lastOutroScore = 0.91f
        lastOutroName = "simulatie"
        synchronized(outroPeakWindow) { outroPeakWindow.addLast(now to 0.91f) }

        if (_uiState.value.playbackMode == PlaybackMode.COMMERCIAL || _uiState.value.playbackMode == PlaybackMode.MANUAL_MUSIC) {
            handleOutroDuringCommercial(now, 0.91f, "simulatie", 0L, isSimulation = true)
        } else {
            switchMode(
                newMode = PlaybackMode.RADIO,
                reason = "Test-simulatie: reclame-outro herkend -> Radio 2",
                eventType = "outro",
                fadeDelayMs = 0L,
            )
        }
    }

    private fun startIngestAndTelemetry() {
        ingestJob?.cancel()
        telemetryJob?.cancel()

        ingestJob = scope.launch {
            var backoffMs = 1000L
            while (isActive && _uiState.value.isRunning) {
                val urlStr = _uiState.value.settings.streamUrl
                _uiState.update { it.copy(streamStatus = StreamStatus.CONNECTING, streamError = "") }
                detector.resetStreamState()
                waveDetector.resetStreamState()

                val pcmDecoder = LiveMp3PcmDecoder { pcm8k ->
                    val method = _uiState.value.settings.detectionMethod
                    val useWave = method == DetectionMethod.WAVEFORM
                    if (method != activeDetectionMethod) {
                        // Oude audio in de buffers mag na wisselen van methode niet meer meetellen
                        activeDetectionMethod = method
                        detector.resetStreamState()
                        waveDetector.resetStreamState()
                    }
                    val res = detector.processPcm(pcm8k, scoreTemplates = !useWave)
                    onDetectionResult(res, if (useWave) waveDetector.processPcm(pcm8k) else null)
                }

                var conn: HttpURLConnection? = null
                try {
                    conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8000
                        readTimeout = 15000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "Radio2SkipperAndroid/1.0")
                    }
                    val code = conn.responseCode
                    if (code !in 200..299) throw IllegalStateException("HTTP $code")

                    pcmDecoder.start()
                    _uiState.update { it.copy(streamStatus = StreamStatus.LIVE, streamError = "") }
                    backoffMs = 1000L
                    addLog("info", "Verbonden met NPO Radio 2 live stream")

                    val buf = ByteArray(4096)
                    conn.inputStream.use { input ->
                        while (isActive && _uiState.value.isRunning) {
                            val n = input.read(buf)
                            if (n < 0) break
                            if (n > 0) {
                                val slice = buf.copyOf(n)
                                mp3Buffer.push(slice)
                                pcmDecoder.feedMp3Bytes(slice, n)
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (isActive && _uiState.value.isRunning) {
                        _uiState.update {
                            it.copy(
                                streamStatus = StreamStatus.RECONNECTING,
                                streamError = e.message ?: "Verbinding verbroken",
                            )
                        }
                        addLog("error", "Stream onderbroken, herverbinden... (${e.message})")
                    }
                } finally {
                    pcmDecoder.stop()
                    runCatching { conn?.disconnect() }
                }

                if (isActive && _uiState.value.isRunning) {
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(10_000L)
                }
            }
        }

        telemetryJob = scope.launch {
            while (isActive && _uiState.value.isRunning) {
                val now = System.currentTimeMillis()
                checkSafetyNet(now)

                val introPeak = getPeakScore(introPeakWindow, lastIntroScore, now)
                val outroPeak = getPeakScore(outroPeakWindow, lastOutroScore, now)
                val safetyRem = stateMachine.computeSafetyRemainingSec(now, _uiState.value.settings.safetyTimeoutMinutes)
                val curCommMs = if (stateMachine.playbackMode == PlaybackMode.COMMERCIAL && stateMachine.commercialStartedAtMs != null) {
                    now - (stateMachine.commercialStartedAtMs ?: now)
                } else 0L

                _uiState.update { st ->
                    val nextHist = (st.scoreHistory + ScorePoint(introPeak, outroPeak)).takeLast(120)
                    st.copy(
                        bufferedSeconds = mp3Buffer.bufferedSeconds(),
                        introScore = introPeak,
                        introMatchName = lastIntroName,
                        outroScore = outroPeak,
                        outroMatchName = lastOutroName,
                        peakIntroScore = peakIntroSeen,
                        peakOutroScore = peakOutroSeen,
                        audioLevel = lastAudioLevel,
                        safetyRemainingSeconds = safetyRem,
                        blocksSkipped = blocksSkipped,
                        totalCommercialSeconds = ((cumulativeCommercialMs + curCommMs) / 1000L).toInt(),
                        scoreHistory = nextHist,
                    )
                }
                delay(200L)
            }
        }
    }

    private fun updateSpotPauseTracker(nowMs: Long, silenceMs: Int): Int {
        if (pauseSecStartMs == 0L) pauseSecStartMs = nowMs
        pauseSecSilMs += max(0, silenceMs)
        if (nowMs - pauseSecStartMs >= 1000L) {
            val hasPause = if (pauseSecSilMs >= 160) 1 else 0
            pauseWindow60s.addLast(nowMs to hasPause)
            pauseSecStartMs = nowMs
            pauseSecSilMs = 0
            val cutoff = nowMs - 60_000L
            while (pauseWindow60s.isNotEmpty() && pauseWindow60s.first().first < cutoff) {
                pauseWindow60s.removeFirst()
            }
            spotPauses60s = pauseWindow60s.sumOf { it.second }
        }
        return spotPauses60s
    }

    private fun currentPolicyConfig(cfg: AppSettings): SwitchPolicyConfig =
        SwitchPolicyConfig(
            introThreshold = cfg.introThreshold,
            outroThreshold = cfg.outroThreshold,
            skipNewsAndTraffic = cfg.skipNewsAndTraffic,
            safetyTimeoutMinutes = cfg.safetyTimeoutMinutes,
            delaySeconds = cfg.delaySeconds,
            crossfadeSeconds = cfg.crossfadeSeconds,
            isExternalNetworkSpeaker = cfg.outputMode == OutputMode.SONOS ||
                cfg.outputMode == OutputMode.DLNA_SPOTIFY_CONNECT ||
                cfg.outputMode == OutputMode.CHROMECAST,
        )

    /** Maps the waveform scores onto the existing meter fields (intro gauge also shows the lead sound). */
    private fun meterResult(classic: DetectionResult, wave: WaveResult?): DetectionResult =
        if (wave == null) classic else classic.copy(
            introScore = max(wave.lead, wave.intro),
            introName = "geluidsgolf",
            outroScore = wave.outro,
            outroName = "geluidsgolf",
        )

    private fun onDetectionResult(classic: DetectionResult, wave: WaveResult?) {
        val now = System.currentTimeMillis()
        val res = meterResult(classic, wave)
        lastIntroScore = res.introScore
        lastIntroName = res.introName
        lastOutroScore = res.outroScore
        lastOutroName = res.outroName
        lastAudioLevel = res.audioLevel
        if (res.introScore > peakIntroSeen) peakIntroSeen = res.introScore
        if (res.outroScore > peakOutroSeen) peakOutroSeen = res.outroScore

        synchronized(introPeakWindow) { introPeakWindow.addLast(now to res.introScore) }
        synchronized(outroPeakWindow) { outroPeakWindow.addLast(now to res.outroScore) }

        val pauses60s = updateSpotPauseTracker(now, res.silenceMs)

        val st = _uiState.value
        val cfg = st.settings
        val cal = nlCalendar()
        val curHour = cal.get(Calendar.HOUR_OF_DAY)
        val curMinute = cal.get(Calendar.MINUTE)
        val basePolicy = currentPolicyConfig(cfg)
        val policy = if (wave == null) basePolicy else basePolicy.copy(
            introThreshold = WaveformJingleDetector.JINGLE_THRESHOLD,
            outroThreshold = WaveformJingleDetector.JINGLE_THRESHOLD,
            scoresAreConfirmed = true,
        )
        val effectiveIntroThresh = if (wave != null) {
            policy.introThreshold
        } else {
            SwitchStateMachine.effectiveIntroThreshold(cfg.introThreshold, curHour, curMinute)
        }
        // Geluidsgolf: alleen bevestigde herkenningen tellen; het voorgeluidje geldt als start van blok 1.
        val outroHit = wave?.hits?.firstOrNull { it.kind == WaveHitKind.OUTRO }
        val introHit = wave?.hits?.firstOrNull { it.kind == WaveHitKind.INTRO }
            ?: wave?.hits?.firstOrNull { it.kind == WaveHitKind.LEAD && stateMachine.playbackMode == PlaybackMode.RADIO }
        val decideIntro = if (wave == null) res.introScore else introHit?.score ?: 0f
        val decideOutro = if (wave == null) res.outroScore else outroHit?.score ?: 0f
        val decideIntroName = when {
            introHit == null -> res.introName
            introHit.kind == WaveHitKind.LEAD -> "voorgeluidje"
            else -> introHit.name
        }

        val action = stateMachine.evaluateDetection(
            DetectionTickInput(
                nowMs = now,
                hourOfDay = curHour,
                minuteOfHour = curMinute,
                introScore = decideIntro,
                introName = decideIntroName,
                outroScore = decideOutro,
                outroName = outroHit?.name ?: res.outroName,
                spotPauses60s = pauses60s,
            ),
            policy,
        )

        when (action) {
            is SwitchAction.SwitchToMode -> switchMode(
                newMode = action.newMode,
                reason = action.reason,
                eventType = action.eventType,
                fadeDelayMs = action.fadeDelayMs,
            )
            is SwitchAction.UpdateNewsStage -> {
                _uiState.update { it.copy(newsStage = action.stage) }
                addLog(action.eventType, action.message)
            }
            SwitchAction.None -> {
                if (st.playbackMode == PlaybackMode.RADIO) {
                    if (res.introScore >= 0.28f && res.introScore < effectiveIntroThresh && now - lastNearMissLogAtMs > 15_000L) {
                        lastNearMissLogAtMs = now
                        addLog("info", "Bijna-match intro: ${(res.introScore * 100).toInt()}% (actieve drempel ${(effectiveIntroThresh * 100).toInt()}%)")
                    }
                } else if (res.outroScore >= (if (wave == null) 0.35f else 0.28f) && res.outroScore < policy.outroThreshold && now - lastNearMissLogAtMs > 15_000L) {
                    lastNearMissLogAtMs = now
                    addLog("info", "Bijna-match outro: ${(res.outroScore * 100).toInt()}% (drempel staat op ${(policy.outroThreshold * 100).toInt()}%)")
                }
            }
        }
    }

    private fun handleOutroDuringCommercial(
        now: Long,
        score: Float,
        jingleName: String,
        fadeDelayMs: Long,
        isSimulation: Boolean,
    ) {
        val cfg = _uiState.value.settings
        val curMinute = nlCalendar().get(Calendar.MINUTE)
        when (val action = stateMachine.evaluateOutro(now, curMinute, score, jingleName, fadeDelayMs, currentPolicyConfig(cfg), isSimulation)) {
            is SwitchAction.UpdateNewsStage -> {
                _uiState.update { it.copy(newsStage = action.stage) }
                addLog(action.eventType, action.message)
            }
            is SwitchAction.SwitchToMode -> switchMode(
                newMode = action.newMode,
                reason = action.reason,
                eventType = action.eventType,
                fadeDelayMs = action.fadeDelayMs,
            )
            SwitchAction.None -> Unit
        }
    }

    private fun switchMode(
        newMode: PlaybackMode,
        reason: String,
        eventType: String,
        fadeDelayMs: Long,
        isMidBreakStart: Boolean = false,
    ) {
        val now = System.currentTimeMillis()
        val previousMode = _uiState.value.playbackMode
        val curMinute = nlCalendar().get(Calendar.MINUTE)
        val closedCommercialMs = stateMachine.commitModeSwitch(
            newMode = newMode,
            nowMs = now,
            minuteOfHour = curMinute,
            isMidBreakStart = isMidBreakStart,
        )

        if (closedCommercialMs > 0L) {
            cumulativeCommercialMs += closedCommercialMs
            updateSettings {
                it.copy(
                    savedBlocksSkipped = blocksSkipped,
                    savedCommercialSeconds = (cumulativeCommercialMs / 1000L).toInt(),
                )
            }
        }

        if (newMode == PlaybackMode.COMMERCIAL) {
            blocksSkipped += 1
            updateSettings { it.copy(savedBlocksSkipped = blocksSkipped) }
        }

        _uiState.update {
            it.copy(
                playbackMode = newMode,
                newsStage = stateMachine.newsStage,
                blocksSkipped = blocksSkipped,
                showCommercialStartSuggestion = false,
            )
        }
        addLog(eventType, reason)

        if (!_uiState.value.isRunning) return

        switchJob?.cancel()
        switchJob = scope.launch {
            if (fadeDelayMs > 0L) delay(fadeDelayMs)
            val cfg = _uiState.value.settings
            when (cfg.outputMode) {
                OutputMode.SONOS -> executeSonosSwitch(newMode, rollbackMode = previousMode)
                OutputMode.DLNA_SPOTIFY_CONNECT -> executeDlnaSpotifySwitch(newMode)
                OutputMode.CHROMECAST -> executeChromecastSwitch(newMode)
                OutputMode.PHONE_BLUETOOTH -> {
                    if (newMode == PlaybackMode.RADIO) {
                        cancelSpotifySleepCheck()
                        if (spotifyConnect.isLoggedIn()) {
                            runCatching { spotifyConnect.pauseOnDevice(null) }
                        }
                        phoneController.switchBackToRadio(localServer.port, cfg.phoneRadioVolume, cfg.crossfadeSeconds)
                    } else {
                        val playlistUri = NowPlayingFetcher.toSpotifyPlaylistUri(cfg.phoneSpotifyPlaylistUrl)
                            ?: AppSettings.DEFAULT_PLAYLIST_URI
                        val apiStarted = if (spotifyConnect.isLoggedIn()) {
                            runCatching {
                                val devices = spotifyConnect.listDevices()
                                val phoneDev = devices.firstOrNull {
                                    it.type.equals("Smartphone", ignoreCase = true)
                                } ?: devices.firstOrNull { it.isActive }
                                val detail = spotifyConnect.playOnDevice(
                                    deviceId = phoneDev?.id,
                                    playlistUri = playlistUri,
                                    trackCount = 0,
                                    resumeTrack = cfg.resumeTrackEachBreak,
                                )
                                addLog("info", "Spotify op telefoon gestart ($detail)")
                                true
                            }.getOrDefault(false)
                        } else false

                        if (apiStarted) {
                            phoneController.fadeOutRadioOnly(cfg.crossfadeSeconds)
                        } else {
                            phoneController.switchToMusicApp(cfg.resumeTrackEachBreak, cfg.crossfadeSeconds)
                        }
                        val fadeWaitMs = (cfg.crossfadeSeconds * 1000f).toLong().coerceAtLeast(400L) + 1400L
                        startSpotifySleepCheck(fadeWaitMs)
                    }
                }
            }
        }
    }

    private fun currentChromecastDevice(): ChromecastDeviceInfo? {
        val cfg = _uiState.value.settings
        if (cfg.chromecastIp.isBlank()) return null
        return ChromecastDeviceInfo(
            name = cfg.chromecastName.ifBlank { "Chromecast" },
            model = cfg.chromecastModel.ifBlank { "Chromecast" },
            ip = cfg.chromecastIp,
            port = cfg.chromecastPort,
        )
    }

    private suspend fun executeChromecastSwitch(targetMode: PlaybackMode) {
        val cfg = _uiState.value.settings
        val castDev = currentChromecastDevice()
        _uiState.update { it.copy(lastSwitchError = "") }
        runCatching {
            if (targetMode == PlaybackMode.RADIO) {
                if (spotifyConnect.isLoggedIn()) {
                    runCatching { spotifyConnect.pauseOnDevice(cfg.spotifyConnectDeviceId.ifBlank { null }) }
                }
                if (castDev == null) {
                    throw IllegalStateException("Kies eerst een Chromecast in Instellingen.")
                }
                val label = chromecastController.playRadio(
                    device = castDev,
                    localPort = localServer.port,
                    useDelayedStream = cfg.sonosUseDelayedStream,
                    directStreamUrl = cfg.streamUrl,
                )
                addLog("info", "Chromecast (${castDev.name}) speelt Radio 2 ($label)")
            } else {
                // 1. ALWAYS stop Radio 2 cleanly on Chromecast + cut local stream pipe FIRST
                //    so Radio 2 NEVER keeps playing or bleeds into Spotify!
                if (castDev != null) {
                    runCatching {
                        chromecastController.fadeOutAndStop(castDev.ip, castDev.port, cfg.crossfadeSeconds)
                    }.onFailure { err ->
                        addLog("info", "Chromecast stop-poging waarschuwing: ${err.message}")
                    }
                }
                localServer.disconnectActiveClients()

                if (!spotifyConnect.isLoggedIn()) {
                    throw IllegalStateException("Radio 2 is gestopt, maar je bent nog niet ingelogd bij Spotify Connect (Instellingen → Spotify-afspeellijst).")
                }

                // 2. Check whether an explicitly selected Spotify Connect device (e.g. Music Assistant)
                //    or the Chromecast itself already shows up in Spotify Connect.
                //    NEVER fall back to a Smartphone!
                fun matchDevice(list: List<nl.top2000.radio2skipper.model.SpotifyDeviceInfo>, hintId: String): nl.top2000.radio2skipper.model.SpotifyDeviceInfo? {
                    if (hintId.isNotBlank()) {
                        list.firstOrNull { it.id == hintId }?.let { return it }
                    }
                    if (cfg.spotifyConnectDeviceId.isNotBlank()) {
                        list.firstOrNull {
                            it.id == cfg.spotifyConnectDeviceId &&
                                !it.type.equals("Smartphone", ignoreCase = true)
                        }?.let { return it }
                    }
                    if (castDev != null) {
                        list.firstOrNull { it.name.equals(castDev.name, ignoreCase = true) }?.let { return it }
                        list.firstOrNull {
                            !it.type.equals("Smartphone", ignoreCase = true) && (
                                it.name.contains(castDev.name, ignoreCase = true) ||
                                    castDev.name.contains(it.name, ignoreCase = true)
                                )
                        }?.let { return it }
                    }
                    return null
                }

                var devices = runCatching { spotifyConnect.listDevices() }.getOrDefault(emptyList())
                var targetDev = matchDevice(devices, "")
                var wakeDevId = ""
                var wakeDetail = ""

                // 3. If Chromecast disappeared from Spotify Connect after Radio 2, launch Spotify Cast App (CC32E753)
                if (targetDev == null && castDev != null) {
                    addLog("info", "Spotify Cast app openen op ${castDev.name}...")
                    val token = spotifyConnect.getAccessTokenForCast()
                    val wakeRes = chromecastController.wakeSpotifyApp(castDev.ip, castDev.port, token, cfg.spotifyClientId)
                    wakeDevId = wakeRes.deviceId
                    wakeDetail = wakeRes.detail
                    addLog("info", "Spotify Cast wake: ok=${wakeRes.accepted} (${wakeRes.detail})")

                    if (wakeDetail.contains("ERROR-LOGIN-FAILED", ignoreCase = true) || wakeDetail.contains("202")) {
                        throw IllegalStateException(
                            "Deze Chromecast / Google TV (${castDev.name}) weigert automatische Spotify-login vanuit externe apps (fout 202). " +
                                "Tip: kies 'Telefoon / Bluetooth' in deze app en cast je telefoonaudio via Google Home → Audio casten — dan gaan zowel Radio 2 als Spotify via je TV!"
                        )
                    }

                    // Poll Spotify Connect up to 3 times using cancellable coroutine delay()
                    for (attempt in 1..3) {
                        delay(1300L)
                        devices = runCatching { spotifyConnect.listDevices() }.getOrDefault(emptyList())
                        targetDev = matchDevice(devices, wakeDevId)
                        if (targetDev != null) break
                    }
                }

                val targetId = targetDev?.id ?: wakeDevId
                if (targetId.isBlank()) {
                    val reasonExtra = if (wakeDetail.isNotBlank()) " ($wakeDetail)" else ""
                    throw IllegalStateException(
                        "Chromecast '${castDev?.name ?: ""}' werd niet zichtbaar in Spotify Connect$reasonExtra. " +
                            "Tip: gebruik Google Home → Audio casten met 'Telefoon / Bluetooth' zodat zowel Radio 2 als Spotify op je TV spelen."
                    )
                }

                val plInfo = _uiState.value.spotifyPlaylists.firstOrNull { it.uri == cfg.spotifyConnectPlaylistUri }
                val detail = spotifyConnect.playOnDevice(
                    deviceId = targetId,
                    playlistUri = cfg.spotifyConnectPlaylistUri,
                    trackCount = plInfo?.trackCount ?: 0,
                    resumeTrack = cfg.resumeTrackEachBreak,
                )
                val targetName = targetDev?.name ?: cfg.spotifyConnectDeviceName.ifBlank { castDev?.name ?: "Chromecast" }
                addLog("info", "Spotify op Chromecast ($targetName) speelt '${cfg.spotifyConnectPlaylistName}' ($detail)")
            }
        }.onFailure { err ->
            val msg = err.message ?: "Onbekende fout bij Chromecast"
            _uiState.update { it.copy(lastSwitchError = msg) }
            addLog("error", "Chromecast / Spotify fout: $msg")
            showToast("Chromecast: $msg", long = true)
        }
    }

    private fun currentDlnaDevice(): DlnaDeviceInfo? {
        val cfg = _uiState.value.settings
        if (cfg.dlnaAvTransportUrl.isBlank()) return null
        return DlnaDeviceInfo(
            name = cfg.dlnaDeviceName.ifBlank { "WiFi-speaker" },
            manufacturer = cfg.dlnaManufacturer,
            ip = cfg.dlnaDeviceIp,
            avTransportUrl = cfg.dlnaAvTransportUrl,
            renderingControlUrl = cfg.dlnaRenderingUrl,
        )
    }

    private fun executeDlnaSpotifySwitch(targetMode: PlaybackMode) {
        val cfg = _uiState.value.settings
        val dlnaDev = currentDlnaDevice()
        runCatching {
            if (targetMode == PlaybackMode.RADIO) {
                if (cfg.spotifyConnectDeviceId.isNotBlank() && spotifyConnect.isLoggedIn()) {
                    spotifyConnect.pauseOnDevice(cfg.spotifyConnectDeviceId)
                }
                if (dlnaDev == null) {
                    throw IllegalStateException("Kies eerst een WiFi-speaker.")
                }
                val label = dlnaController.playRadio(
                    device = dlnaDev,
                    localPort = localServer.port,
                    useDelayedStream = cfg.sonosUseDelayedStream,
                    directStreamUrl = cfg.streamUrl,
                )
                addLog("info", "WiFi-speaker (${dlnaDev.name}) speelt Radio 2 ($label)")
            } else {
                if (!spotifyConnect.isLoggedIn()) {
                    throw IllegalStateException("Log eerst in bij Spotify Connect.")
                }
                if (cfg.spotifyConnectDeviceId.isBlank()) {
                    throw IllegalStateException("Kies eerst een Spotify Connect-speaker (tik op Ververs).")
                }
                dlnaDev?.let { dlnaController.stop(it) }
                val plInfo = _uiState.value.spotifyPlaylists.firstOrNull { it.uri == cfg.spotifyConnectPlaylistUri }
                val detail = spotifyConnect.playOnDevice(
                    deviceId = cfg.spotifyConnectDeviceId,
                    playlistUri = cfg.spotifyConnectPlaylistUri,
                    trackCount = plInfo?.trackCount ?: 0,
                    resumeTrack = cfg.resumeTrackEachBreak,
                )
                addLog("info", "Spotify Connect (${cfg.spotifyConnectDeviceName}) speelt '${cfg.spotifyConnectPlaylistName}' ($detail)")
            }
        }.onFailure { err ->
            addLog("error", "DLNA/Spotify Connect fout: ${err.message}")
        }
    }

    private fun executeSonosSwitch(targetMode: PlaybackMode, rollbackMode: PlaybackMode? = null) {
        val cfg = _uiState.value.settings
        if (cfg.sonosSpeakerIp.isBlank()) {
            addLog("error", "Geen Sonos-speaker gekozen in instellingen.")
            return
        }
        _uiState.update { it.copy(lastSwitchError = "") }

        fun attemptSwitch() {
            if (targetMode == PlaybackMode.RADIO) {
                val label = sonosController.playRadio(
                    speakerIp = cfg.sonosSpeakerIp,
                    localPort = localServer.port,
                    useDelayedStream = cfg.sonosUseDelayedStream,
                    directStreamUrl = cfg.streamUrl,
                    fadeSeconds = cfg.crossfadeSeconds,
                )
                addLog("info", "Sonos (${cfg.sonosSpeakerName}) speelt Radio 2 ($label)")
            } else {
                if (cfg.sonosFavoriteTitle.isBlank()) {
                    throw IllegalStateException("Kies eerst een Sonos Favoriet (Spotify-lijst).")
                }
                val detail = sonosController.playFavorite(
                    speakerIp = cfg.sonosSpeakerIp,
                    favoriteTitle = cfg.sonosFavoriteTitle,
                    resumeTrack = cfg.resumeTrackEachBreak,
                    fadeSeconds = cfg.crossfadeSeconds,
                )
                addLog("info", "Sonos (${cfg.sonosSpeakerName}) speelt '${cfg.sonosFavoriteTitle}' ($detail)")
            }
        }

        var lastError: Throwable? = null
        for (attempt in 1..2) {
            val res = runCatching { attemptSwitch() }
            if (res.isSuccess) {
                return
            }
            lastError = res.exceptionOrNull()
            if (attempt == 1) {
                addLog("info", "Sonos tijdelijk onbereikbaar, nogmaals proberen via Wi-Fi...")
                runCatching { Thread.sleep(1500L) }
            }
        }

        val errMsg = lastError?.message ?: "Onbekende Sonos-fout"
        addLog("error", "Sonos fout: $errMsg")
        _uiState.update { st ->
            val revertedMode = if (rollbackMode != null && rollbackMode != targetMode) {
                stateMachine.commitModeSwitch(rollbackMode, System.currentTimeMillis())
                rollbackMode
            } else {
                st.playbackMode
            }
            st.copy(
                playbackMode = revertedMode,
                lastSwitchError = "Sonos niet bereikbaar: $errMsg",
            )
        }
    }

    private fun checkSafetyNet(now: Long) {
        val action = stateMachine.evaluateSafetyNet(now, _uiState.value.settings.safetyTimeoutMinutes)
        if (action is SwitchAction.SwitchToMode) {
            switchMode(
                newMode = action.newMode,
                reason = action.reason,
                eventType = action.eventType,
                fadeDelayMs = action.fadeDelayMs,
            )
        }
    }

    private fun getPeakScore(window: ArrayDeque<Pair<Long, Float>>, fallback: Float, now: Long): Float {
        synchronized(window) {
            while (window.isNotEmpty() && now - window.first().first > 650L) {
                window.removeFirst()
            }
            return window.maxOfOrNull { it.second } ?: fallback
        }
    }

    private fun addLog(type: String, message: String) {
        val entry = LogEntry(time = timeFmt.format(Date()), type = type, message = message)
        _uiState.update { st -> st.copy(events = (listOf(entry) + st.events).take(80)) }
    }

    companion object {
        private const val TAG = "Radio2Engine"
        private val NL_TIME_ZONE: TimeZone = TimeZone.getTimeZone("Europe/Amsterdam")

        fun nlCalendar(): Calendar = Calendar.getInstance(NL_TIME_ZONE)

        @Volatile private var instance: Radio2Engine? = null

        fun getInstance(context: Context): Radio2Engine =
            instance ?: synchronized(this) {
                instance ?: Radio2Engine(context.applicationContext).also { instance = it }
            }

        fun isTopOfHourNewsWindow(minute: Int = nlCalendar().get(Calendar.MINUTE)): Boolean =
            SwitchStateMachine.isTopOfHourNewsWindow(minute)

        fun isCommercialWindow(minute: Int = nlCalendar().get(Calendar.MINUTE)): Boolean =
            SwitchStateMachine.isCommercialWindow(minute)

        fun effectiveIntroThreshold(
            base: Float,
            minute: Int = nlCalendar().get(Calendar.MINUTE),
            hour: Int = nlCalendar().get(Calendar.HOUR_OF_DAY),
        ): Float = SwitchStateMachine.effectiveIntroThreshold(base, hour, minute)
    }
}
