package com.ren.worldflighttracker

import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.geo.FlightKinematics
import com.ren.worldflighttracker.domain.geo.MapViewport
import com.ren.worldflighttracker.domain.geo.SolarTerminator
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.GeoPoint
import com.ren.worldflighttracker.domain.model.TrackPoint
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlightGeodesicTest {

    @Test
    fun haversineNm_tokyoToSanFrancisco_matchesGreatCircleDistance() {
        val distance = FlightGeodesic.haversineNm(
            lat1 = 35.5494,
            lon1 = 139.7798,
            lat2 = 37.6213,
            lon2 = -122.3790
        )
        assertTrue("Expected ~4470 nm, got $distance", distance in 4400.0..4550.0)
    }

    @Test
    fun computeGreatCircleSegments_acrossPacificAntimeridian_splitsCleanlyWithoutWrapJump() {
        val segments = FlightGeodesic.computeGreatCircleSegments(
            start = GeoPoint(35.5494, 139.7798), // RJTT Tokyo
            end = GeoPoint(37.6213, -122.3790),  // KSFO San Francisco
            steps = 60
        )
        assertTrue("Pacific crossing must split across ±180°", segments.size >= 2)
        for (segment in segments) {
            for (i in 0 until segment.size - 1) {
                val deltaLon = abs(segment[i + 1].longitude - segment[i].longitude)
                assertTrue("Adjacent points must never jump across map width: $deltaLon", deltaLon < 90.0)
            }
        }
    }

    @Test
    fun computePlannedRouteSegments_withAndWithoutDestination_producesForwardDashedPath() {
        val flight = FlightState(
            icao24 = "86e058",
            callsign = "TZP46",
            originCountry = "Japan",
            latitude = 36.2,
            longitude = 142.5,
            altitudeFeet = 41000,
            groundSpeedKnots = 540,
            headingDeg = 68f,
            verticalRateFpm = 0,
            onGround = false
        )
        val ksfo = AirportHub(
            icao = "KSFO",
            iata = "SFO",
            nameEn = "San Francisco International",
            nameJa = "サンフランシスコ国際空港",
            countryCode = "US",
            latitude = 37.6213,
            longitude = -122.3790,
            towerFreqMhz = "120.500",
            approachFreqMhz = "135.100",
            centerName = "Oakland Center",
            centerFreqMhz = "132.800",
            liveAtcFeedId = "ksfo_twr"
        )

        val toDest = FlightGeodesic.computePlannedRouteSegments(flight, ksfo, steps = 40)
        assertTrue(toDest.flatten().size >= 30)

        val fallbackVector = FlightGeodesic.computePlannedRouteSegments(flight, destination = null, steps = 24)
        assertTrue(fallbackVector.flatten().size >= 15)
    }

    @Test
    fun mergeTraveledTrack_sortsChronologicallyAndIncludesCurrentPosition() {
        val history = listOf(
            TrackPoint(timestampSec = 200L, latitude = 35.60, longitude = 139.85, altitudeFeet = 4000),
            TrackPoint(timestampSec = 100L, latitude = 35.54, longitude = 139.78, altitudeFeet = 50)
        )
        val current = FlightState(
            icao24 = "851936",
            callsign = "JAL495",
            originCountry = "Japan",
            latitude = 35.72,
            longitude = 139.95,
            altitudeFeet = 9500,
            groundSpeedKnots = 290,
            headingDeg = 55f,
            verticalRateFpm = 1800,
            onGround = false,
            lastContactSec = 300L
        )

        val merged = FlightGeodesic.mergeTraveledTrack(history, current)
        assertEquals(3, merged.size)
        assertEquals(100L, merged[0].timestampSec)
        assertEquals(200L, merged[1].timestampSec)
        assertEquals(35.72, merged[2].latitude, 0.001)
    }

    @Test
    fun screenProjectionAndHitTest_roundTripsAndFindsTappedAircraft() {
        val viewport = MapViewport(centerLat = 35.5, centerLon = 139.8, zoom = 4.0f)
        val (sx, sy) = FlightGeodesic.latLonToScreenOffset(35.5494, 139.7798, viewport, 1200f, 800f)
        val roundTrip = FlightGeodesic.screenOffsetToLatLon(sx, sy, viewport, 1200f, 800f)

        assertEquals(35.5494, roundTrip.latitude, 0.05)
        assertEquals(139.7798, roundTrip.longitude, 0.05)

        val targetFlight = FlightState(
            icao24 = "851936",
            callsign = "JAL495",
            originCountry = "Japan",
            latitude = 35.5494,
            longitude = 139.7798,
            altitudeFeet = 12000,
            groundSpeedKnots = 310,
            headingDeg = 255f,
            verticalRateFpm = -1200,
            onGround = false
        )

        val hit = FlightGeodesic.findNearestFlightAtTap(
            tapXPx = sx + 10f,
            tapYPx = sy - 8f,
            flights = listOf(targetFlight),
            viewport = viewport,
            canvasWidthPx = 1200f,
            canvasHeightPx = 800f,
            maxHitRadiusPx = 48f
        )
        assertNotNull(hit)
        assertEquals("851936", hit?.icao24)
    }

    @Test
    fun flightKinematics_advancesSmoothlyAndBlendsNewPacketWithoutPositionJump() {
        val initialFlight = FlightState(
            icao24 = "851936",
            callsign = "JAL495",
            originCountry = "Japan",
            latitude = 35.5000,
            longitude = 139.8000,
            altitudeFeet = 24000,
            groundSpeedKnots = 480,
            headingDeg = 90f, // Due East
            verticalRateFpm = 0,
            onGround = false
        )

        val anchor0 = FlightKinematics.createOrUpdateAnchor(null, initialFlight, nowMonoMs = 1_000L)
        val poseAt1s = FlightKinematics.evaluatePose(anchor0, nowMonoMs = 2_000L)
        val poseAt5s = FlightKinematics.evaluatePose(anchor0, nowMonoMs = 6_000L)

        assertTrue("Aircraft must move steadily East every second", poseAt1s.longitude > 139.8000)
        assertTrue("Aircraft must continue advancing East at 5s", poseAt5s.longitude > poseAt1s.longitude)

        // Simulate a new ADS-B packet arriving at t=6,000ms with a 2.5 NM forward offset (e.g. delayed feed burst)
        val shiftedAhead = FlightGeodesic.projectPointByHeading(
            poseAt5s.latitude,
            poseAt5s.longitude,
            headingDeg = 90f,
            distanceNm = 2.5
        )
        val updatedFlight = initialFlight.copy(
            latitude = shiftedAhead.latitude,
            longitude = shiftedAhead.longitude,
            headingDeg = 94f,
            positionTimestampSec = 200L
        )
        val anchor1 = FlightKinematics.createOrUpdateAnchor(anchor0, updatedFlight, nowMonoMs = 6_000L)
        val poseImmediatelyAfterUpdate = FlightKinematics.evaluatePose(anchor1, nowMonoMs = 6_000L)

        // 1) C0 continuity: at the exact instant of refresh, visual position MUST NOT snap/teleport!
        assertEquals(poseAt5s.latitude, poseImmediatelyAfterUpdate.latitude, 0.0001)
        assertEquals(poseAt5s.longitude, poseImmediatelyAfterUpdate.longitude, 0.0001)

        // 2) Anti-rubber-band guarantee: visual speed in the first second after update MUST NEVER surge (> 1.25x 480kt = 600kt)
        val pose1sAfterUpdate = FlightKinematics.evaluatePose(anchor1, nowMonoMs = 7_000L)
        val stepNmIn1Sec = FlightGeodesic.haversineNm(
            poseImmediatelyAfterUpdate.latitude,
            poseImmediatelyAfterUpdate.longitude,
            pose1sAfterUpdate.latitude,
            pose1sAfterUpdate.longitude
        )
        val apparentSpeedKnots = stepNmIn1Sec * 3600.0
        assertTrue(
            "Visual speed must stay smoothly bounded (370..595 kt, never Mach-5 rubber-band!), got $apparentSpeedKnots kt",
            apparentSpeedKnots in 370.0..595.0
        )

        // 3) Stale out-of-order packet (older timestamp 190L < 200L) must be rejected without backwards rubber-band
        val stalePacket = updatedFlight.copy(
            longitude = initialFlight.longitude,
            positionTimestampSec = 190L
        )
        val anchorAfterStale = FlightKinematics.createOrUpdateAnchor(anchor1, stalePacket, nowMonoMs = 8_000L)
        assertEquals(anchor1, anchorAfterStale)
    }

    @Test
    fun solarTerminator_computesRealtimeSunlitAndNightHemispheresAccurately() {
        // 2026-12-26T06:00:00Z (15:00 JST) = 1798264800000L
        val dec26Utc06 = 1_798_264_800_000L
        val subsolar = SolarTerminator.computeSubsolarPoint(dec26Utc06)

        assertTrue("Late December solar declination must be near -23°S, got ${subsolar.latitude}", subsolar.latitude in -23.5..-22.0)

        val tokyoDayFactor = SolarTerminator.smoothDaylightFactor(35.5494, 139.7798, subsolar)
        val nycNightFactor = SolarTerminator.smoothDaylightFactor(40.6413, -73.7781, subsolar)

        assertTrue("Tokyo at 15:00 JST must be in daylight ($tokyoDayFactor)", tokyoDayFactor > 0.85f)
        assertEquals("New York at 01:00 EST must be in deep night (city lights visible)", 0f, nycNightFactor, 0.001f)

        val curve = SolarTerminator.computeTerminatorPolyline(subsolar, steps = 72)
        assertEquals(73, curve.size)
    }

    @Test
    fun deepRunwayZoom_roundTripsSubMeterAirportCoordinatesUpToZ17() {
        val runwayViewport = MapViewport(centerLat = 35.5494, centerLon = 139.7798, zoom = 8192f)
        val (sx, sy) = FlightGeodesic.latLonToScreenOffset(35.5522, 139.7845, runwayViewport, 1280f, 800f)
        val roundTrip = FlightGeodesic.screenOffsetToLatLon(sx, sy, runwayViewport, 1280f, 800f)

        assertEquals(35.5522, roundTrip.latitude, 0.0001)
        assertEquals(139.7845, roundTrip.longitude, 0.0001)
    }

    @Test
    fun computePlannedRouteSegments_perpendicularHeading_exitsNoseSmoothlyWithout90DegreeCorner() {
        // KAL084 screenshot scenario: flying West-Northwest (283°) at 184 kt while destination bearing is ~90° off-nose!
        val kal084 = FlightState(
            icao24 = "71be08",
            callsign = "KAL084",
            originCountry = "South Korea",
            latitude = 37.18,
            longitude = 127.00,
            altitudeFeet = 6300,
            groundSpeedKnots = 184,
            headingDeg = 283f,
            verticalRateFpm = -960,
            onGround = false
        )
        // Destination positioned ~90° perpendicular to the right (North-Northeast, bearing ~013°)
        val northDest = AirportHub(
            icao = "TEST",
            iata = "TST",
            nameEn = "Perpendicular Test Airport",
            nameJa = "テスト空港",
            countryCode = "KR",
            latitude = 37.85,
            longitude = 127.20,
            towerFreqMhz = "118.100",
            approachFreqMhz = "119.100",
            centerName = "Seoul Control",
            centerFreqMhz = "128.400"
        )

        val segments = FlightGeodesic.computePlannedRouteSegments(
            flight = kal084,
            destination = northDest,
            steps = 48,
            landingWindDirDeg = 340
        )
        val pts = segments.flatten()
        assertTrue("Expected smooth multi-point turn trajectory", pts.size >= 20)

        // 1) Initial segment MUST exit straight out of the aircraft's nose (283° ± 2°), NEVER perpendicular (013°)!
        val exitBearing = FlightGeodesic.initialBearingDeg(
            pts[0].latitude,
            pts[0].longitude,
            pts[1].latitude,
            pts[1].longitude
        )
        val noseDiff = FlightGeodesic.angularHeadingDifference(283.0, exitBearing)
        assertTrue("Planned route must exit straight out of nose (283°), got $exitBearing° (diff=$noseDiff°)", noseDiff <= 2.5)

        // 2) Every consecutive chord turn along the curve must be gradual (zero sharp right-angle kinks)
        for (i in 0 until pts.size - 2) {
            val d1 = FlightGeodesic.haversineNm(pts[i].latitude, pts[i].longitude, pts[i + 1].latitude, pts[i + 1].longitude)
            val d2 = FlightGeodesic.haversineNm(pts[i + 1].latitude, pts[i + 1].longitude, pts[i + 2].latitude, pts[i + 2].longitude)
            if (d1 < 0.05 || d2 < 0.05) continue
            val b1 = FlightGeodesic.initialBearingDeg(pts[i].latitude, pts[i].longitude, pts[i + 1].latitude, pts[i + 1].longitude)
            val b2 = FlightGeodesic.initialBearingDeg(pts[i + 1].latitude, pts[i + 1].longitude, pts[i + 2].latitude, pts[i + 2].longitude)
            val stepBend = FlightGeodesic.angularHeadingDifference(b1, b2)
            assertTrue("Turn curve must never have a sharp corner (step $i bent $stepBend°)", stepBend <= 16.0)
        }

        // 3) Final point must reach the destination airport
        assertEquals(northDest.latitude, pts.last().latitude, 0.01)
        assertEquals(northDest.longitude, pts.last().longitude, 0.01)
    }

    @Test
    fun flightKinematics_carriedOverGlobalHubAircraft_glidesSmoothlyBeyond75SecondsWithoutBackwardSnap() {
        val nycFlight = FlightState(
            icao24 = "a45678",
            callsign = "DAL210",
            originCountry = "United States",
            latitude = 40.6400,
            longitude = -73.7800,
            altitudeFeet = 35000,
            groundSpeedKnots = 480,
            headingDeg = 90f,
            verticalRateFpm = 0,
            onGround = false,
            positionTimestampSec = 1_798_270_000L
        )

        var anchor = FlightKinematics.createOrUpdateAnchor(null, nycFlight, nowMonoMs = 1_000L)
        var prevLon = nycFlight.longitude

        // Simulate 18 consecutive 5-second refresh cycles (90 seconds total) where this aircraft is carried over
        // with the same positionTimestampSec while other global round-robin hubs are being polled!
        for (sec in 5..90 step 5) {
            val nowMs = 1_000L + sec * 1_000L
            anchor = FlightKinematics.createOrUpdateAnchor(anchor, nycFlight, nowMonoMs = nowMs)
            val pose = FlightKinematics.evaluatePose(anchor, nowMonoMs = nowMs)
            assertTrue(
                "At t=${sec}s carried-over global aircraft must keep advancing East smoothly (${pose.longitude} > $prevLon)",
                pose.longitude > prevLon
            )
            prevLon = pose.longitude
        }

        // When the hub's fresh ADS-B packet arrives at t=95s, C0 visual continuity must hold (0 jump!)
        val projected95s = FlightGeodesic.projectPointByHeading(40.6400, -73.7800, 90f, (480.0 * 95.0) / 3600.0)
        val freshNycFlight = nycFlight.copy(
            latitude = projected95s.latitude,
            longitude = projected95s.longitude,
            positionTimestampSec = 1_798_270_095L
        )
        val poseBeforeFresh = FlightKinematics.evaluatePose(anchor, nowMonoMs = 96_000L)
        val refreshedAnchor = FlightKinematics.createOrUpdateAnchor(anchor, freshNycFlight, nowMonoMs = 96_000L)
        val poseAtFresh = FlightKinematics.evaluatePose(refreshedAnchor, nowMonoMs = 96_000L)
        assertEquals(poseBeforeFresh.latitude, poseAtFresh.latitude, 0.0001)
        assertEquals(poseBeforeFresh.longitude, poseAtFresh.longitude, 0.0001)
    }

    @Test
    fun groundTruthSnapAndHermiteTrack_preservesAllServerGpsPointsAndCurvesAcrossMeasuredTurnGap() {
        // 1) Verify Cubic Hermite trajectory reconstruction across an unpolled 2-minute ocean turn:
        //    Measured GPS Fix A (2 min ago): (12.18, 93.82), heading 142°
        //    Measured GPS Fix B (now, post-warp true GPS): (12.00, 94.00), heading 134°
        val fixA = TrackPoint(
            timestampSec = 1_798_310_000L,
            latitude = 12.1800,
            longitude = 93.8400,
            altitudeFeet = 41000,
            headingDeg = 148f
        )
        val fixB = TrackPoint(
            timestampSec = 1_798_310_120L,
            latitude = 12.0000,
            longitude = 94.0000,
            altitudeFeet = 41000,
            headingDeg = 128f
        )
        val curvedPts = FlightGeodesic.densifyMeasuredTrackWithHermiteCurves(listOf(fixA, fixB))
        assertTrue("Expected smooth intermediate Hermite curve points between Fix A and Fix B", curvedPts.size >= 6)
        // Exact real server endpoints A and B MUST be preserved untouched!
        assertEquals(fixA.latitude, curvedPts.first().latitude, 0.000001)
        assertEquals(fixA.longitude, curvedPts.first().longitude, 0.000001)
        assertEquals(fixB.latitude, curvedPts.last().latitude, 0.000001)
        assertEquals(fixB.longitude, curvedPts.last().longitude, 0.000001)

        // Entry tangent at A must match 148° and arrival tangent at B must match 128°
        val entryBearing = FlightGeodesic.initialBearingDeg(
            curvedPts[0].latitude, curvedPts[0].longitude,
            curvedPts[1].latitude, curvedPts[1].longitude
        )
        val arrivalBearing = FlightGeodesic.initialBearingDeg(
            curvedPts[curvedPts.size - 2].latitude, curvedPts[curvedPts.size - 2].longitude,
            curvedPts.last().latitude, curvedPts.last().longitude
        )
        assertTrue("Curve must depart Fix A along measured 148° (got $entryBearing°)", FlightGeodesic.angularHeadingDifference(entryBearing, 148.0) < 6.0)
        assertTrue("Curve must arrive at Fix B along measured 128° (got $arrivalBearing°)", FlightGeodesic.angularHeadingDifference(arrivalBearing, 128.0) < 6.0)

        // 2) Verify 1.1s fast ground-truth snap ("スッと移動") brings the drifted aircraft icon onto exact GPS Fix B
        //    WITHOUT trimming/deleting any server GPS points!
        val driftedPreSelectFlight = FlightState(
            icao24 = "76cd01",
            callsign = "SIA327",
            originCountry = "Singapore",
            latitude = 12.0200,
            longitude = 93.9700, // ~2.1 NM drifted from true Fix B (12.0000, 94.0000)
            altitudeFeet = 41000,
            groundSpeedKnots = 475,
            headingDeg = 142f,
            verticalRateFpm = 0,
            onGround = false,
            positionTimestampSec = 1_798_310_000L
        )
        val anchorBeforeSelect = FlightKinematics.createOrUpdateAnchor(null, driftedPreSelectFlight, nowMonoMs = 10_000L)
        val freshTrueFlight = driftedPreSelectFlight.copy(
            latitude = fixB.latitude,
            longitude = fixB.longitude,
            headingDeg = 128f,
            positionTimestampSec = 1_798_310_120L
        )
        val snapAnchor = FlightKinematics.createOrUpdateAnchor(
            previousAnchor = anchorBeforeSelect,
            newFlight = freshTrueFlight,
            nowMonoMs = 15_000L,
            isSelected = true
        )

        // During the 1.1s glide (at t = +0.3s = 15,300ms), 100% of server track points up to Fix B remain intact (0 deleted!)
        val midGlidePose = FlightKinematics.evaluatePose(snapAnchor, nowMonoMs = 15_300L)
        val midGlideSegments = FlightGeodesic.connectAuthoritativeTrackToPose(listOf(curvedPts), midGlidePose, 475)
        assertEquals("Server GPS tip Fix B must NEVER be erased during fast-snap glide", fixB.latitude, midGlideSegments.last().last().latitude, 0.00001)
        assertEquals("Server GPS tip Fix B must NEVER be erased during fast-snap glide", fixB.longitude, midGlideSegments.last().last().longitude, 0.00001)

        // Right after 1.1s glide completes (at t = +1.2s = 16,200ms), aircraft icon is locked directly onto the true GPS trajectory ahead of Fix B!
        val postSnapPose = FlightKinematics.evaluatePose(snapAnchor, nowMonoMs = 16_200L)
        val expectedTrue1200ms = FlightGeodesic.projectPointByHeading(fixB.latitude, fixB.longitude, 128f, (475.0 * 1.2) / 3600.0)
        assertEquals(expectedTrue1200ms.latitude, postSnapPose.latitude, 0.0005)
        assertEquals(expectedTrue1200ms.longitude, postSnapPose.longitude, 0.0005)
        assertEquals(128f, postSnapPose.headingDeg, 0.2f)

        val postSnapSegments = FlightGeodesic.connectAuthoritativeTrackToPose(listOf(curvedPts), postSnapPose, 475)
        assertEquals(postSnapPose.latitude, postSnapSegments.last().last().latitude, 0.00001)
        assertEquals(postSnapPose.longitude, postSnapSegments.last().last().longitude, 0.00001)
    }

    @Test
    fun avionicsModeSKinematics_curvesAlongBankAngleAndRollsOutAtAutopilotMcpTargetHeading() {
        // Real Mode-S EHS climbing A320 (modeled on live EZY57FY packet):
        // Track = 040°, mag_heading = 015°, MCP nav_heading = 055° (exact +40° remaining right turn!),
        // roll = +25.5°, track_rate = +2.0°/s, climbing +2,800 fpm through 8,500 ft toward MCP 13,000 ft!
        val turningA320 = FlightState(
            icao24 = "4077aa",
            callsign = "EZY57FY",
            originCountry = "United Kingdom",
            latitude = 51.5000,
            longitude = -0.4500,
            altitudeFeet = 8500,
            groundSpeedKnots = 256,
            headingDeg = 40f,
            verticalRateFpm = 2800,
            onGround = false,
            navTargetAltitudeFeet = 13000,
            navTargetHeadingDeg = 55f,
            magneticHeadingDeg = 15f,
            rollDeg = 25.5f,
            trackRateDegPerSec = 2.0f,
            trueAirspeedKnots = 256,
            positionTimestampSec = 1_798_320_000L
        )

        val anchor = FlightKinematics.createOrUpdateAnchor(null, turningA320, nowMonoMs = 1_000L)
        val poseAt10s = FlightKinematics.evaluatePose(anchor, nowMonoMs = 11_000L)
        val poseAt30s = FlightKinematics.evaluatePose(anchor, nowMonoMs = 31_000L)
        val poseAt70s = FlightKinematics.evaluatePose(anchor, nowMonoMs = 71_000L)

        // 1) At t=10s (mid-turn), heading must have curved smoothly right (~58°-61°), NOT stuck at 40° straight tangent!
        assertTrue("Mid-turn heading at 10s should be ~56..63°, got ${poseAt10s.headingDeg}°", poseAt10s.headingDeg in 54f..64f)

        // 2) By t=30s and t=70s, aircraft MUST roll out onto the MCP target track (40° + 40° = ~80°) and stop spinning!
        assertTrue("Rolled-out heading at 30s must level onto ~80° MCP target, got ${poseAt30s.headingDeg}°", poseAt30s.headingDeg in 77.5f..82.5f)
        assertTrue("At 70s aircraft must hold steady ~80° Great-Circle cruise without over-rotating, got ${poseAt70s.headingDeg}°", poseAt70s.headingDeg in 77.5f..83.5f)

        // 3) Verify pure bank-angle physics fallback (when track_rate is null, roll = -24° left bank at TAS 250 kt -> ~-1.95°/s left turn)
        val bankOnlyJet = turningA320.copy(
            headingDeg = 180f,
            trackRateDegPerSec = null,
            rollDeg = -24.0f,
            magneticHeadingDeg = 180f,
            navTargetHeadingDeg = 150f // -30° left turn to 150°
        )
        val bankAnchor = FlightKinematics.createOrUpdateAnchor(null, bankOnlyJet, nowMonoMs = 1_000L)
        val bankPoseAt25s = FlightKinematics.evaluatePose(bankAnchor, nowMonoMs = 26_000L)
        assertTrue("Bank-angle physics should roll out smoothly onto ~150° MCP heading, got ${bankPoseAt25s.headingDeg}°", bankPoseAt25s.headingDeg in 147.5f..152.5f)
    }

    @Test
    fun landedGroundAircraftAndLowAltMlatSpike_eliminatesGiantYellowCircleAndRejects418KtTouchdownGlitch() {
        val lfpg = com.ren.worldflighttracker.data.WorldAirportCatalog.findByIcao("LFPG")!!

        // 1) AFR489 screenshot scenario: landed on Paris CDG southern runway/taxiway (~1.45 NM south of LFPG ARP), taxiing East (84°) at 24 kt
        val afr489Taxiing = FlightState(
            icao24 = "394489",
            callsign = "AFR489",
            originCountry = "France",
            latitude = 48.9905,
            longitude = 2.5650,
            altitudeFeet = 0,
            groundSpeedKnots = 24,
            headingDeg = 84f,
            verticalRateFpm = 0,
            onGround = true
        )
        val plannedOnArrivalTaxi = FlightGeodesic.computePlannedRouteSegments(afr489Taxiing, lfpg)
        assertTrue(
            "Landed aircraft taxiing at its destination airport must NOT draw a giant 6km airborne yellow circle!",
            plannedOnArrivalTaxi.isEmpty()
        )

        // 2) AFR95CN screenshot scenario: descending on short final (1,475 ft, 146 kt, heading 264° Westbound)
        //    hit by a single-packet MLAT glitch reporting 418 kt & heading 74° Eastbound!
        val afr95cnValidFinal = FlightState(
            icao24 = "395095",
            callsign = "AFR95CN",
            originCountry = "France",
            latitude = 48.9960,
            longitude = 2.6600,
            altitudeFeet = 1550,
            groundSpeedKnots = 146,
            headingDeg = 264f,
            verticalRateFpm = -650,
            onGround = false
        )
        val mlatSpikePacket = afr95cnValidFinal.copy(
            altitudeFeet = 1475,
            groundSpeedKnots = 418,
            headingDeg = 74f,
            verticalRateFpm = -576
        )
        val sanitized = com.ren.worldflighttracker.data.FlightDataParser.sanitizeLowAltitudeMlatSpike(
            previous = afr95cnValidFinal,
            incoming = mlatSpikePacket
        )
        assertEquals("Impossible 418 kt low-altitude MLAT spike must preserve valid approach speed", 146, sanitized.groundSpeedKnots)
        assertEquals("180°-flipped MLAT heading spike must preserve valid approach heading", 264f, sanitized.headingDeg, 0.1f)
    }

    @Test
    fun zoomAndPanAnchored_keepsCursorAndPinchCentroidPinnedWithZeroMercatorDrift() {
        val canvasW = 1280f
        val canvasH = 800f
        // Start from global/regional view and place cursor off-center at (215f, 148f)
        var vp = MapViewport(centerLat = -25.0, centerLon = 135.0, zoom = 2.4f)
        val cursorX = 215f
        val cursorY = 148f
        val targetGeoUnderCursor = FlightGeodesic.screenOffsetToLatLon(cursorX, cursorY, vp, canvasW, canvasH)

        // 1) Multi-step cursor-anchored zoom in (all the way to runway scale) & zoom back out:
        //    the exact geographic spot under the cursor MUST remain at (215.0, 148.0) within < 0.08 px!
        for (nextZ in listOf(4.2f, 18.0f, 140.0f, 1800.0f, 5200.0f, 320.0f, 9.5f)) {
            vp = FlightGeodesic.zoomAndPanAnchored(
                viewport = vp,
                targetZoom = nextZ,
                anchorXPx = cursorX,
                anchorYPx = cursorY,
                canvasWidthPx = canvasW,
                canvasHeightPx = canvasH
            )
            val (projX, projY) = FlightGeodesic.latLonToScreenOffset(
                targetGeoUnderCursor.latitude,
                targetGeoUnderCursor.longitude,
                vp,
                canvasW,
                canvasH
            )
            assertEquals("Cursor X must stay locked at zoom=$nextZ", cursorX, projX, 0.08f)
            assertEquals("Cursor Y must stay locked (zero Mercator drift!) at zoom=$nextZ", cursorY, projY, 0.08f)
        }

        // 2) Simultaneous 2-finger pinch + pan across the ±180° Pacific antimeridian!
        val pacificVp = MapViewport(centerLat = 21.3, centerLon = 178.5, zoom = 6.0f)
        val prevPinch = 910f to 590f
        val currPinch = 945f to 562f
        val pinchedIslandGeo = FlightGeodesic.screenOffsetToLatLon(
            prevPinch.first,
            prevPinch.second,
            pacificVp,
            canvasW,
            canvasH
        )
        val afterPinchVp = FlightGeodesic.zoomAndPanAnchored(
            viewport = pacificVp,
            targetZoom = pacificVp.zoom * 2.35f,
            anchorXPx = prevPinch.first,
            anchorYPx = prevPinch.second,
            targetXPx = currPinch.first,
            targetYPx = currPinch.second,
            canvasWidthPx = canvasW,
            canvasHeightPx = canvasH
        )
        val (islandX, islandY) = FlightGeodesic.latLonToScreenOffset(
            pinchedIslandGeo.latitude,
            pinchedIslandGeo.longitude,
            afterPinchVp,
            canvasW,
            canvasH
        )
        assertEquals(currPinch.first, islandX, 0.08f)
        assertEquals(currPinch.second, islandY, 0.08f)

        // 3) Zooming past MAX_ZOOM must clamp cleanly without sliding the map sideways toward the cursor
        val maxVp = MapViewport(centerLat = 35.5494, centerLon = 139.7798, zoom = FlightGeodesic.MAX_ZOOM)
        val clampedVp = FlightGeodesic.zoomAndPanAnchored(
            viewport = maxVp,
            targetZoom = FlightGeodesic.MAX_ZOOM * 2.0f,
            anchorXPx = 120f,
            anchorYPx = 90f,
            canvasWidthPx = canvasW,
            canvasHeightPx = canvasH
        )
        assertEquals(maxVp.centerLat, clampedVp.centerLat, 0.00001)
        assertEquals(maxVp.centerLon, clampedVp.centerLon, 0.00001)
    }

    @Test
    fun antipodalAndCoincidentGreatCircles_produceFiniteUnitSurfaceArcsWithoutCoreShortcut() {
        // 1) Non-equatorial exact antipodes: (35.0°N, 140.0°E) <-> (-35.0°S, -40.0°W)
        val antipodalSegments = FlightGeodesic.computeGreatCircleSegments(
            start = GeoPoint(35.0, 140.0),
            end = GeoPoint(-35.0, -40.0),
            steps = 72
        )
        val pts = antipodalSegments.flatten()
        assertTrue("Antipodal great-circle route must produce dense surface points", pts.size >= 60)
        assertTrue(
            "Every antipodal waypoint must be finite",
            pts.all { it.latitude.isFinite() && it.longitude.isFinite() }
        )

        var totalArcNm = 0.0
        for (seg in antipodalSegments) {
            for (i in 0 until seg.size - 1) {
                val stepNm = FlightGeodesic.haversineNm(
                    seg[i].latitude, seg[i].longitude,
                    seg[i + 1].latitude, seg[i + 1].longitude
                )
                assertTrue("Adjacent antipodal step must never jump across globe: $stepNm NM", stepNm < 450.0)
                totalArcNm += stepNm
            }
        }
        // Half circumference of Earth is ~10,800 NM (a chord through Earth's core collapse would distort step spacing)
        assertTrue("Half-Earth great circle must measure ~10,600..11,000 NM, got $totalArcNm", totalArcNm in 10500.0..11100.0)

        // 2) Coincident start == end must return finite points without 0/0 NaN
        val coincident = FlightGeodesic.computeGreatCircleSegments(
            start = GeoPoint(35.5494, 139.7798),
            end = GeoPoint(35.5494, 139.7798),
            steps = 20
        ).flatten()
        assertTrue(coincident.isNotEmpty())
        assertTrue(coincident.all { it.latitude.isFinite() && it.longitude.isFinite() })
    }

    @Test
    fun transpolarCruiseAndAntimeridianTrackConnector_preservesHighArcticWaypointsAndSplitsCleanly() {
        // 1) High-Arctic / transpolar flight above 85°N (Mercator tile cutoff must NOT clamp spherical aircraft physics!)
        val polarPose = FlightGeodesic.advanceGreatCirclePose(
            lat = 87.5,
            lon = 20.0,
            headingDeg = 0f,
            distanceNm = 90.0 // 1.5° due North -> 89.0°N
        )
        assertTrue("Transpolar aircraft must advance past 85°N up to ~89°N, got ${polarPose.latitude}", polarPose.latitude > 88.5)
        assertTrue(polarPose.longitude.isFinite() && polarPose.headingDeg.isFinite())

        val polarHistory = listOf(
            TrackPoint(1000L, 86.4, 20.0, 38000, 0f),
            TrackPoint(1060L, 87.8, 20.0, 38000, 0f)
        )
        val polarFlight = FlightState(
            icao24 = "461f73",
            callsign = "FIN73",
            originCountry = "Finland",
            latitude = 88.6,
            longitude = 20.0,
            altitudeFeet = 38000,
            groundSpeedKnots = 490,
            headingDeg = 0f,
            verticalRateFpm = 0,
            onGround = false,
            lastContactSec = 1120L
        )
        val mergedPolar = FlightGeodesic.mergeTraveledTrack(polarHistory, polarFlight)
        assertEquals(3, mergedPolar.size)
        assertTrue("High-Arctic 87.8°N waypoint must be preserved", mergedPolar[1].latitude > 87.5)

        // 2) Live pose crossing ±180° ahead of authoritative server track tip must split across antimeridian!
        val preAntimeridianSegments = listOf(
            listOf(GeoPoint(38.0, 179.40), GeoPoint(38.1, 179.92))
        )
        val postAntimeridianPose = com.ren.worldflighttracker.domain.geo.InterpolatedFlightPose(
            latitude = 38.2,
            longitude = -179.85,
            headingDeg = 82f
        )
        val connected = FlightGeodesic.connectAuthoritativeTrackToPose(
            segments = preAntimeridianSegments,
            pose = postAntimeridianPose,
            groundSpeedKnots = 510
        )
        assertTrue("Antimeridian pose connector must split into >= 2 segments", connected.size >= 2)
        for (seg in connected) {
            for (i in 0 until seg.size - 1) {
                val dLon = abs(seg[i + 1].longitude - seg[i].longitude)
                assertTrue("Connected track must never draw a full-width wrap line ($dLon°)", dLon < 90.0)
            }
        }
    }

    @Test
    fun parkedZeroKnotAircraftAndNegativeClockDelta_stayStationaryWithoutDriftOrSawtooth() {
        val parkedFlight = FlightState(
            icao24 = "860000",
            callsign = "ANA990",
            originCountry = "Japan",
            latitude = 35.5530,
            longitude = 139.7810,
            altitudeFeet = 0,
            groundSpeedKnots = 0,
            headingDeg = 142f,
            verticalRateFpm = 0,
            onGround = true,
            positionTimestampSec = 1_798_400_000L
        )
        var anchor = FlightKinematics.createOrUpdateAnchor(null, parkedFlight, nowMonoMs = 10_000L)
        for (step in 1..12) {
            val tMs = 10_000L + step * 5_000L
            anchor = FlightKinematics.createOrUpdateAnchor(anchor, parkedFlight, nowMonoMs = tMs)
            val pose = FlightKinematics.evaluatePose(anchor, nowMonoMs = tMs + 2_500L)
            val driftNm = FlightGeodesic.haversineNm(
                parkedFlight.latitude, parkedFlight.longitude,
                pose.latitude, pose.longitude
            )
            assertTrue("Parked 0 kt aircraft must remain stationary (drift=$driftNm NM)", driftNm < 0.002)
        }

        // Negative clock delta (out-of-order monotonic timestamp) must never produce NaN or runaway
        val backInTimePose = FlightKinematics.evaluatePose(anchor, nowMonoMs = 5_000L)
        assertTrue(backInTimePose.latitude.isFinite() && backInTimePose.longitude.isFinite())
        val refreshBackInTime = FlightKinematics.createOrUpdateAnchor(
            previousAnchor = anchor,
            newFlight = parkedFlight.copy(positionTimestampSec = 1_798_400_070L),
            nowMonoMs = 5_000L
        )
        val postBackPose = FlightKinematics.evaluatePose(refreshBackInTime, nowMonoMs = 5_500L)
        assertTrue(postBackPose.latitude.isFinite() && postBackPose.longitude.isFinite())
    }

    @Test
    fun equinoxSolarTerminatorAndDegenerateCanvasInputs_remainContinuousAndNaNSafe() {
        // Near-zero solar declination crossing equinox (-0.001° .. +0.001°) + degenerate steps <= 0
        for (decDeg in listOf(-0.005, -0.00002, 0.0, 0.00002, 0.005)) {
            val poly = SolarTerminator.computeTerminatorPolyline(GeoPoint(decDeg, 0.0), steps = 0)
            assertTrue("Degenerate steps=0 must clamp to >= 13 points", poly.size >= 13)
            assertTrue(poly.all { it.latitude.isFinite() && it.longitude.isFinite() })
            // At lon = +90° (90° East of subsolar lon 0°), cos(dLon) == 0 -> terminator must pass near equator (~0°), NOT flip to ±90°!
            val quarterIdx = poly.size / 4 // lon = -90°
            assertTrue(
                "Terminator at ±90° from subsolar at equinox must pass near equator (got ${poly[quarterIdx].latitude})",
                abs(poly[quarterIdx].latitude) < 5.0
            )
        }

        // Zero/NaN canvas dimensions and MIN_ZOOM pan safety
        val vp = MapViewport(centerLat = 35.5, centerLon = 139.8, zoom = FlightGeodesic.MIN_ZOOM)
        val (sx0, sy0) = FlightGeodesic.latLonToScreenOffset(35.5, 139.8, vp, 0f, 0f)
        assertTrue(sx0.isFinite() && sy0.isFinite())
        val geo0 = FlightGeodesic.screenOffsetToLatLon(Float.NaN, Float.POSITIVE_INFINITY, vp, 0f, 0f)
        assertTrue(geo0.latitude.isFinite() && geo0.longitude.isFinite())

        val pannedAtMinZoom = FlightGeodesic.zoomAndPanAnchored(
            viewport = vp,
            targetZoom = FlightGeodesic.MIN_ZOOM,
            anchorXPx = 300f,
            anchorYPx = 300f,
            targetXPx = 420f,
            targetYPx = 300f,
            canvasWidthPx = 800f,
            canvasHeightPx = 600f
        )
        assertEquals(FlightGeodesic.MIN_ZOOM, pannedAtMinZoom.zoom, 0.0001f)
        assertNotNull(pannedAtMinZoom)
        assertTrue("Panning at MIN_ZOOM must still move centerLon", abs(pannedAtMinZoom.centerLon - vp.centerLon) > 1.0)
    }
}
