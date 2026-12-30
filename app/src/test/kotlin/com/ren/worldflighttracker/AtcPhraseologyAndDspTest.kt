package com.ren.worldflighttracker

import com.ren.worldflighttracker.audio.VhfRadioDsp
import com.ren.worldflighttracker.domain.atc.AtcPhraseologyEngine
import com.ren.worldflighttracker.domain.model.AtcSpeakerRole
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.MetarWeather
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AtcPhraseologyAndDspTest {

    @Test
    fun formatRadioCallsign_convertsAirlinePrefixesAndAviationPhonetics() {
        assertEquals("All Nippon One Zero Six", AtcPhraseologyEngine.formatRadioCallsign("ANA106"))
        assertEquals("Japan Air Four Niner Five", AtcPhraseologyEngine.formatRadioCallsign("JAL495"))
        assertEquals("Speedbird Seven", AtcPhraseologyEngine.formatRadioCallsign("BAW7"))
        assertEquals("Zipair Four Six", AtcPhraseologyEngine.formatRadioCallsign("TZP46"))
    }

    @Test
    fun resolveFacilityContext_distinguishesLiveAtcCoveredVsRadioActRestrictedAirspace() {
        val hanedaApproachFlight = FlightState(
            icao24 = "851936",
            callsign = "JAL512",
            originCountry = "Japan",
            latitude = 35.48,
            longitude = 139.82,
            altitudeFeet = 6500,
            groundSpeedKnots = 230,
            headingDeg = 335f,
            verticalRateFpm = -1100,
            onGround = false
        )
        val hanedaCtx = AtcPhraseologyEngine.resolveFacilityContext(hanedaApproachFlight)
        assertEquals("RJTT", hanedaCtx.airport.icao)
        assertFalse("Japan airspace must mark LiveATC unavailable", hanedaCtx.isLiveAtcAvailable)
        assertTrue(
            "Must explain Japanese Radio Act restriction",
            hanedaCtx.restrictionNoticeJa.orEmpty().contains("電波法")
        )

        val jfkApproachFlight = FlightState(
            icao24 = "a12345",
            callsign = "DAL402",
            originCountry = "United States",
            latitude = 40.62,
            longitude = -73.75,
            altitudeFeet = 3200,
            groundSpeedKnots = 180,
            headingDeg = 42f,
            verticalRateFpm = -850,
            onGround = false
        )
        val jfkCtx = AtcPhraseologyEngine.resolveFacilityContext(jfkApproachFlight)
        assertEquals("KJFK", jfkCtx.airport.icao)
        assertTrue("US JFK airspace must mark LiveATC available", jfkCtx.isLiveAtcAvailable)
        assertNotNull(jfkCtx.liveAtcUrl)
    }

    @Test
    fun generateDialogue_incorporatesLiveFlightTelemetryMetarAndBilingualSubtitles() {
        val flight = FlightState(
            icao24 = "851936",
            callsign = "ANA106",
            originCountry = "Japan",
            latitude = 35.49,
            longitude = 139.80,
            altitudeFeet = 8200,
            groundSpeedKnots = 240,
            headingDeg = 340f,
            verticalRateFpm = -1200,
            onGround = false
        )
        val facility = AtcPhraseologyEngine.resolveFacilityContext(flight)
        val metar = MetarWeather(
            icao = "RJTT",
            windDirDeg = 320,
            windSpeedKt = 12,
            tempCelsius = 6,
            qnhHpa = 1007,
            rawMetar = "METAR RJTT 260500Z 32012KT Q1007"
        )

        val transmissions = AtcPhraseologyEngine.generateDialogue(
            selectedFlight = flight,
            facility = facility,
            metar = metar
        )
        assertTrue("Expected controller + pilot exchange", transmissions.size >= 2)
        assertEquals(AtcSpeakerRole.CONTROLLER, transmissions[0].speakerRole)
        assertEquals(AtcSpeakerRole.PILOT, transmissions[1].speakerRole)
        assertTrue(transmissions[0].englishText.contains("All Nippon One Zero Six"))
        assertTrue(transmissions[0].englishText.contains("One Zero Zero Seven"))
        assertTrue(transmissions[0].japaneseTranslation.isNotBlank())
    }

    @Test
    fun vhfRadioDsp_appliesBandpassStaticAndPttSquelchWithoutOverflow() {
        val sampleRate = 16000
        val inputSamples = ShortArray(sampleRate / 2) { idx ->
            (sin(2.0 * Math.PI * 1000.0 * idx / sampleRate) * 14000).toInt().toShort()
        }
        val processed = VhfRadioDsp.applyVhfRadioEffect(
            inputPcm16 = inputSamples,
            sampleRateHz = sampleRate,
            staticLevel = 0.02f,
            includePttSquelch = true
        )
        assertTrue("Output should include leading/trailing PTT squelch burst", processed.size > inputSamples.size)
        val nonZeroCount = processed.count { it.toInt() != 0 }
        assertTrue("Processed VHF buffer must contain audible signal", nonZeroCount > inputSamples.size / 2)
    }

    @Test
    fun rankAndSelectBestLiveAtcChannels_skipsSilentEmergencyFeedsAndPicksAircraftActiveSector() {
        val phnlChannels = listOf(
            com.ren.worldflighttracker.domain.model.LiveAtcChannelOption("hcf_ctr", "HCF Center (Mt. Kaala/119.9)", "phnl1_ctr", "https://www.liveatc.net/hlisten.php?mount=phnl1_ctr&icao=phnl", 0, true, 1, "119.900"),
            com.ren.worldflighttracker.domain.model.LiveAtcChannelOption("phnl_arff", "PHNL ARFF/Emergency", "phnl_arff", "https://www.liveatc.net/hlisten.php?mount=phnl_arff&icao=phnl", 1, true, 10, "121.100"),
            com.ren.worldflighttracker.domain.model.LiveAtcChannelOption("phnl_del_gnd", "PHNL Del/Gnd/Ramp", "phnl_del", "https://www.liveatc.net/hlisten.php?mount=phnl_del&icao=phnl", 2, true, 4, "121.900"),
            com.ren.worldflighttracker.domain.model.LiveAtcChannelOption("phnl_guard", "PHNL Emergency/Guard", "phnl_emerg", "https://www.liveatc.net/hlisten.php?mount=phnl_emerg&icao=phnl", 3, true, 0, "121.500"),
            com.ren.worldflighttracker.domain.model.LiveAtcChannelOption("phnl_twr", "PHNL Tower", "phnl_twr", "https://www.liveatc.net/hlisten.php?mount=phnl_twr&icao=phnl", 4, true, 12, "118.100"),
            com.ren.worldflighttracker.domain.model.LiveAtcChannelOption("hcf_app", "HCF Approach / Departure", "phnl_app", "https://www.liveatc.net/hlisten.php?mount=phnl_app&icao=phnl", 5, true, 8, "118.300")
        )

        val forGround = AtcPhraseologyEngine.rankAndSelectBestLiveAtcChannels(phnlChannels, "GROUND")
        assertEquals("phnl_del_gnd", forGround.first { it.isRecommended }.id)

        val forTower = AtcPhraseologyEngine.rankAndSelectBestLiveAtcChannels(phnlChannels, "TOWER")
        assertEquals("phnl_twr", forTower.first { it.isRecommended }.id)

        val forApproach = AtcPhraseologyEngine.rankAndSelectBestLiveAtcChannels(phnlChannels, "APPROACH")
        assertEquals("hcf_app", forApproach.first { it.isRecommended }.id)

        val forCenter = AtcPhraseologyEngine.rankAndSelectBestLiveAtcChannels(phnlChannels, "CENTER")
        assertEquals("hcf_ctr", forCenter.first { it.isRecommended }.id)

        // Exact CKS5545 screenshot scenario: FL410 (41,000 ft) cruising over Monterey/Gilroy (36.85°N, -121.65°W)
        // must bind to major Bay Area LiveATC hub (KSJC) rather than small regional Monterey (KMRY)!
        val cks5545Cruise = FlightState(
            icao24 = "a97e11",
            callsign = "CKS5545",
            originCountry = "United States",
            latitude = 36.85,
            longitude = -121.65,
            altitudeFeet = 41000,
            groundSpeedKnots = 561,
            headingDeg = 71f,
            verticalRateFpm = 0,
            onGround = false
        )
        val cruiseCtx = AtcPhraseologyEngine.resolveFacilityContext(cks5545Cruise)
        assertTrue(
            "FL410 cruise over Monterey should resolve to a major tier>=3 LiveATC hub (got ${cruiseCtx.airport.icao}, tier=${cruiseCtx.airport.tier})",
            cruiseCtx.airport.tier >= 3 && cruiseCtx.isLiveAtcAvailable
        )

        // Exact KAL2104 screenshot scenario: descending at 11,025 ft into Seoul Gimpo (RKSS, 27 NM ahead)
        // while 30 NM from Wonju Air Base (RKNW) -> MUST bind to destination RKSS (Seoul Approach), NOT RKNW!
        val rkss = com.ren.worldflighttracker.data.WorldAirportCatalog.findByIcao("RKSS")!!
        val kal2104Approach = FlightState(
            icao24 = "71c104",
            callsign = "KAL2104",
            originCountry = "South Korea",
            latitude = 37.30,
            longitude = 127.25,
            altitudeFeet = 11025,
            groundSpeedKnots = 248,
            headingDeg = 304f,
            verticalRateFpm = -672,
            onGround = false,
            originAirportIcao = "RJTT",
            destinationAirportIcao = "RKSS"
        )
        val kal2104Ctx = AtcPhraseologyEngine.resolveFacilityContext(
            flight = kal2104Approach,
            destinationAirport = rkss
        )
        assertEquals("Approaching flight within 65 NM of destination RKSS must bind to RKSS, never RKNW!", "RKSS", kal2104Ctx.airport.icao)
        assertFalse("South Korean airspace RKSS must mark LiveATC unavailable with legal notice", kal2104Ctx.isLiveAtcAvailable)
        assertTrue(kal2104Ctx.restrictionNoticeJa.orEmpty().contains("韓国空域"))
    }

    @Test
    fun vhfVoiceActivityDetectorAndAiTranscriber_segmentsSquelchSpeechAndMatchesSpeakingAircraftOnRadar() {
        val vad = com.ren.worldflighttracker.data.VhfVoiceActivityDetector(sampleRateHz = 16000)
        val quietFrame = ShortArray(1600) { 25 } // 100 ms low background hiss
        val voiceFrame = ShortArray(1600) { idx -> (sin(idx * 0.25) * 4200).toInt().toShort() } // 100 ms VHF speech

        // 400 ms quiet squelch -> 1,100 ms speech burst -> 800 ms post-speech squelch
        repeat(4) {
            val (_, out) = vad.processFrame(quietFrame)
            assertEquals(null, out)
        }
        repeat(11) {
            val (_, out) = vad.processFrame(voiceFrame)
            assertEquals(null, out)
        }
        var emittedUtterance: ShortArray? = null
        repeat(8) {
            val (_, out) = vad.processFrame(quietFrame)
            if (out != null) emittedUtterance = out
        }
        assertNotNull("Expected complete speech utterance once post-speech squelch closed", emittedUtterance)
        val wav = com.ren.worldflighttracker.data.VhfVoiceActivityDetector.encodePcm16MonoToWav(emittedUtterance!!, 16000)
        assertEquals("RIFF", String(wav.copyOfRange(0, 4), Charsets.US_ASCII))
        assertEquals("WAVE", String(wav.copyOfRange(8, 12), Charsets.US_ASCII))

        // Verify radar callsign matching ("Southwest two four one one..." -> SWA2411 / icao24 "a82411")
        val transcriber = com.ren.worldflighttracker.data.LiveAtcAiTranscriber()
        val candidates = listOf(
            com.ren.worldflighttracker.data.LiveAtcAiTranscriber.NearbyCandidate(
                icao24 = "a82411",
                callsignCode = "SWA2411",
                spokenEnglish = "Southwest Two Four One One",
                digitsOnly = "2411"
            ),
            com.ren.worldflighttracker.data.LiveAtcAiTranscriber.NearbyCandidate(
                icao24 = "a12345",
                callsignCode = "DAL402",
                spokenEnglish = "Delta Four Zero Two",
                digitsOnly = "402"
            )
        )
        val parsed = transcriber.parseStructuredTransmissionsJson(
            rawJson = """
                {"transmissions":[
                  {"role":"CONTROLLER","callsign":"","english":"Southwest two four one one, Dallas Tower, Runway 31 Left, cleared for takeoff.","translation":"サウスウエスト2411便、ダラス・タワー、滑走路31L 離陸支障なし。"}
                ]}
            """.trimIndent(),
            targetLanguage = com.ren.worldflighttracker.domain.model.AiTargetLanguage.JA,
            channelTitle = "KDAL Tower #1",
            candidates = candidates
        )
        assertEquals(1, parsed.size)
        assertEquals("SWA2411", parsed[0].matchedCallsign)
        assertEquals("a82411", parsed[0].matchedIcao24)
        assertTrue(parsed[0].translatedText.contains("サウスウエスト2411"))

        // Verify dynamic Gemini Flash model ranking skips retired 2.0-flash / TTS / image models
        // and prioritizes high-RPM/500-RPD low-latency Flash-Lite first for real-time ATC streaming!
        val rankedModels = com.ren.worldflighttracker.data.LiveAtcAiTranscriber.rankDiscoveredGeminiFlashModels(
            listOf(
                "gemini-2.0-flash",
                "gemini-3.5-flash-lite",
                "gemini-3.8-flash-preview-tts",
                "gemini-3.6-flash",
                "gemini-3.8-flash",
                "gemini-flash-latest"
            )
        )
        assertEquals("gemini-3.5-flash-lite", rankedModels.first())
        assertTrue("Standard 3.8-flash should remain as fallback", "gemini-3.8-flash" in rankedModels)
        assertFalse("Retired gemini-2.0-flash must be excluded", "gemini-2.0-flash" in rankedModels)
        assertFalse("TTS-only model must be excluded", "gemini-3.8-flash-preview-tts" in rankedModels)
    }

    @Test
    fun vhfVoiceActivityDetector_capturesQuietNightVolumeShortUtterancesAndNormalizesAutoGain() {
        val vad = com.ren.worldflighttracker.data.VhfVoiceActivityDetector(sampleRateHz = 16000)
        // Simulate 10-15% night-time laptop speaker volume: quiet squelch (amplitude 4) + quiet 0.5s pilot readback
        // where initial syllable hits amplitude 120 (RMS ~85) and trailing syllables dip to amplitude 75 (RMS ~53)!
        val nightSilence = ShortArray(1600) { 4 }
        val quietOpeningSyllable = ShortArray(1600) { idx -> (sin(idx * 0.22) * 120).toInt().toShort() }
        val quietTrailingSyllable = ShortArray(1600) { idx -> (sin(idx * 0.22) * 75).toInt().toShort() }

        repeat(3) {
            val (_, out) = vad.processFrame(nightSilence)
            assertEquals(null, out)
        }
        // Only 4 frames (400 ms) of quiet speech: 1 opening syllable + 3 softer trailing syllables
        vad.processFrame(quietOpeningSyllable)
        repeat(3) {
            vad.processFrame(quietTrailingSyllable)
        }
        var emitted: ShortArray? = null
        repeat(6) {
            val (_, out) = vad.processFrame(nightSilence)
            if (out != null) emitted = out
        }
        assertNotNull("Quiet night-volume short 0.4s readback must NOT be silently dropped!", emitted)

        // Inject a 1-sample VHF static pop (15,000) to verify p85 block-RMS AGC still boosts quiet speech (~100 -> >5,000)!
        val rawClip = emitted!!.copyOf()
        rawClip[10] = 15000
        val normalized = com.ren.worldflighttracker.data.VhfVoiceActivityDetector.normalizePcm16AutoGain(rawClip, 16000)
        val speechPeakAfterAgc = normalized.drop(4800).take(6400).maxOf { kotlin.math.abs(it.toInt()) }
        assertTrue(
            "Auto-Gain must amplify quiet night speech well above 3,000 PCM peak (got $speechPeakAfterAgc)",
            speechPeakAfterAgc > 3000
        )

        // Verify resilient JSON parser handles root JsonArray, prose-wrapped JSON, and alternate field names
        val transcriber = com.ren.worldflighttracker.data.LiveAtcAiTranscriber()
        val arrayParsed = transcriber.parseStructuredTransmissionsJson(
            rawJson = """
                Here is the transcription:
                [{"speaker":"PILOT","callsign":"SWA4967","transcript":"Roger, holding short 12R, Southwest 4967.","japanese":"了解、滑走路12R手前で待機、サウスウエスト4967便。"}]
            """.trimIndent(),
            targetLanguage = com.ren.worldflighttracker.domain.model.AiTargetLanguage.JA,
            channelTitle = "KSAT Tower",
            candidates = emptyList()
        )
        assertEquals(1, arrayParsed.size)
        assertEquals(AtcSpeakerRole.PILOT, arrayParsed[0].speakerRole)
        assertEquals("SWA4967", arrayParsed[0].matchedCallsign)
        assertTrue(arrayParsed[0].translatedText.contains("サウスウエスト4967"))
    }

    @Test
    fun vhfVoiceActivityDetectorAndGeminiPayload_slicesBusyNonStopChatterAdaptsToHissAndSetsMinimalThinking() {
        val vad = com.ren.worldflighttracker.data.VhfVoiceActivityDetector(sampleRateHz = 16000)

        // 1. Open-squelch background VHF static hiss (RMS ~ 106) must NOT trap detector in permanent capture!
        val vhfCarrierHiss = ShortArray(1600) { idx -> (sin(idx * 0.63) * 150).toInt().toShort() }
        val loudControllerVoice = ShortArray(1600) { idx -> (sin(idx * 0.25) * 950).toInt().toShort() }

        repeat(8) {
            val (_, out) = vad.processFrame(vhfCarrierHiss)
            assertEquals("Steady VHF carrier hiss must adapt floor and not trigger speech", null, out)
        }
        // 2.2 seconds (22 frames) of speech -> just 2 frames (200 ms) of PTT micro-pause back to carrier hiss!
        repeat(22) {
            vad.processFrame(loudControllerVoice)
        }
        var splitOnMicroPause: ShortArray? = null
        repeat(3) {
            val (_, out) = vad.processFrame(vhfCarrierHiss)
            if (out != null) splitOnMicroPause = out
        }
        assertNotNull(
            "Busy channel >=2.0s transmission must split cleanly on a 200ms PTT pause even over VHF carrier hiss!",
            splitOnMicroPause
        )

        // 2. Non-stop back-to-back chatter / ATIS (zero pauses for 5.2s) MUST auto-slice at 4.5s!
        var autoSlicedChunk: ShortArray? = null
        repeat(52) {
            val (_, out) = vad.processFrame(loudControllerVoice)
            if (out != null && autoSlicedChunk == null) {
                autoSlicedChunk = out
            }
        }
        assertNotNull("Continuous non-stop speech must auto-slice a 4.5s chunk without waiting for silence!", autoSlicedChunk)

        // 3. Gemini payload must explicitly disable/minimize thinking latency per generation!
        val payload25 = com.ren.worldflighttracker.data.LiveAtcAiTranscriber.buildGeminiGeneratePayload(
            prompt = "test",
            b64Audio = "AA==",
            modelId = "gemini-2.5-flash"
        )
        assertTrue("Gemini 2.5 Flash must set thinkingBudget:0 for ~1.5s response", payload25.contains("\"thinkingBudget\":0"))

        val payload3 = com.ren.worldflighttracker.data.LiveAtcAiTranscriber.buildGeminiGeneratePayload(
            prompt = "test",
            b64Audio = "AA==",
            modelId = "gemini-3-flash-preview"
        )
        assertTrue("Gemini 3 Flash must set thinkingLevel:MINIMAL for low latency", payload3.contains("\"thinkingLevel\":\"MINIMAL\""))

        // 4. Verify 16kHz -> 8kHz decimation (50% upload reduction) and micro-batch clip coalescing!
        val clip16k = ShortArray(16000 * 2) { 1200 } // 2.0s at 16 kHz
        val clip8k = com.ren.worldflighttracker.data.VhfVoiceActivityDetector.downsample16kTo8k(clip16k)
        assertEquals(8000 * 2, clip8k.size)

        val queue = ArrayDeque<ShortArray>()
        queue.addLast(ShortArray(8000 * 2) { 1000 }) // 2.0s
        queue.addLast(ShortArray(8000 * 3) { 2000 }) // 3.0s
        queue.addLast(ShortArray(8000 * 6) { 3000 }) // 6.0s (would exceed 9.0s cap, must remain in queue for next batch!)
        val coalesced = com.ren.worldflighttracker.data.VhfVoiceActivityDetector.popAndCoalesceClips(
            queue = queue,
            maxTotalSamples = 8000 * 9,
            gapSamples = 960
        )
        assertNotNull(coalesced)
        assertEquals("First 2 clips (2s + 3s <= 9s) should coalesce into batch #1", 2, coalesced!!.second)
        assertEquals("6s clip should remain queued for batch #2", 1, queue.size)
        assertEquals(8000 * 5 + 960, coalesced.first.size)
    }

    @Test
    fun worldAirportRunwayCatalog_loadsGlobalRunwayThresholdsAndExtractsSpokenAtcRunwayInstructions() {
        val klgaRunways = com.ren.worldflighttracker.data.WorldAirportCatalog.runwaysForAirport("KLGA")
        assertTrue("KLGA must contain Runway 04/22", klgaRunways.any { it.leIdent == "04" && it.heIdent == "22" })

        val kseaRunways = com.ren.worldflighttracker.data.WorldAirportCatalog.runwaysForAirport("KSEA")
        assertEquals("KSEA must contain all 3 parallel runways (16L, 16C, 16R)", 3, kseaRunways.size)

        val rjttRunways = com.ren.worldflighttracker.data.WorldAirportCatalog.runwaysForAirport("RJTT")
        assertEquals("Haneda RJTT must contain all 4 runways (16L/34R, 16R/34L, 04/22, 05/23)", 4, rjttRunways.size)

        // Extract spoken English & Japanese ATC runway clearances ("滑走路4に入れ", "Runway one six right", etc.)
        val extracted = com.ren.worldflighttracker.data.WorldAirportCatalog.extractMentionedRunwayIdents(
            listOf(
                "Delta 402, taxi to Runway 4 via Bravo, hold short of 13.",
                "滑走路4に入れ、離陸待機。",
                "Alaska 899, Seattle Tower, Runway one six right, cleared to land."
            )
        )
        assertTrue("Expected 04 in $extracted", "04" in extracted)
        assertTrue("Expected 13 in $extracted", "13" in extracted)
        assertTrue("Expected 16R in $extracted", "16R" in extracted)

        assertTrue(com.ren.worldflighttracker.data.WorldAirportCatalog.matchesHighlightedRunway("04", setOf("04")))
        assertTrue(com.ren.worldflighttracker.data.WorldAirportCatalog.matchesHighlightedRunway("04L", setOf("04")))
        assertFalse(
            "Specific 04L clearance must NOT highlight parallel 04R",
            com.ren.worldflighttracker.data.WorldAirportCatalog.matchesHighlightedRunway("04R", setOf("04L"))
        )
    }

    @Test
    fun liveAtcConversationThreader_isolatesRelatedAircraftDialogueIncludingPairedRepliesAndPhonetics() {
        // Newest-first realistic multi-aircraft Melbourne Tower log
        val mixedLog = listOf(
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "m7",
                timestampLabel = "10:28:47",
                speakerRole = AtcSpeakerRole.PILOT,
                matchedCallsign = "VOZ834",
                matchedIcao24 = "7c6b12",
                englishText = "Zero one four",
                translatedText = "ゼロ・ワン・フォー"
            ),
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "m6",
                timestampLabel = "10:28:46",
                speakerRole = AtcSpeakerRole.CONTROLLER,
                matchedCallsign = null,
                matchedIcao24 = null,
                englishText = "Good day, descend via STAR 9000, QNH 1018",
                translatedText = "こんにちは、STARに従い9000フィートへ降下、QNH 1018"
            ),
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "m5",
                timestampLabel = "10:28:43",
                speakerRole = AtcSpeakerRole.PILOT,
                matchedCallsign = "JST564",
                matchedIcao24 = "7c2f01",
                englishText = "Jetstar five sixty four, ready.",
                translatedText = "ジェットスター564便、準備完了です。"
            ),
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "m4",
                timestampLabel = "10:28:38",
                speakerRole = AtcSpeakerRole.CONTROLLER,
                matchedCallsign = null,
                matchedIcao24 = null,
                englishText = "Sixteen be another two minutes.",
                translatedText = "滑走路16はあと2分ほどかかります。"
            ),
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "m3",
                timestampLabel = "10:27:50",
                speakerRole = AtcSpeakerRole.CONTROLLER,
                matchedCallsign = null,
                matchedIcao24 = null,
                englishText = "564, taxi to holding point Runway 16.",
                translatedText = "564便、滑走路16待機位置へ地上走行せよ。"
            ),
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "m2",
                timestampLabel = "10:25:34",
                speakerRole = AtcSpeakerRole.PILOT,
                matchedCallsign = null,
                matchedIcao24 = null,
                englishText = "118 decimal 9, Whiskey Zulu.",
                translatedText = "118.9、ウィスキー・ズールー。"
            ),
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "m1",
                timestampLabel = "10:25:29",
                speakerRole = AtcSpeakerRole.CONTROLLER,
                matchedCallsign = null,
                matchedIcao24 = null,
                englishText = "Whiskey Zulu contact departure 118 decimal 9.",
                translatedText = "ウィスキー・ズールー、デパーチャー 118.9 にコンタクトしてください。"
            )
        )

        // 1) Clicking JST564 pilot card ("m5") extracts JST564 + abbreviated "564" ("m3") + 5s-adjacent controller reply ("m4"), excluding VOZ834 & Whiskey Zulu!
        val jstFilter = com.ren.worldflighttracker.data.LiveAtcConversationThreader.buildFilterForClickedEntry(mixedLog[2], mixedLog)
        val jstThread = com.ren.worldflighttracker.data.LiveAtcConversationThreader.filterConversation(mixedLog, jstFilter)
        assertEquals("JST564", jstThread.topicLabel)
        val jstIds = jstThread.entries.map { it.id }.toSet()
        assertTrue("Expected JST564 pilot card m5", "m5" in jstIds)
        assertTrue("Expected abbreviated '564' clearance m3", "m3" in jstIds)
        assertTrue("Expected paired 5s-adjacent controller turn m4", "m4" in jstIds)
        assertFalse("Must exclude VOZ834 m7", "m7" in jstIds)
        assertFalse("Must exclude Whiskey Zulu m1", "m1" in jstIds)

        // 2) Clicking unbadged controller turn ("m6" at 10:28:46) automatically links to 1s-later VOZ834 pilot reply ("m7" at 10:28:47)!
        val unbadgedCtrlFilter = com.ren.worldflighttracker.data.LiveAtcConversationThreader.buildFilterForClickedEntry(mixedLog[1], mixedLog)
        val vozThread = com.ren.worldflighttracker.data.LiveAtcConversationThreader.filterConversation(mixedLog, unbadgedCtrlFilter)
        assertEquals("VOZ834", vozThread.topicLabel)
        assertEquals(setOf("m7", "m6"), vozThread.entries.map { it.id }.toSet())

        // 3) Clicking NATO phonetic tail-number card ("Whiskey Zulu" m1) isolates both Whiskey Zulu turns (m1, m2)!
        val wzFilter = com.ren.worldflighttracker.data.LiveAtcConversationThreader.buildFilterForClickedEntry(mixedLog[6], mixedLog)
        val wzThread = com.ren.worldflighttracker.data.LiveAtcConversationThreader.filterConversation(mixedLog, wzFilter)
        assertEquals("Whiskey Zulu", wzThread.topicLabel)
        assertEquals(setOf("m1", "m2"), wzThread.entries.map { it.id }.toSet())

        // 4) Exact Sydney Approach (YSSY) screenshot scenario (Option A anti-intrusion verification):
        //    - 11:05:30 Controller: "Los Angelina twenty one ten, descent meeting three four zero." -> extracts "Los Angelina 2110"
        //    - 11:05:34 Pilot (4s later!): "Sydney approach, three four zero, have a look for the 841." -> MUST BE EXCLUDED
        //      (new initial facility call-in "Sydney approach..." + conflicting flight number "841", despite sharing "340"!)
        //    - 11:05:52 Pilot: "Descending three four zero, twenty one ten." -> MUST BE INCLUDED (matches flight number "2110"!)
        val sydneyLog = listOf(
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "s3",
                timestampLabel = "11:05:52",
                speakerRole = AtcSpeakerRole.PILOT,
                matchedCallsign = null,
                matchedIcao24 = null,
                englishText = "Descending three four zero, twenty one ten.",
                translatedText = "高度34,000フィートへ降下中、2110。"
            ),
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "s2",
                timestampLabel = "11:05:34",
                speakerRole = AtcSpeakerRole.PILOT,
                matchedCallsign = null,
                matchedIcao24 = null,
                englishText = "Sydney approach, three four zero, have a look for the 841.",
                translatedText = "シドニー・アプローチ、高度34,000フィート、841便を視認中。"
            ),
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "s1",
                timestampLabel = "11:05:30",
                speakerRole = AtcSpeakerRole.CONTROLLER,
                matchedCallsign = null,
                matchedIcao24 = null,
                englishText = "Los Angelina twenty one ten, descent meeting three four zero.",
                translatedText = "ロサンゼルス2110、高度34,000フィートへ降下してください。"
            )
        )
        val sydneyFilter = com.ren.worldflighttracker.data.LiveAtcConversationThreader.buildFilterForClickedEntry(
            clicked = sydneyLog[2],
            allEntriesNewestFirst = sydneyLog
        )
        val sydneyThread = com.ren.worldflighttracker.data.LiveAtcConversationThreader.filterConversation(sydneyLog, sydneyFilter)
        assertEquals("Los Angelina 2110", sydneyThread.topicLabel)
        assertEquals(
            "Intruding 'Sydney approach ... 841' must be excluded while true '2110' readback is included!",
            setOf("s1", "s3"),
            sydneyThread.entries.map { it.id }.toSet()
        )
    }

    @Test
    fun parseStructuredTransmissionsJson_handlesJsonNullPlaceholdersLeadingBracketTagsAndEscapedQuotes() = kotlinx.coroutines.test.runTest {
        val transcriber = com.ren.worldflighttracker.data.LiveAtcAiTranscriber()

        // 1) Header-only (<= 44 byte) WAV clip must short-circuit cleanly with emptyList() without network failure
        val emptyHeaderWav = com.ren.worldflighttracker.data.VhfVoiceActivityDetector.encodePcm16MonoToWav(ShortArray(0), 8000)
        assertEquals(44, emptyHeaderWav.size)
        val shortCircuitRes = transcriber.transcribeUtterance(
            wavBytes = emptyHeaderWav,
            provider = com.ren.worldflighttracker.domain.model.AiProvider.GEMINI,
            apiKey = "AIzaSyDummyTestKey",
            targetLanguage = com.ren.worldflighttracker.domain.model.AiTargetLanguage.JA,
            airport = null,
            channelTitle = "KJFK Tower",
            nearbyFlights = emptyList()
        )
        assertTrue(shortCircuitRes.isSuccess)
        assertTrue(shortCircuitRes.getOrThrow().isEmpty())

        // 2) String-aware balanced JSON extraction with leading "[static]", escaped quotes/brackets inside strings,
        //    trailing "// {end}", and literal JsonNull fields ("callsign": null, "translation": null, "role": null)
        val rawLlmOutput = """
            [static] Analysis result:
            {"transmissions":[
              {"role":null,"callsign":null,"english":"Cleared to land [RWY 04L], say \"winds\" check.","translation":null},
              {"role":"PILOT","callsign":"UNKNOWN","english":"Thank you.","translation":"ありがとう"},
              {"role":"CONTROLLER","callsign":"TOWER","english":"Hold short Runway 22R.","translation":"滑走路22R手前で待機。"}
            ]} // {end}
        """.trimIndent()

        val entries = transcriber.parseStructuredTransmissionsJson(
            rawJson = rawLlmOutput,
            targetLanguage = com.ren.worldflighttracker.domain.model.AiTargetLanguage.JA,
            channelTitle = "KJFK Tower",
            candidates = emptyList(),
            airportIcao = "KJFK"
        )
        // Item #2 ("Thank you.") is a silence hallucination and must be filtered out!
        assertEquals(2, entries.size)
        assertEquals("JsonNull callsign must become null, NEVER literal \"NULL\"!", null, entries[0].matchedCallsign)
        assertEquals(
            "JsonNull translation must fall back to englishText, NEVER literal \"null\"!",
            "Cleared to land [RWY 04L], say \"winds\" check.",
            entries[0].translatedText
        )
        assertEquals("KJFK", entries[0].airportIcao)
        assertEquals("Placeholder callsign 'TOWER' must be rejected to null", null, entries[1].matchedCallsign)
    }

    @Test
    fun callsignMatcher_matchesThreeLetterAirlinesOneDigitFlightsAndRejectsNovemberTelemetryFalsePositives() {
        val candidates = listOf(
            com.ren.worldflighttracker.data.LiveAtcAiTranscriber.NearbyCandidate(
                icao24 = "860010",
                callsignCode = "ANA10",
                spokenEnglish = AtcPhraseologyEngine.formatRadioCallsign("ANA10"),
                digitsOnly = "10"
            ),
            com.ren.worldflighttracker.data.LiveAtcAiTranscriber.NearbyCandidate(
                icao24 = "860106",
                callsignCode = "ANA106",
                spokenEnglish = AtcPhraseologyEngine.formatRadioCallsign("ANA106"),
                digitsOnly = "106"
            ),
            com.ren.worldflighttracker.data.LiveAtcAiTranscriber.NearbyCandidate(
                icao24 = "c00085",
                callsignCode = "ACA85",
                spokenEnglish = AtcPhraseologyEngine.formatRadioCallsign("ACA85"),
                digitsOnly = "85"
            ),
            com.ren.worldflighttracker.data.LiveAtcAiTranscriber.NearbyCandidate(
                icao24 = "484861",
                callsignCode = "KLM861",
                spokenEnglish = AtcPhraseologyEngine.formatRadioCallsign("KLM861"),
                digitsOnly = "861"
            ),
            com.ren.worldflighttracker.data.LiveAtcAiTranscriber.NearbyCandidate(
                icao24 = "400007",
                callsignCode = "BAW7",
                spokenEnglish = AtcPhraseologyEngine.formatRadioCallsign("BAW7"),
                digitsOnly = "7"
            ),
            com.ren.worldflighttracker.data.LiveAtcAiTranscriber.NearbyCandidate(
                icao24 = "a12755",
                callsignCode = "N182SP",
                spokenEnglish = AtcPhraseologyEngine.formatRadioCallsign("N182SP"),
                digitsOnly = "182"
            )
        )

        // 1) "ANA106" in text must match ANA106 ("860106"), NEVER prefix-collide with shorter "ANA10"!
        val anaSpoken = com.ren.worldflighttracker.data.LiveAtcAiTranscriber.resolveSpeakingRadarAircraft(
            englishText = "All Nippon one zero six, Tokyo Approach, descend 6,000.",
            modelCallsign = "",
            candidates = candidates
        )
        assertEquals("ANA106", anaSpoken?.callsignCode)

        val anaCode = com.ren.worldflighttracker.data.LiveAtcAiTranscriber.resolveSpeakingRadarAircraft(
            englishText = "Radar contact ANA106.",
            modelCallsign = "",
            candidates = candidates
        )
        assertEquals("ANA106", anaCode?.callsignCode)

        // 2) 3-letter spoken prefixes ("Air Canada", "KLM") and 1-digit flight ("Speedbird seven" -> BAW7)
        assertEquals(
            "ACA85",
            com.ren.worldflighttracker.data.LiveAtcAiTranscriber.resolveSpeakingRadarAircraft(
                "Air Canada eight five, wind 270 at 10.", "", candidates
            )?.callsignCode
        )
        assertEquals(
            "KLM861",
            com.ren.worldflighttracker.data.LiveAtcAiTranscriber.resolveSpeakingRadarAircraft(
                "KLM eight six one, climb Flight Level 350.", "", candidates
            )?.callsignCode
        )
        assertEquals(
            "BAW7",
            com.ren.worldflighttracker.data.LiveAtcAiTranscriber.resolveSpeakingRadarAircraft(
                "Speedbird seven heavy, contact departure.", "", candidates
            )?.callsignCode
        )

        // 3) GA tail N182SP: must match "Skyhawk 182 Sierra Papa" but REJECT unrelated "November 999 ... 182 knots"!
        assertEquals(
            "N182SP",
            com.ren.worldflighttracker.data.LiveAtcAiTranscriber.resolveSpeakingRadarAircraft(
                "Skyhawk one eight two Sierra Papa, cleared to land.", "", candidates
            )?.callsignCode
        )
        assertEquals(
            "Unrelated aircraft with 'November' and speed '182' must NOT false-match N182SP",
            null,
            com.ren.worldflighttracker.data.LiveAtcAiTranscriber.resolveSpeakingRadarAircraft(
                "November niner niner niner, reduce speed one eight two knots.", "", candidates
            )
        )

        // 4) Em-dash and spaced em-dash pauses must split number groups ("21 340", never "21340")
        assertEquals(
            "21 340",
            com.ren.worldflighttracker.data.LiveAtcAiTranscriber.normalizeSpokenDigitsToNumbers("twenty-one—three four zero")
        )
        assertEquals(
            "21 340",
            com.ren.worldflighttracker.data.LiveAtcAiTranscriber.normalizeSpokenDigitsToNumbers("twenty-one — three four zero")
        )
    }

    @Test
    fun liveAtcConversationThreader_separatesSameFlightNumberAcrossAirlinesOneDigitFlightsAndVhfFrequencies() {
        val log = listOf(
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "e5",
                timestampLabel = "12:01:20",
                speakerRole = AtcSpeakerRole.PILOT,
                matchedCallsign = null,
                matchedIcao24 = null,
                englishText = "Speedbird one two three, vacating.",
                translatedText = "スピードバード123便、離脱中。",
                channelTitle = "EGLL Tower"
            ),
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "e4",
                timestampLabel = "12:01:05",
                speakerRole = AtcSpeakerRole.CONTROLLER,
                matchedCallsign = null,
                matchedIcao24 = null,
                englishText = "Speedbird seven, cleared to land Runway 27L.",
                translatedText = "スピードバード7便、滑走路27L着陸支障なし。",
                channelTitle = "EGLL Tower"
            ),
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "e3",
                timestampLabel = "12:01:00",
                speakerRole = AtcSpeakerRole.PILOT,
                matchedCallsign = "BAW7",
                matchedIcao24 = "400007",
                englishText = "Tower, Speedbird seven, four miles final.",
                translatedText = "タワー、スピードバード7便、最終進入4マイル。",
                channelTitle = "EGLL Tower"
            ),
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "e2",
                timestampLabel = "12:00:58",
                speakerRole = AtcSpeakerRole.CONTROLLER,
                matchedCallsign = null,
                matchedIcao24 = null,
                englishText = "Roger, report established.",
                translatedText = "了解、確立を通報せよ。",
                channelTitle = "KJFK Tower" // Different airport channel within 2 seconds!
            ),
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "e1",
                timestampLabel = "12:00:30",
                speakerRole = AtcSpeakerRole.CONTROLLER,
                matchedCallsign = null,
                matchedIcao24 = null,
                englishText = "Qantas five sixty four, hold short.",
                translatedText = "カンタス564便、手前で待機。",
                channelTitle = "YMML Tower"
            ),
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "e0",
                timestampLabel = "12:00:10",
                speakerRole = AtcSpeakerRole.PILOT,
                matchedCallsign = "JST564",
                matchedIcao24 = "7c2f01",
                englishText = "Jetstar five sixty four, ready.",
                translatedText = "ジェットスター564便、準備完了。",
                channelTitle = "YMML Tower"
            )
        )

        // 1) BAW7 (1-digit flight) must include e3 & e4 ("Speedbird seven"), but EXCLUDE e5 ("Speedbird 123") and cross-channel e2 ("KJFK Tower")!
        val baw7Filter = com.ren.worldflighttracker.data.LiveAtcConversationThreader.buildFilterForClickedEntry(log[2], log)
        val baw7Thread = com.ren.worldflighttracker.data.LiveAtcConversationThreader.filterConversation(log, baw7Filter)
        assertEquals(setOf("e3", "e4"), baw7Thread.entries.map { it.id }.toSet())

        // 2) JST564 must NOT pull in "Qantas 564" ("e1") despite sharing flight number 564!
        val jstFilter = com.ren.worldflighttracker.data.LiveAtcConversationThreader.buildFilterForClickedEntry(log[5], log)
        val jstThread = com.ren.worldflighttracker.data.LiveAtcConversationThreader.filterConversation(log, jstFilter)
        assertEquals(setOf("e0"), jstThread.entries.map { it.id }.toSet())

        // 3) VHF frequency "Contact Melbourne 118.9" must NOT extract pseudo-callsign "Melbourne 118"
        assertEquals(
            null,
            com.ren.worldflighttracker.data.LiveAtcConversationThreader.extractPseudoCallsignInfo("Contact Melbourne 118.9 good day.")
        )
    }

    @Test
    fun vhfDspAndWavParser_handlesShortMinValueEmptyBuffersAndOddSizedRiffMetadataChunks() {
        // 1) Short.MIN_VALUE (-32768) full-scale samples & empty buffers must never overflow or crash
        val extremeSamples = ShortArray(640) { if (it % 2 == 0) Short.MIN_VALUE else Short.MAX_VALUE }
        val vhfOut = VhfRadioDsp.applyVhfRadioEffect(extremeSamples, sampleRateHz = 0, includePttSquelch = false)
        assertEquals(640, vhfOut.size)

        val agcOut = com.ren.worldflighttracker.data.VhfVoiceActivityDetector.normalizePcm16AutoGain(
            extremeSamples,
            sampleRateHz = 16000,
            targetP85Rms = Double.NaN,
            maxGain = Double.POSITIVE_INFINITY
        )
        assertEquals(640, agcOut.size)

        val vad = com.ren.worldflighttracker.data.VhfVoiceActivityDetector(sampleRateHz = 0)
        val (lvl, clip) = vad.processFrame(ShortArray(100) { 20 }, length = 9999)
        assertTrue(lvl.isFinite())
        assertEquals(null, clip)

        val q = ArrayDeque<ShortArray>()
        q.addLast(ShortArray(0))
        q.addLast(ShortArray(400) { 1000 })
        q.addLast(ShortArray(400) { 2000 })
        val coalesced = com.ren.worldflighttracker.data.VhfVoiceActivityDetector.popAndCoalesceClips(
            queue = q,
            maxTotalSamples = 2000,
            gapSamples = -50 // Negative gap clamped to 0
        )
        assertNotNull(coalesced)
        assertEquals(800, coalesced!!.first.size)

        // 2) RIFF WAVE with an odd-sized (7-byte + 1 pad byte) JUNK chunk before "fmt " and "data"
        val expectedPcm = shortArrayOf(1234, -5678, 9012, -3456)
        val buf = java.nio.ByteBuffer.allocate(44 + 16 + expectedPcm.size * 2)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + 16 + expectedPcm.size * 2)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        // Odd-sized 7-byte JUNK chunk + 1 RIFF alignment pad byte (total 8+8 = 16 bytes)
        buf.put("JUNK".toByteArray(Charsets.US_ASCII))
        buf.putInt(7)
        buf.put(ByteArray(7) { 0x2A })
        buf.put(0.toByte()) // RIFF word-alignment pad byte!
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1) // PCM
        buf.putShort(1) // Mono
        buf.putInt(22050)
        buf.putInt(44100)
        buf.putShort(2)
        buf.putShort(16)
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(expectedPcm.size * 2)
        for (s in expectedPcm) buf.putShort(s)

        val parsedWav = VhfRadioDsp.parseWavPcm16(buf.array())
        assertNotNull("Odd-sized JUNK chunk must be skipped with 2-byte RIFF padding", parsedWav)
        assertEquals(22050, parsedWav!!.first)
        assertEquals(expectedPcm.toList(), parsedWav.second.toList())
    }

    @Test
    fun klaxParallelRunwaysAndSingleHighlight_includes0KtHoldShortAircraftDistinguishes25RFrom25LAndCapsHighlightToOneRunway() {
        val klax = com.ren.worldflighttracker.data.WorldAirportCatalog.findByIcao("KLAX")!!

        // 1) ASA702 stopped at 0 kt (onGround=true, groundSpeedKnots=0) right at KLAX RWY 25R threshold (33.939881, -118.379794)
        val asa702Holding25R = FlightState(
            icao24 = "a95811",
            callsign = "ASA702",
            originCountry = "United States",
            latitude = 33.93988,
            longitude = -118.37985,
            altitudeFeet = 0,
            groundSpeedKnots = 0,
            headingDeg = 250f,
            verticalRateFpm = 0,
            onGround = true
        )
        // UAL99 airborne at 450 ft on short final ~1.4 NM east of KLAX RWY 25L threshold (true bearing ~263°, magnetic 251°)
        val rwy07Rto25LTrueDeg = com.ren.worldflighttracker.domain.geo.FlightGeodesic.initialBearingDeg(
            33.933659,
            -118.419074,
            33.937371,
            -118.382700
        ).toFloat()
        val ual99ApproachPt = com.ren.worldflighttracker.domain.geo.FlightGeodesic.projectPointByHeading(
            33.937371,
            -118.382700,
            rwy07Rto25LTrueDeg,
            1.4
        )
        val ual99Final25L = FlightState(
            icao24 = "aa1234",
            callsign = "UAL99",
            originCountry = "United States",
            latitude = ual99ApproachPt.latitude,
            longitude = ual99ApproachPt.longitude,
            altitudeFeet = 450,
            groundSpeedKnots = 148,
            headingDeg = (rwy07Rto25LTrueDeg + 180f) % 360f,
            verticalRateFpm = -750,
            onGround = false
        )

        val candidates = com.ren.worldflighttracker.data.AtcCallsignMatcher.buildNearbyCallsignCandidates(
            airport = klax,
            allFlights = listOf(asa702Holding25R, ual99Final25L)
        )
        val asaCand = candidates.firstOrNull { it.callsignCode == "ASA702" }
        val ualCand = candidates.firstOrNull { it.callsignCode == "UAL99" }
        assertNotNull("0 kt aircraft holding short on runway at KLAX must NOT be dropped from AI candidates!", asaCand)
        assertEquals("on/at RWY 25R", asaCand!!.runwayHint)
        assertNotNull(ualCand)
        assertEquals("approaching RWY 25L", ualCand!!.runwayHint)

        val prompt = com.ren.worldflighttracker.data.AtcCallsignMatcher.buildRadarContextPrompt(
            airport = klax,
            channelTitle = "KLAX Tower (South) #1",
            candidates = candidates
        )
        assertTrue(prompt.contains("07L/25R"))
        assertTrue(prompt.contains("07R/25L"))
        assertTrue(prompt.contains("ASA702=\"Alaska Seven Zero Two\" [on/at RWY 25R]"))

        // 2) Single-runway highlight: newest entry mentions 25R while 2nd entry mentions 25L -> ONLY 25R lights up!
        val tNewest25R = com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
            id = "t_newest",
            timestampLabel = "23:56:16",
            speakerRole = com.ren.worldflighttracker.domain.model.AtcSpeakerRole.CONTROLLER,
            matchedCallsign = "ASA702",
            matchedIcao24 = "a95811",
            englishText = "Alaska 702, Runway 25R, cleared for takeoff.",
            translatedText = "アラスカ702便、滑走路25Rから離陸を許可します。",
            airportIcao = "KLAX"
        )
        val tOlder25L = com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
            id = "t_older",
            timestampLabel = "23:55:50",
            speakerRole = com.ren.worldflighttracker.domain.model.AtcSpeakerRole.CONTROLLER,
            matchedCallsign = "UAL99",
            matchedIcao24 = "aa1234",
            englishText = "United 99, Runway 25L, cleared to land.",
            translatedText = "ユナイテッド99便、滑走路25L着陸許可。",
            airportIcao = "KLAX"
        )
        val uiStateBoth = com.ren.worldflighttracker.ui.FlightTrackerUiState(
            liveAtcTranscripts = listOf(tNewest25R, tOlder25L)
        )
        val (hlIcao, hlRwys) = uiStateBoth.resolveHighlightedRunwayContext()
        assertEquals("KLAX", hlIcao)
        assertEquals("Only the latest transmission's runway (25R) must light up, never both 25R and 25L!", setOf("25R"), hlRwys)

        // Clicking the older UAL99 card filters thread and switches runway highlight 1-to-1 to 25L!
        val threadFilter = com.ren.worldflighttracker.data.LiveAtcConversationThreader.buildFilterForClickedEntry(
            clicked = tOlder25L,
            allEntriesNewestFirst = listOf(tNewest25R, tOlder25L)
        )
        val (_, filteredRwys) = uiStateBoth.copy(activeTranscriptFilter = threadFilter).resolveHighlightedRunwayContext()
        assertEquals(setOf("25L"), filteredRwys)

        // And AI queue cap constants enforce <= 2 queued clips (<= 3 total active + queued) and <= 5s coalesced clips
        assertEquals(2, com.ren.worldflighttracker.ui.FlightTrackerAiStreamCoordinator.MAX_QUEUED_CLIPS)
        assertEquals(8000 * 5, com.ren.worldflighttracker.ui.FlightTrackerAiStreamCoordinator.MAX_COALESCED_SAMPLES_8K)
    }

    @Test
    fun klaxRealWorldEdgeCases_prefersKlaxOverKhhrMatchesBeyond24PlanesSeparatesQantas12From369AndChainsEva622() {
        val klax = com.ren.worldflighttracker.data.WorldAirportCatalog.findByIcao("KLAX")!!
        val khhr = com.ren.worldflighttracker.data.WorldAirportCatalog.findByIcao("KHHR")!!
        val kbur = com.ren.worldflighttracker.data.WorldAirportCatalog.findByIcao("KBUR")!!

        // 1) CPA880 at 1,000 ft over Inglewood (33.956°N, -118.342°W): 2.2 NM north of KHHR, ~3.4 NM east of KLAX,
        //    aligned on KLAX RWY 24R/25L final approach -> MUST infer & select KLAX immediately (never KHHR!)
        val cpa880Final = FlightState(
            icao24 = "780a11",
            callsign = "CPA880",
            originCountry = "Hong Kong",
            latitude = 33.9560,
            longitude = -118.3420,
            altitudeFeet = 1000,
            groundSpeedKnots = 149,
            headingDeg = 261f,
            verticalRateFpm = -720,
            onGround = false
        )
        val inferredDest = com.ren.worldflighttracker.data.WorldAirportCatalog.inferDestinationAirport(cpa880Final)
        assertEquals("CPA880 aligned with KLAX final over Inglewood must infer KLAX", "KLAX", inferredDest?.icao)
        val cpaFacility = AtcPhraseologyEngine.resolveFacilityContext(
            flight = cpa880Final,
            destinationAirport = inferredDest
        )
        assertEquals("Low-altitude KLAX arrival must bind to KLAX Tower, never neighboring KHHR!", "KLAX", cpaFacility.airport.icao)

        // Meanwhile, a GA aircraft genuinely inside KHHR's pattern (1.1 NM east of KHHR at 700 ft) STILL gets KHHR,
        // a KBUR->KLAX departure climbing out 3 NM from KBUR stays on KBUR, and an off-airport downtown LA helicopter
        // landed 9.5 NM from KHHR binds to a tier>=3 major LiveATC hub!
        val cessnaAtKhhr = FlightState(
            icao24 = "a00111",
            callsign = "N172SP",
            originCountry = "United States",
            latitude = 33.9235,
            longitude = -118.3130,
            altitudeFeet = 700,
            groundSpeedKnots = 78,
            headingDeg = 263f,
            verticalRateFpm = -450,
            onGround = false
        )
        assertEquals("KHHR", AtcPhraseologyEngine.resolveFacilityContext(cessnaAtKhhr, destinationAirport = khhr).airport.icao)

        val shortHopDeparture = FlightState(
            icao24 = "a00222",
            callsign = "SKW3311",
            originCountry = "United States",
            latitude = kbur.latitude - 0.03,
            longitude = kbur.longitude,
            altitudeFeet = 1900,
            groundSpeedKnots = 175,
            headingDeg = 190f,
            verticalRateFpm = 1450,
            onGround = false
        )
        assertEquals(
            "Short-hop flight climbing out 1.8 NM from KBUR bound for KLAX must stay on KBUR Departure",
            "KBUR",
            AtcPhraseologyEngine.resolveFacilityContext(
                flight = shortHopDeparture,
                destinationAirport = klax,
                originAirport = kbur
            ).airport.icao
        )

        val downtownHeliportLanded = FlightState(
            icao24 = "a5c91a",
            callsign = "N472LA",
            originCountry = "United States",
            latitude = 34.0558,
            longitude = -118.2370,
            altitudeFeet = 0,
            groundSpeedKnots = 4,
            headingDeg = 180f,
            verticalRateFpm = 0,
            onGround = true
        )
        assertTrue(
            "Helicopter at Downtown LA heliport (9.5 NM from KHHR) must prefer tier>=3 major LiveATC hub",
            AtcPhraseologyEngine.resolveFacilityContext(downtownHeliportLanded).airport.tier >= 3
        )

        // 2) Mega-hub >24-aircraft radar matching: 32 gate/surface aircraft + QFA12 on taxiway + AFR019 + UAL229 11 NM out (#35)
        val surfaceTraffic = (1..32).map { idx ->
            FlightState(
                icao24 = String.format("a10%03d", idx),
                callsign = "SWA${1000 + idx}",
                originCountry = "United States",
                latitude = klax.latitude + (idx * 0.0002),
                longitude = klax.longitude + (idx * 0.0002),
                altitudeFeet = 0,
                groundSpeedKnots = 8,
                headingDeg = 90f,
                verticalRateFpm = 0,
                onGround = true
            )
        }
        val qfa12Ground = FlightState(
            icao24 = "7c4ef2",
            callsign = "QFA12",
            originCountry = "Australia",
            latitude = 33.9365,
            longitude = -118.4090,
            altitudeFeet = 0,
            groundSpeedKnots = 11,
            headingDeg = 250f,
            verticalRateFpm = 0,
            onGround = true
        )
        val afr019Ground = FlightState(
            icao24 = "394a13",
            callsign = "AFR019",
            originCountry = "France",
            latitude = 33.9430,
            longitude = -118.4110,
            altitudeFeet = 0,
            groundSpeedKnots = 5,
            headingDeg = 90f,
            verticalRateFpm = 0,
            onGround = true
        )
        val ual229OuterFinal = FlightState(
            icao24 = "a20229",
            callsign = "UAL229",
            originCountry = "United States",
            latitude = 33.9550,
            longitude = -118.1800,
            altitudeFeet = 3400,
            groundSpeedKnots = 170,
            headingDeg = 262f,
            verticalRateFpm = -800,
            onGround = false
        )
        val allKlaxCandidates = com.ren.worldflighttracker.data.AtcCallsignMatcher.buildNearbyCallsignCandidates(
            airport = klax,
            allFlights = surfaceTraffic + listOf(qfa12Ground, afr019Ground, ual229OuterFinal)
        )
        assertEquals("Full radar matching pool must include all 35 aircraft (no 24-aircraft cap!)", 35, allKlaxCandidates.size)

        val transcriber = com.ren.worldflighttracker.data.LiveAtcAiTranscriber()
        val parsedBatch = transcriber.parseStructuredTransmissionsJson(
            rawJson = """
                {"transmissions":[
                  {"role":"CONTROLLER","callsign":"","english":"United 229, LAX tower, runway 25 left, cleared to land, number 3.","translation":"ユナイテッド229便、滑走路25L着陸許可、3番目。"},
                  {"role":"PILOT","callsign":"","english":"Air France nineteen, holding short.","translation":"エールフランス19便、手前で待機。"},
                  {"role":"CONTROLLER","callsign":"","english":"United 1770.","translation":"ユナイテッド1770便。"},
                  {"role":"CONTROLLER","callsign":"","english":"Turn left onto Delta 5, hold short.","translation":"誘導路Delta 5へ左折し待機。"},
                  {"role":"CONTROLLER","callsign":"QFA12","english":"Clear to land 25 left, Qantas 12, 369 heavy.","translation":"カンタス369ヘビー、滑走路25Lへの着陸を許可します。"}
                ]}
            """.trimIndent(),
            targetLanguage = com.ren.worldflighttracker.domain.model.AiTargetLanguage.JA,
            channelTitle = "KLAX Tower (South) #1",
            candidates = allKlaxCandidates,
            airportIcao = "KLAX"
        )
        assertEquals(5, parsedBatch.size)
        // UAL229 (ranked past #24!) matches live radar target a20229
        assertEquals("UAL229", parsedBatch[0].matchedCallsign)
        assertEquals("a20229", parsedBatch[0].matchedIcao24)
        // "Air France nineteen" matches leading-zero transponder AFR019
        assertEquals("AFR019", parsedBatch[1].matchedCallsign)
        assertEquals("394a13", parsedBatch[1].matchedIcao24)
        // UAL1770 (not yet on ADS-B) still gets display badge "UAL1770" without fake icao24
        assertEquals("UAL1770", parsedBatch[2].matchedCallsign)
        assertEquals(null, parsedBatch[2].matchedIcao24)
        // Taxiway "Delta 5" must NOT become fake Delta Air Lines flight "DAL5"
        assertEquals(null, parsedBatch[3].matchedCallsign)
        // Ground-taxiing QFA12 must NOT hijack airborne landing clearance for Qantas 369 heavy!
        assertEquals("QFA369", parsedBatch[4].matchedCallsign)
        assertEquals(null, parsedBatch[4].matchedIcao24)

        // 3) 3-turn (2-hop) EVA622 ground-taxi thread chaining + "Asiana" spoken-airline conflict rejection
        val evaLogNewestFirst = listOf(
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "cca_5",
                timestampLabel = "14:11:20",
                speakerRole = AtcSpeakerRole.CONTROLLER,
                matchedCallsign = "CCA770",
                matchedIcao24 = "780770",
                englishText = "Air China 770 heavy contact SoCal departure.",
                translatedText = "エアチャイナ770ヘビー、SoCalディパーチャーにコンタクト。",
                channelTitle = "KLAX Tower (South)",
                airportIcao = "KLAX"
            ),
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "eva_4_hop2",
                timestampLabel = "14:11:16",
                speakerRole = AtcSpeakerRole.CONTROLLER,
                matchedCallsign = null,
                matchedIcao24 = null,
                englishText = "Left turn alpha five, uh, runway six two.",
                translatedText = "アルファ5へ左旋回してください。",
                channelTitle = "KLAX Tower (South)",
                airportIcao = "KLAX"
            ),
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "eva_3_hop1",
                timestampLabel = "14:11:12",
                speakerRole = AtcSpeakerRole.PILOT,
                matchedCallsign = null,
                matchedIcao24 = null,
                englishText = "Taxi to the park area alpha.",
                translatedText = "アルファ駐機場へタキシングします。",
                channelTitle = "KLAX Tower (South)",
                airportIcao = "KLAX"
            ),
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "eva_2_root",
                timestampLabel = "14:11:09",
                speakerRole = AtcSpeakerRole.CONTROLLER,
                matchedCallsign = "EVA622",
                matchedIcao24 = "899062",
                englishText = "EVA 622 heavy, taxi to route, left turn onto Alpha, then taxi.",
                translatedText = "EVA622ヘビー、アルファへ左折してタクシーしてください。",
                channelTitle = "KLAX Tower (South)",
                airportIcao = "KLAX"
            ),
            com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry(
                id = "aar_1",
                timestampLabel = "14:11:05",
                speakerRole = AtcSpeakerRole.PILOT,
                matchedCallsign = null,
                matchedIcao24 = null,
                englishText = "Asiana, holding short runway 25 left.",
                translatedText = "アシアナ航空、滑走路25L手前で待機中。",
                channelTitle = "KLAX Tower (South)",
                airportIcao = "KLAX"
            )
        )

        // Clicking root EVA622 (14:11:09) OR 2nd-hop follow-up (14:11:16) extracts the exact 3-card EVA622 thread,
        // while rejecting 4s-prior opposite-role "Asiana..." and subsequent "CCA770"!
        val filterFromRoot = com.ren.worldflighttracker.data.LiveAtcConversationThreader.buildFilterForClickedEntry(
            clicked = evaLogNewestFirst[3],
            allEntriesNewestFirst = evaLogNewestFirst
        )
        val threadFromRoot = com.ren.worldflighttracker.data.LiveAtcConversationThreader.filterConversation(evaLogNewestFirst, filterFromRoot)
        assertEquals(setOf("eva_2_root", "eva_3_hop1", "eva_4_hop2"), threadFromRoot.entries.map { it.id }.toSet())

        val filterFromHop2 = com.ren.worldflighttracker.data.LiveAtcConversationThreader.buildFilterForClickedEntry(
            clicked = evaLogNewestFirst[1],
            allEntriesNewestFirst = evaLogNewestFirst
        )
        assertEquals("EVA622", filterFromHop2.targetCallsign)
        val threadFromHop2 = com.ren.worldflighttracker.data.LiveAtcConversationThreader.filterConversation(evaLogNewestFirst, filterFromHop2)
        assertEquals(setOf("eva_2_root", "eva_3_hop1", "eva_4_hop2"), threadFromHop2.entries.map { it.id }.toSet())

        // 4) Bare "cross 25" (L/R omitted) intentionally matches both 25L and 25R due to 20-35s LiveATC audio stream latency
        val bare25 = com.ren.worldflighttracker.data.WorldAirportCatalog.extractMentionedRunwayIdents(
            listOf("I'll tell you that, cross 25", "了解しました、滑走路25を横断してください。")
        )
        assertTrue("25" in bare25)
        assertTrue(com.ren.worldflighttracker.data.WorldAirportCatalog.matchesHighlightedRunway("25L", bare25))
        assertTrue(com.ren.worldflighttracker.data.WorldAirportCatalog.matchesHighlightedRunway("25R", bare25))

        // 5) Rotorcraft vs Fixed-Wing Pilot labels:
        //    - Live ADS-B helicopter (N213PF AS50) -> Pilot (Helicopter) / パイロット (ヘリコプター)
        //    - Tactical rotorcraft callsigns ("Tower, Sheriff 21.", "Copter 2, air taxi") -> isHelicopterPilot = true
        //    - Ambiguous misheard text ("Tower, shift 21.") & scheduled airlines ("United 229") -> isHelicopterPilot = false
        val klgb = com.ren.worldflighttracker.data.WorldAirportCatalog.findByIcao("KLGB")!!
        val n213pfHeli = FlightState(
            icao24 = "a1c512",
            callsign = "N213PF",
            originCountry = "United States",
            latitude = klgb.latitude + 0.01,
            longitude = klgb.longitude - 0.01,
            altitudeFeet = 650,
            groundSpeedKnots = 62,
            headingDeg = 135f,
            verticalRateFpm = 0,
            onGround = false,
            aircraftType = "AS50"
        )
        val klgbCandidates = com.ren.worldflighttracker.data.AtcCallsignMatcher.buildNearbyCallsignCandidates(
            airport = klgb,
            allFlights = listOf(n213pfHeli)
        )
        val klgbPrompt = com.ren.worldflighttracker.data.AtcCallsignMatcher.buildRadarContextPrompt(
            airport = klgb,
            channelTitle = "KLGB Tower #1",
            candidates = klgbCandidates
        )
        assertTrue("Radar prompt must tag ADS-B rotorcraft with [HELICOPTER]", klgbPrompt.contains("[HELICOPTER]"))

        val heliParsed = transcriber.parseStructuredTransmissionsJson(
            rawJson = """
                {"transmissions":[
                  {"role":"CONTROLLER","callsign":"N213PF","english":"N213PF Long Beach Tower, departure from the ramp will be at your own risk, runway 30 approved.","translation":"N213PF、ランプからの出発は自己責任で、滑走路30を許可。"},
                  {"role":"PILOT","callsign":"","english":"Wilco, departing ramp runway 30.","translation":"了解、ランプから滑走路30方向へ離陸します。"},
                  {"role":"PILOT","callsign":"","english":"Tower, Sheriff 21.","translation":"タワー、シェリフ21です。"},
                  {"role":"PILOT","callsign":"","english":"Tower, shift 21.","translation":"タワー、シフト21です。"},
                  {"role":"PILOT","callsign":"","english":"United 229, cleared to land.","translation":"ユナイテッド229便、着陸許可了解。"}
                ]}
            """.trimIndent(),
            targetLanguage = com.ren.worldflighttracker.domain.model.AiTargetLanguage.JA,
            channelTitle = "KLGB Tower #1",
            candidates = klgbCandidates,
            airportIcao = "KLGB"
        )
        assertEquals(5, heliParsed.size)
        assertTrue("ADS-B helicopter N213PF must mark isHelicopterPilot=true", heliParsed[0].isHelicopterPilot)
        assertTrue("Immediate unbadged readback to N213PF ramp clearance must inherit isHelicopterPilot=true", heliParsed[1].isHelicopterPilot)
        assertTrue("Tactical 'Sheriff 21' hail must mark isHelicopterPilot=true", heliParsed[2].isHelicopterPilot)
        assertFalse("Ambiguous 'Tower, shift 21.' must stay generic aircraft (false)", heliParsed[3].isHelicopterPilot)
        assertFalse("Commercial airliner 'United 229' must stay fixed-wing (false)", heliParsed[4].isHelicopterPilot)

        assertEquals(
            "パイロット (ヘリコプター)",
            AtcSpeakerRole.PILOT.badgeLabel(com.ren.worldflighttracker.domain.model.UiLanguage.JA, isHelicopter = true)
        )
        assertEquals(
            "Pilot (Helicopter)",
            AtcSpeakerRole.PILOT.badgeLabel(com.ren.worldflighttracker.domain.model.UiLanguage.EN, isHelicopter = true)
        )
        assertEquals(
            "パイロット (航空機)",
            AtcSpeakerRole.PILOT.badgeLabel(com.ren.worldflighttracker.domain.model.UiLanguage.JA, isHelicopter = false)
        )

        val simHeliDialogue = AtcPhraseologyEngine.generateDialogue(
            selectedFlight = n213pfHeli,
            facility = AtcPhraseologyEngine.resolveFacilityContext(n213pfHeli),
            metar = null
        )
        assertTrue(simHeliDialogue.any { it.speakerRole == AtcSpeakerRole.PILOT && it.isHelicopterPilot })
    }
}
