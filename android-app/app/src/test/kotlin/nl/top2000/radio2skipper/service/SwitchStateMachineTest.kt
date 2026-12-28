package nl.top2000.radio2skipper.service

import nl.top2000.radio2skipper.model.NewsStage
import nl.top2000.radio2skipper.model.PlaybackMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SwitchStateMachineTest {

    private val defaultCfg = SwitchPolicyConfig(
        introThreshold = 0.45f,
        outroThreshold = 0.44f,
        skipNewsAndTraffic = true,
        safetyTimeoutMinutes = 8.0f,
    )

    @Test
    fun `daytime commercial window catches softer 38 percent intro while night stays strict`() {
        assertEquals(0.37f, SwitchStateMachine.effectiveIntroThreshold(0.45f, hourOfDay = 16, minuteOfHour = 57), 0.001f)
        assertEquals(0.50f, SwitchStateMachine.effectiveIntroThreshold(0.45f, hourOfDay = 2, minuteOfHour = 59), 0.001f)
        assertEquals(0.50f, SwitchStateMachine.effectiveIntroThreshold(0.45f, hourOfDay = 14, minuteOfHour = 30), 0.001f)

        val sm = SwitchStateMachine()
        // At 16:57 (De Wild in de Middag case), 37.9% intro dominates outro (15%) -> switches to COMMERCIAL
        val act = sm.evaluateDetection(
            DetectionTickInput(20_000L, 16, 57, introScore = 0.379f, "intro.wav", outroScore = 0.15f, "outro.wav", 0),
            defaultCfg,
        )
        assertTrue(act is SwitchAction.SwitchToMode && act.newMode == PlaybackMode.COMMERCIAL)

        // At 02:01 (night), 39% intro peak must NOT trigger
        val nightSm = SwitchStateMachine()
        val nightAct = nightSm.evaluateDetection(
            DetectionTickInput(20_000L, 2, 1, introScore = 0.39f, "intro.wav", outroScore = 0.10f, "outro.wav", 0),
            defaultCfg,
        )
        assertEquals(SwitchAction.None, nightAct)
    }

    @Test
    fun `outro cross-bleed does not trigger false intro during daytime window`() {
        val sm = SwitchStateMachine()
        val act = sm.evaluateDetection(
            DetectionTickInput(20_000L, 16, 59, introScore = 0.386f, "intro.wav", outroScore = 0.445f, "outro.wav", 0),
            defaultCfg,
        )
        assertEquals(SwitchAction.None, act)
    }

    @Test
    fun `outro within 5 seconds after intro switch is ignored by cooldown`() {
        val sm = SwitchStateMachine()
        sm.commitModeSwitch(PlaybackMode.COMMERCIAL, nowMs = 100_000L)

        // 2 seconds later (matches user's 08:57:54 -> 08:57:56 screenshot)
        val act = sm.evaluateDetection(
            DetectionTickInput(102_000L, 8, 57, introScore = 0.10f, "", outroScore = 0.65f, "outro.wav", 0),
            defaultCfg,
        )
        assertEquals(SwitchAction.None, act)
    }

    @Test
    fun `full two-block hourly break with news skip stays on Spotify until Outro 2`() {
        val sm = SwitchStateMachine()
        // 09:57:30 Intro 1
        val a1 = sm.evaluateDetection(DetectionTickInput(60_000L, 9, 57, 0.51f, "intro.wav", 0.10f, "", 0), defaultCfg)
        assertTrue(a1 is SwitchAction.SwitchToMode && a1.newMode == PlaybackMode.COMMERCIAL)
        sm.commitModeSwitch(PlaybackMode.COMMERCIAL, 60_000L)

        // 10:00:06 Outro 1 (in :58-:02 news window) -> stays on Spotify, enters NEWS_TRAFFIC
        val a2 = sm.evaluateDetection(DetectionTickInput(216_000L, 10, 0, 0.10f, "", 0.60f, "outro.wav", 0), defaultCfg)
        assertTrue(a2 is SwitchAction.UpdateNewsStage && a2.stage == NewsStage.NEWS_TRAFFIC)
        assertEquals(PlaybackMode.COMMERCIAL, sm.playbackMode)

        // 10:03:48 Intro 2 -> enters SECOND_BLOCK and resets phase timer
        val a3 = sm.evaluateDetection(DetectionTickInput(438_000L, 10, 3, 0.62f, "intro.wav", 0.10f, "", 0), defaultCfg)
        assertTrue(a3 is SwitchAction.UpdateNewsStage && a3.stage == NewsStage.SECOND_BLOCK)

        // 10:08:42 Outro 2 -> returns to RADIO
        val a4 = sm.evaluateDetection(DetectionTickInput(732_000L, 10, 8, 0.10f, "", 0.82f, "outro.wav", 0), defaultCfg)
        assertTrue(a4 is SwitchAction.SwitchToMode && a4.newMode == PlaybackMode.RADIO)
    }

    @Test
    fun `skip news disabled returns to Radio immediately on Outro 1`() {
        val cfg = defaultCfg.copy(skipNewsAndTraffic = false)
        val sm = SwitchStateMachine()
        sm.commitModeSwitch(PlaybackMode.COMMERCIAL, 60_000L)

        val act = sm.evaluateDetection(DetectionTickInput(216_000L, 10, 0, 0.10f, "", 0.60f, "outro.wav", 0), cfg)
        assertTrue(act is SwitchAction.SwitchToMode && act.newMode == PlaybackMode.RADIO)
    }

    @Test
    fun `missed Intro 2 is confirmed by spot-pauses after news`() {
        val sm = SwitchStateMachine()
        sm.commitModeSwitch(PlaybackMode.COMMERCIAL, 60_000L)
        sm.evaluateOutro(216_000L, 0, 0.60f, "outro.wav", 0L, defaultCfg, isSimulation = false)
        assertEquals(NewsStage.NEWS_TRAFFIC, sm.newsStage)

        // 120s after Outro 1 with 8 spot-pauses/min -> confirms SECOND_BLOCK
        val act = sm.evaluateDetection(DetectionTickInput(336_000L, 10, 2, 0.10f, "", 0.10f, "", spotPauses60s = 8), defaultCfg)
        assertTrue(act is SwitchAction.UpdateNewsStage && act.stage == NewsStage.SECOND_BLOCK)
    }

    @Test
    fun `fail-safe timer resets when Block 2 starts and triggers after 8 min in Block 2`() {
        val sm = SwitchStateMachine()
        sm.commitModeSwitch(PlaybackMode.COMMERCIAL, 100_000L)
        sm.evaluateOutro(280_000L, 0, 0.65f, "outro.wav", 0L, defaultCfg, isSimulation = false)
        // Intro 2 at t=460s (6 min after start)
        sm.evaluateDetection(DetectionTickInput(460_000L, 10, 3, 0.60f, "intro.wav", 0.10f, "", 0), defaultCfg)
        assertEquals(NewsStage.SECOND_BLOCK, sm.newsStage)

        // At t=700s (10 min total, but only 4 min into Block 2) -> must NOT trip 8m fail-safe!
        assertEquals(SwitchAction.None, sm.evaluateSafetyNet(700_000L, 8.0f))

        // At t=940s (8 min into Block 2) -> MUST trip fail-safe back to RADIO!
        val trip = sm.evaluateSafetyNet(940_000L, 8.0f)
        assertTrue(trip is SwitchAction.SwitchToMode && trip.newMode == PlaybackMode.RADIO && trip.eventType == "safety")
    }

    @Test
    fun `5-minute news safety net returns to Radio if no Block 2 follows Outro 1`() {
        val sm = SwitchStateMachine()
        sm.commitModeSwitch(PlaybackMode.COMMERCIAL, 100_000L)
        sm.evaluateOutro(280_000L, 0, 0.65f, "outro.wav", 0L, defaultCfg, isSimulation = false)

        assertEquals(SwitchAction.None, sm.evaluateSafetyNet(500_000L, 8.0f))
        val trip = sm.evaluateSafetyNet(580_000L, 8.0f)
        assertTrue(trip is SwitchAction.SwitchToMode && trip.newMode == PlaybackMode.RADIO && trip.eventType == "safety")
    }

    @Test
    fun `manual switch to Spotify mid-commercial still returns automatically on Outro`() {
        val sm = SwitchStateMachine()
        sm.commitModeSwitch(PlaybackMode.MANUAL_MUSIC, 100_000L)

        // Outro at :07 (outside :58-:02 news window) -> returns straight to RADIO
        val act = sm.evaluateDetection(DetectionTickInput(160_000L, 10, 7, 0.10f, "", 0.72f, "outro.wav", 0), defaultCfg)
        assertTrue(act is SwitchAction.SwitchToMode && act.newMode == PlaybackMode.RADIO)
    }

    @Test
    fun `second block intro tail scoring 53 percent as outro 1s later is ignored`() {
        val sm = SwitchStateMachine()
        // 08:58:02 Block 1 Intro (42%)
        sm.commitModeSwitch(PlaybackMode.COMMERCIAL, 100_000L)

        // 08:59:54 Outro 1/2 (52%) -> NEWS_TRAFFIC
        val o1 = sm.evaluateDetection(DetectionTickInput(212_000L, 8, 59, 0.10f, "", 0.52f, "outro.wav", 0), defaultCfg)
        assertTrue(o1 is SwitchAction.UpdateNewsStage && o1.stage == NewsStage.NEWS_TRAFFIC)

        // 09:02:09 Block 2 Intro (44%) -> SECOND_BLOCK
        val i2 = sm.evaluateDetection(DetectionTickInput(347_000L, 9, 2, 0.44f, "intro.wav (kern)", 0.15f, "outro.wav", 0), defaultCfg)
        assertTrue(i2 is SwitchAction.UpdateNewsStage && i2.stage == NewsStage.SECOND_BLOCK)

        // 09:02:10 (1s later!) Tail of Intro 2 scores 53% on outro.wav -> MUST BE IGNORED!
        val falseOutro = sm.evaluateDetection(DetectionTickInput(348_000L, 9, 2, 0.02f, "", 0.532f, "outro.wav", 0), defaultCfg)
        assertEquals(SwitchAction.None, falseOutro)
        assertEquals(PlaybackMode.COMMERCIAL, sm.playbackMode)

        // 09:05:30 (201s later) Real Outro 2/2 (68%) -> returns to RADIO!
        val realOutro = sm.evaluateDetection(DetectionTickInput(548_000L, 9, 5, 0.05f, "", 0.68f, "outro.wav", 0), defaultCfg)
        assertTrue(realOutro is SwitchAction.SwitchToMode && realOutro.newMode == PlaybackMode.RADIO)
    }

    @Test
    fun `joining at 12_02 Block 2 intro ignores outro-front false intro at 12_06 and returns on 47 percent outro`() {
        val sm = SwitchStateMachine()
        // 12:02:20 Intro of Block 2 (minuteOfHour = 2 -> already after news!)
        sm.commitModeSwitch(PlaybackMode.COMMERCIAL, nowMs = 100_000L, minuteOfHour = 2)
        assertEquals(NewsStage.SECOND_BLOCK, sm.newsStage)

        // 12:06:03 (223s later) Front of real Outro scores 38% on intro -> MUST NOT trigger Block 2 fallback!
        val frontTick = sm.evaluateDetection(
            DetectionTickInput(323_000L, 12, 6, introScore = 0.38f, "intro.wav", outroScore = 0.25f, "outro.wav", 0),
            defaultCfg,
        )
        assertEquals(SwitchAction.None, frontTick)

        // 12:06:04 (1s later) Real Outro peaks at 47% (>= 44% default) -> returns straight to RADIO!
        val outroTick = sm.evaluateDetection(
            DetectionTickInput(324_000L, 12, 6, introScore = 0.05f, "", outroScore = 0.47f, "outro.wav", 0),
            defaultCfg,
        )
        assertTrue(outroTick is SwitchAction.SwitchToMode && outroTick.newMode == PlaybackMode.RADIO)
    }

    @Test
    fun `manual or suggested switch to Spotify mid-Block 2 at 12_04 returns on first outro`() {
        val sm = SwitchStateMachine()
        // User taps Spotify manually (or suggestion banner) at 12:04
        sm.commitModeSwitch(PlaybackMode.MANUAL_MUSIC, nowMs = 100_000L, minuteOfHour = 4, isMidBreakStart = true)
        assertEquals(NewsStage.SECOND_BLOCK, sm.newsStage)

        // Even 180s later, outro front scoring 39% intro must NOT trigger Block 2 fallback
        assertEquals(
            SwitchAction.None,
            sm.evaluateDetection(DetectionTickInput(280_000L, 12, 7, 0.39f, "intro.wav", 0.20f, "", 0), defaultCfg),
        )
        // 12:07:01 Real Outro peaks at 46% -> returns straight to RADIO!
        val ret = sm.evaluateDetection(DetectionTickInput(281_000L, 12, 7, 0.05f, "", 0.46f, "outro.wav", 0), defaultCfg)
        assertTrue(ret is SwitchAction.SwitchToMode && ret.newMode == PlaybackMode.RADIO)
    }

    @Test
    fun `commercial start suggestion only triggers daytime in hourly break window`() {
        // Daytime with skipNews ON -> :57..:07
        assertTrue(SwitchStateMachine.shouldSuggestCommercialSwitch(12, 58, skipNewsAndTraffic = true))
        assertTrue(SwitchStateMachine.shouldSuggestCommercialSwitch(12, 1, skipNewsAndTraffic = true))
        assertTrue(SwitchStateMachine.shouldSuggestCommercialSwitch(12, 4, skipNewsAndTraffic = true))
        assertEquals(false, SwitchStateMachine.shouldSuggestCommercialSwitch(12, 30, skipNewsAndTraffic = true))
        // Daytime with skipNews OFF -> :57..:00 and :03..:07 (not :01..:02 news)
        assertEquals(false, SwitchStateMachine.shouldSuggestCommercialSwitch(12, 1, skipNewsAndTraffic = false))
        assertTrue(SwitchStateMachine.shouldSuggestCommercialSwitch(12, 4, skipNewsAndTraffic = false))
        // Night (00:00-05:59) -> NEVER suggest
        assertEquals(false, SwitchStateMachine.shouldSuggestCommercialSwitch(2, 59, skipNewsAndTraffic = true))
        assertEquals(false, SwitchStateMachine.shouldSuggestCommercialSwitch(3, 4, skipNewsAndTraffic = true))
    }

    @Test
    fun `early Outro 1 at minute 57 stays on Spotify for news skip`() {
        val sm = SwitchStateMachine()
        sm.commitModeSwitch(PlaybackMode.COMMERCIAL, nowMs = 100_000L, minuteOfHour = 55)
        // Outro 1 at 16:57:45 -> inside :57-:02 news window -> stays on Spotify (NEWS_TRAFFIC)
        val o1 = sm.evaluateDetection(DetectionTickInput(265_000L, 16, 57, 0.05f, "", 0.65f, "outro.wav", 0), defaultCfg)
        assertTrue(o1 is SwitchAction.UpdateNewsStage && o1.stage == NewsStage.NEWS_TRAFFIC)
        assertEquals(PlaybackMode.COMMERCIAL, sm.playbackMode)
    }

    @Test
    fun `outro 2 whose front scores 47 percent on intro mid-Block 2 still returns to Radio`() {
        val sm = SwitchStateMachine()
        // Exact 2026-12-23 09:00 sequence: Block 2 started at 09:04:35
        sm.commitModeSwitch(PlaybackMode.COMMERCIAL, nowMs = 100_000L, minuteOfHour = 4)
        assertEquals(NewsStage.SECOND_BLOCK, sm.newsStage)

        // 09:05:59 (84s later): front of real Outro 2 scores 47.0% on intro -> must NOT block Outro 2!
        assertEquals(
            SwitchAction.None,
            sm.evaluateDetection(DetectionTickInput(184_000L, 9, 5, 0.47f, "intro.wav", 0.0f, "", 0), defaultCfg),
        )
        // 09:06:00 (1s later): real Outro 2 peaks at 60.5% -> MUST return straight to RADIO!
        val ret = sm.evaluateDetection(DetectionTickInput(185_000L, 9, 6, 0.037f, "", 0.605f, "outro.wav", 0), defaultCfg)
        assertTrue(ret is SwitchAction.SwitchToMode && ret.newMode == PlaybackMode.RADIO)
    }

    @Test
    fun `update checker semver comparison works for v-prefixed and multi-digit versions`() {
        assertTrue(nl.top2000.radio2skipper.net.UpdateChecker.isNewerVersion("1.6.0", "v1.6.1"))
        assertTrue(nl.top2000.radio2skipper.net.UpdateChecker.isNewerVersion("1.6.0", "v1.10.0"))
        assertTrue(nl.top2000.radio2skipper.net.UpdateChecker.isNewerVersion("1.6.0", "2.0.0"))
        assertEquals(false, nl.top2000.radio2skipper.net.UpdateChecker.isNewerVersion("1.6.0", "v1.6.0"))
        assertEquals(false, nl.top2000.radio2skipper.net.UpdateChecker.isNewerVersion("1.6.0", "v1.5.4"))
    }

    @Test
    fun `late 14_00 break starting at 14_00_42 skips news when Outro 1 arrives at 14_04_22`() {
        val sm = SwitchStateMachine()
        // 14:00:42 Block 1 Intro (minute = 0)
        sm.commitModeSwitch(PlaybackMode.COMMERCIAL, nowMs = 100_000L, minuteOfHour = 0)
        assertEquals(NewsStage.NONE, sm.newsStage)

        // 14:04:20 (218s later) Front of Outro 1 scores 39.3% on intro -> MUST NOT trigger Block 2 fallback
        assertEquals(
            SwitchAction.None,
            sm.evaluateDetection(DetectionTickInput(318_000L, 14, 4, 0.393f, "intro.wav", 0.084f, "", 0), defaultCfg),
        )

        // 14:04:22 (220s < 330s) Outro 1 peaks at 83% -> recognized as Outro 1/2 -> skips late news!
        val o1 = sm.evaluateDetection(DetectionTickInput(320_000L, 14, 4, 0.0f, "", 0.831f, "outro.wav", 0), defaultCfg)
        assertTrue(o1 is SwitchAction.UpdateNewsStage && o1.stage == NewsStage.NEWS_TRAFFIC)

        // 14:07:05 Intro 2 -> SECOND_BLOCK
        val i2 = sm.evaluateDetection(DetectionTickInput(483_000L, 14, 7, 0.485f, "intro.wav", 0.01f, "", 0), defaultCfg)
        assertTrue(i2 is SwitchAction.UpdateNewsStage && i2.stage == NewsStage.SECOND_BLOCK)

        // 14:07:06 Tail of Intro 2 (50.1% outro) -> IGNORED!
        assertEquals(
            SwitchAction.None,
            sm.evaluateDetection(DetectionTickInput(484_000L, 14, 7, 0.035f, "", 0.501f, "outro.wav", 0), defaultCfg),
        )

        // 14:09:12 Real Outro 2 (83.2%) -> returns to RADIO!
        val o2 = sm.evaluateDetection(DetectionTickInput(610_000L, 14, 9, 0.0f, "", 0.832f, "outro.wav", 0), defaultCfg)
        assertTrue(o2 is SwitchAction.SwitchToMode && o2.newMode == PlaybackMode.RADIO)
    }

    @Test
    fun `outro at minute 04 after 7 minutes on Spotify returns to Radio immediately`() {
        val sm = SwitchStateMachine()
        // Started at 13:57:00, missed Outro 1 & Intro 2, now 14:04:05 (425s >= 330s elapsed)
        sm.commitModeSwitch(PlaybackMode.COMMERCIAL, nowMs = 100_000L, minuteOfHour = 57)
        val ret = sm.evaluateDetection(DetectionTickInput(525_000L, 14, 4, 0.0f, "", 0.78f, "outro.wav", 0), defaultCfg)
        assertTrue(ret is SwitchAction.SwitchToMode && ret.newMode == PlaybackMode.RADIO)
    }

    @Test
    fun confirmedWaveformScoresIgnoreTheTimeOfDayThreshold() {
        // 42% halverwege het uur: het klankpatroon eist dan 50%, een bevestigde golfvorm-treffer niet.
        val input = DetectionTickInput(
            nowMs = 1_000_000L, hourOfDay = 14, minuteOfHour = 30,
            introScore = 0.42f, introName = "intro.wav", outroScore = 0f, outroName = "", spotPauses60s = 0,
        )
        assertEquals(SwitchAction.None, SwitchStateMachine().evaluateDetection(input, SwitchPolicyConfig()))
        val confirmed = SwitchPolicyConfig(introThreshold = 0.35f, outroThreshold = 0.35f, scoresAreConfirmed = true)
        val action = SwitchStateMachine().evaluateDetection(input, confirmed)
        assertTrue(action is SwitchAction.SwitchToMode && action.newMode == PlaybackMode.COMMERCIAL)
    }

    @Test
    fun `top2000 currentHourSlot always converts overseas timezone to Europe Amsterdam`() {
        // 2026-12-26 13:15 in America/New_York (UTC-5) == 2026-12-26 19:15 in Europe/Amsterdam (UTC+1)
        val nyCal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("America/New_York")).apply {
            set(2026, java.util.Calendar.DECEMBER, 26, 13, 15, 0)
        }
        val slot = nl.top2000.radio2skipper.data.Top2000Edition2026Repository.currentHourSlot(nyCal)
        assertEquals(26, slot.dayOfMonth)
        assertEquals(19, slot.hourOfDay)
        assertTrue(slot.isLiveEditionNow)
    }
}
