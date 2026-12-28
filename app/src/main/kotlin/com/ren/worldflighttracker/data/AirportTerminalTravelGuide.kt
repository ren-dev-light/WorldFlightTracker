package com.ren.worldflighttracker.data

import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.AirportTerminalMobilityInfo
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Offline global airport terminal, security-to-gate walking time, inter-terminal shuttle/train
 * transfer guide, and IANA timezone resolver.
 *
 * Helps passengers and greeters plan realistic airport buffer times both on the day of travel
 * and when researching flights 1+ months ahead.
 */
object AirportTerminalTravelGuide {

    private data class HubTerminalSeed(
        val zoneId: String,
        val walkMin: Int,
        val terminalJa: String,
        val terminalEn: String,
        val transferJa: String,
        val transferEn: String
    )

    private val clockFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

    private val curatedHubGuides: Map<String, HubTerminalSeed> = mapOf(
        // Japan
        "RJTT" to HubTerminalSeed(
            zoneId = "Asia/Tokyo",
            walkMin = 14,
            terminalJa = "T1 (JAL・SKY・SFJ北) / T2 (ANA・ADO・SNJ・ANA国際一部) / T3 (国際線)",
            terminalEn = "T1 (JAL, Skymark) / T2 (ANA, AIRDO, Solaseed & select ANA Intl) / T3 (International)",
            transferJa = "無料連絡バス・モノレール・京急でターミナル間 約6〜12分",
            transferEn = "Free shuttle bus, Monorail, or Keikyu train between terminals (~6–12 min)"
        ),
        "RJAA" to HubTerminalSeed(
            zoneId = "Asia/Tokyo",
            walkMin = 18,
            terminalJa = "T1 南 (ANA・Star Alliance) / T1 北 (SkyTeam) / T2 (JAL・oneworld) / T3 (LCC)",
            terminalEn = "T1 South (ANA/Star) / T1 North (SkyTeam) / T2 (JAL/oneworld) / T3 (LCC)",
            transferJa = "無料連絡バスで約7〜12分（T2⇄T3は徒歩連絡通路 約7分も可）",
            transferEn = "Free terminal shuttle (~7–12 min); T2⇄T3 covered walkway (~7 min)"
        ),
        "RJBB" to HubTerminalSeed(
            zoneId = "Asia/Tokyo",
            walkMin = 16,
            terminalJa = "T1 (国際・国内主要航空会社・ウイングシャトル併設) / T2 (Peach・春秋等のLCC)",
            terminalEn = "T1 (Main Intl & Domestic + Wing Shuttle) / T2 (Peach & LCCs)",
            transferJa = "エアロプラザ発 無料連絡バスで T1⇄T2 約7〜10分",
            transferEn = "Free shuttle bus from Aeroplaza between T1 and T2 (~7–10 min)"
        ),
        "RJOO" to HubTerminalSeed(
            zoneId = "Asia/Tokyo",
            walkMin = 10,
            terminalJa = "南ターミナル (ANA・IBEX) / 北ターミナル (JAL・J-AIR・天草)",
            terminalEn = "South Terminal (ANA, IBEX) / North Terminal (JAL, J-AIR)",
            transferJa = "中央ブロック経由で南北ターミナル間 徒歩約4〜6分",
            transferEn = "Indoor walkway via Central Block (~4–6 min walk)"
        ),
        "RJFF" to HubTerminalSeed(
            zoneId = "Asia/Tokyo",
            walkMin = 11,
            terminalJa = "国内線ターミナル (地下鉄直結) / 国際線ターミナル",
            terminalEn = "Domestic Terminal (Subway direct) / International Terminal",
            transferJa = "国内線⇄国際線は無料連絡バスで約10〜15分",
            transferEn = "Free shuttle bus between Domestic and International terminals (~10–15 min)"
        ),
        "RJCC" to HubTerminalSeed(
            zoneId = "Asia/Tokyo",
            walkMin = 12,
            terminalJa = "国内線ターミナル (JR新千歳空港駅直結) / 国際線ターミナル",
            terminalEn = "Domestic Terminal (JR Station direct) / International Terminal",
            transferJa = "屋内連絡通路（スマイル・ロード）で徒歩約8〜10分",
            transferEn = "Indoor connecting corridor 'Smile Road' (~8–10 min walk)"
        ),
        "RJGG" to HubTerminalSeed(
            zoneId = "Asia/Tokyo",
            walkMin = 13,
            terminalJa = "T1 (主要国内・国際線) / T2 (LCC専用・長距離徒歩注意)",
            terminalEn = "T1 (Main Domestic & Intl) / T2 (LCC Terminal)",
            transferJa = "アクセスプラザから T2 保安検査場まで動く歩道経由で徒歩約10〜13分",
            transferEn = "Moving walkway from Access Plaza to T2 security (~10–13 min walk)"
        ),
        "ROAH" to HubTerminalSeed(
            zoneId = "Asia/Tokyo",
            walkMin = 11,
            terminalJa = "国内線・国際線連結ターミナル（ゆいレール那覇空港駅直結）",
            terminalEn = "Integrated Domestic & International Terminal (Yui Rail direct)",
            transferJa = "国内線⇄国際線エリア間は館内徒歩約5〜8分",
            transferEn = "Indoor walk between Domestic and International wings (~5–8 min)"
        ),
        // East & Southeast Asia / Oceania / Middle East
        "RKSI" to HubTerminalSeed(
            zoneId = "Asia/Seoul",
            walkMin = 18,
            terminalJa = "T1 (アシアナ・LCC・外航) + コンコース / T2 (大韓航空・SkyTeam)",
            terminalEn = "T1 (Asiana, LCCs, Star/oneworld + Concourse) / T2 (Korean Air, SkyTeam)",
            transferJa = "T1⇄T2は無料循環バスまたは空港鉄道(A'REX)で約15〜18分（コンコースはシャトル列車5分）",
            transferEn = "Shuttle train to Concourse (~5 min); A'REX or free bus T1⇄T2 (~15–18 min)"
        ),
        "RKSS" to HubTerminalSeed(
            zoneId = "Asia/Seoul",
            walkMin = 10,
            terminalJa = "国際線ターミナル（羽田・関西・松山・台北便等） / 国内線ターミナル",
            terminalEn = "International Terminal (Haneda/Kansai/Songshan shuttles) / Domestic Terminal",
            transferJa = "無料循環バスまたは地下連絡通路（徒歩約10分）",
            transferEn = "Free shuttle bus or underground walkway (~10 min walk)"
        ),
        "RCTP" to HubTerminalSeed(
            zoneId = "Asia/Taipei",
            walkMin = 15,
            terminalJa = "T1 (チャイナエアライン一部・キャセイ・LCC) / T2 (エバー航空・ANA・JAL・スターラックス一部)",
            terminalEn = "T1 (Cathay, LCCs, select CI) / T2 (EVA Air, ANA, JAL, STARLUX)",
            transferJa = "スカイトレイン（無料新交通）または桃園MRTで T1⇄T2 約3〜5分",
            transferEn = "Free Skytrain or Airport MRT between T1 and T2 (~3–5 min)"
        ),
        "VHHH" to HubTerminalSeed(
            zoneId = "Asia/Hong_Kong",
            walkMin = 18,
            terminalJa = "T1 メインビル＋スカイブリッジ北サテライト・ミッドフィールド（キャセイ・JAL・ANA等）",
            terminalEn = "T1 Main + SkyBridge Satellite & Midfield Concourse (Cathay, JAL, ANA)",
            transferJa = "遠方ゲート(201〜230番等)は地下APMシャトル列車を含む約12〜18分を見込んでください",
            transferEn = "Allow 12–18 min via underground APM train for Midfield gates (201–230)"
        ),
        "WSSS" to HubTerminalSeed(
            zoneId = "Asia/Singapore",
            walkMin = 16,
            terminalJa = "T1 (JAL・カンタス等) / T2 (ANA・シンガポール航空一部) / T3 (SQ長距離) / T4 (LCC・キャセイ) ※各ゲート前保安検査",
            terminalEn = "T1 (JAL, Qantas) / T2 (ANA, SQ regional) / T3 (SQ long-haul) / T4 (Cathay, LCCs) · Gate-level security",
            transferJa = "T1⇄T2⇄T3は無料Skytrainで約4分、T4へは無料シャトルバスで約10分（各搭乗口で保安検査あり）",
            transferEn = "Free Skytrain T1–T2–T3 (~4 min); shuttle bus to T4 (~10 min); security is right at each gate"
        ),
        "VTBS" to HubTerminalSeed(
            zoneId = "Asia/Bangkok",
            walkMin = 20,
            terminalJa = "メインターミナル (コンコースA〜G) ＋ SAT-1 サテライト (S101〜S128)",
            terminalEn = "Main Terminal (Concourses A–G) + SAT-1 Satellite (Gates S101–S128)",
            transferJa = "SAT-1サテライト発着便は地下APM自動列車利用のため保安検査後15〜20分の余裕推奨",
            transferEn = "Allow 15–20 min post-security via underground APM train for SAT-1 gates"
        ),
        "ZBAA" to HubTerminalSeed(
            zoneId = "Asia/Shanghai",
            walkMin = 19,
            terminalJa = "T2 (SkyTeam・海南航空等) / T3 (中国国際航空・ANA・JAL・Star/oneworld)",
            terminalEn = "T2 (SkyTeam, Hainan) / T3 (Air China, ANA, JAL, Star/oneworld)",
            transferJa = "T3国際線(T3-E)は館内APM列車乗車あり（約12〜18分）、T2⇄T3は無料シャトルバス約15分",
            transferEn = "T3-E Intl uses an internal APM train (~12–18 min); T2⇄T3 free shuttle (~15 min)"
        ),
        "ZSPD" to HubTerminalSeed(
            zoneId = "Asia/Shanghai",
            walkMin = 18,
            terminalJa = "T1 + S1 (中国東方・JAL・SkyTeam) / T2 + S2 (中国国際・ANA・Star Alliance)",
            terminalEn = "T1+S1 (China Eastern, JAL) / T2+S2 (Air China, ANA, Star Alliance)",
            transferJa = "T1⇄T2は中央連絡通路で徒歩約10分（サテライトS1/S2へは地下MRTで約3分）",
            transferEn = "Central walkway T1⇄T2 (~10 min); underground MRT to S1/S2 satellites (~3 min)"
        ),
        "YSSY" to HubTerminalSeed(
            zoneId = "Australia/Sydney",
            walkMin = 14,
            terminalJa = "T1 (国際線) / T2 (国内線 Virgin・Jetstar) / T3 (カンタス国内線)",
            terminalEn = "T1 (International) / T2 (Domestic Virgin, Jetstar) / T3 (Qantas Domestic)",
            transferJa = "T1(国際)⇄T2/T3(国内)は滑走路を挟むためT-BusまたはAirport Link鉄道で約12〜20分",
            transferEn = "T1 Intl is across the airfield from T2/T3 Domestic: allow 12–20 min via T-Bus or train"
        ),
        "YMML" to HubTerminalSeed(
            zoneId = "Australia/Melbourne",
            walkMin = 13,
            terminalJa = "T1 (カンタス国内) / T2 (国際線) / T3 (Virgin国内) / T4 (Jetstar・LCC) ※全棟一体接続",
            terminalEn = "T1 (Qantas Dom) / T2 (International) / T3 (Virgin Dom) / T4 (Jetstar/LCC) · Connected complex",
            transferJa = "T1〜T4すべて徒歩で屋内・屋根付き通路移動が可能（約5〜12分）",
            transferEn = "All terminals T1–T4 are connected on foot (~5–12 min walk)"
        ),
        "OMDB" to HubTerminalSeed(
            zoneId = "Asia/Dubai",
            walkMin = 22,
            terminalJa = "T1 (外航各社 Concourse D) / T2 (flydubai等) / T3 (エミレーツ航空専用 Concourse A・B・C)",
            terminalEn = "T1 (Foreign carriers · Concourse D) / T2 (flydubai) / T3 (Emirates · Concourses A/B/C)",
            transferJa = "T3 Concourse Aへは館内空港列車利用（最大20分）、T1⇄T3乗継は連絡バス約20〜25分",
            transferEn = "Concourse A uses an internal train (~15–20 min); T1⇄T3 airside bus (~20–25 min)"
        ),
        "OTHH" to HubTerminalSeed(
            zoneId = "Asia/Qatar",
            walkMin = 18,
            terminalJa = "単一巨大ターミナル (Concourse A・B・C・D・E + The Orchard)",
            terminalEn = "Single Mega-Terminal (Concourses A–E & The Orchard)",
            transferJa = "コンコースA/B⇄C/D/Eは館内シャトル列車利用で端まで約10〜16分",
            transferEn = "Indoor passenger train links South (A/B) and North (C/D/E) nodes (~10–16 min)"
        ),
        "LTFM" to HubTerminalSeed(
            zoneId = "Europe/Istanbul",
            walkMin = 22,
            terminalJa = "単一巨大ターミナル（ピアA・B・D・F国際線 ／ ピアG国内線）※徒歩距離が非常に長い空港",
            terminalEn = "Single Mega-Terminal (Piers A, B, D, F Intl / Pier G Domestic) · Long walking distances",
            transferJa = "中央パスポート審査から端のゲートまで動く歩道でも徒歩15〜22分を見込んでください",
            transferEn = "Allow 15–22 min on moving walkways from central passport control to outer pier gates"
        ),
        // Europe
        "EGLL" to HubTerminalSeed(
            zoneId = "Europe/London",
            walkMin = 19,
            terminalJa = "T2 (ANA・Star Alliance) / T3 (JAL・oneworld一部・Virgin) / T4 (SkyTeam等) / T5 (BA本拠地)",
            terminalEn = "T2 (ANA, Star Alliance) / T3 (JAL, Virgin, select oneworld) / T4 (SkyTeam) / T5 (British Airways)",
            transferJa = "T2⇄T3は地下徒歩約10分、T4・T5へは無料鉄道/エリザベス線・乗継バスで約15〜25分",
            transferEn = "T2⇄T3 underground walk (~10 min); free train/Flight Connections bus to T4/T5 (~15–25 min)"
        ),
        "LFPG" to HubTerminalSeed(
            zoneId = "Europe/Paris",
            walkMin = 20,
            terminalJa = "T1 (ANA・Star Alliance) / T2A-2G (エールフランス・JALは主に2E) / T3 (LCC)",
            terminalEn = "T1 (ANA, Star Alliance) / T2A–2G (Air France, JAL mainly 2E) / T3 (LCC)",
            transferJa = "無料自動列車 CDGVAL で T1⇄T3⇄T2 約8分（2EのHall K/L/M間は館内LISAシャトル列車約4分）",
            transferEn = "Free CDGVAL train links T1–T3–T2 (~8 min); LISA train connects T2E Halls K/L/M (~4 min)"
        ),
        "EDDF" to HubTerminalSeed(
            zoneId = "Europe/Berlin",
            walkMin = 19,
            terminalJa = "T1 (ルフトハンザ・ANA・Star Alliance: A/B/C/Zゲート) / T2 (JAL・oneworld・SkyTeam: D/Eゲート)",
            terminalEn = "T1 (Lufthansa, ANA, Star Alliance · Pier A/B/C/Z) / T2 (JAL, oneworld, SkyTeam · Pier D/E)",
            transferJa = "無料モノレール SkyLine または連絡バスで T1⇄T2 約5〜10分",
            transferEn = "Free SkyLine monorail or shuttle bus between T1 and T2 (~5–10 min)"
        ),
        "EHAM" to HubTerminalSeed(
            zoneId = "Europe/Amsterdam",
            walkMin = 18,
            terminalJa = "単一ワンルーフターミナル（シェンゲンB/C/D一部・非シェンゲンD/E/F/G/Hピア）",
            terminalEn = "Single One-Roof Terminal (Schengen Piers B/C/D · Non-Schengen Piers D/E/F/G/H)",
            transferJa = "全ゲートが同一建物内で徒歩連絡（端のG/Hピアまで最大15〜18分）",
            transferEn = "All piers under one roof; allow 15–18 min walk to outer G/H/M gates"
        ),
        "LSZH" to HubTerminalSeed(
            zoneId = "Europe/Zurich",
            walkMin = 14,
            terminalJa = "Gates A/B/D (メインターミナル直結) / Gates E (長距離国際線ミッドフィールド)",
            terminalEn = "Gates A/B/D (Main Airside Center) / Gates E (Midfield Long-Haul Dock)",
            transferJa = "非シェンゲン長距離便の Eゲートへは地下自動列車 Skymetro で約3分（審査込み12〜15分）",
            transferEn = "Underground Skymetro train to Dock E takes ~3 min (allow 12–15 min with passport check)"
        ),
        // North America
        "KJFK" to HubTerminalSeed(
            zoneId = "America/New_York",
            walkMin = 16,
            terminalJa = "T1 (外航各社) / T4 (Delta・国際多数) / T5 (JetBlue) / T7 (ANA等) / T8 (AA・JAL・BA)",
            terminalEn = "T1 (Intl carriers) / T4 (Delta & Intl) / T5 (JetBlue) / T7 (ANA, etc.) / T8 (AA, JAL, BA)",
            transferJa = "無料環状鉄道 AirTrain JFK で全ターミナル間 約5〜12分（乗継時は再保安検査あり）",
            transferEn = "Free AirTrain JFK loop connects all terminals in ~5–12 min (re-clears TSA on transfer)"
        ),
        "KLAX" to HubTerminalSeed(
            zoneId = "America/Los_Angeles",
            walkMin = 17,
            terminalJa = "T1〜T8 ＋ TBIT トム・ブラッドレー国際線ターミナル（ANA・JAL・外航主力）※制限区域内全棟徒歩連結",
            terminalEn = "T1–T8 + Tom Bradley Intl Terminal (TBIT · ANA, JAL, major Intl) · Airside walkways connected",
            transferJa = "保安検査後の制限区域内通路で TBIT⇄T4〜T8・T1〜T3 へ再検査なし徒歩移動可（10〜20分）",
            transferEn = "Airside post-security walkways now connect T1–T3, TBIT, and T4–T8 without re-clearing TSA (10–20 min)"
        ),
        "KONT" to HubTerminalSeed(
            zoneId = "America/Los_Angeles",
            walkMin = 9,
            terminalJa = "T2 (Delta・United・Alaska・JetBlue・China Airlines) / T4 (American・Southwest・Frontier)",
            terminalEn = "T2 (Delta, United, Alaska, JetBlue, China Airlines) / T4 (American, Southwest, Frontier)",
            transferJa = "T2⇄T4は無料循環シャトルバスで約4〜6分（保安検査〜搭乗口まで短距離で移動しやすい構造）",
            transferEn = "Free terminal shuttle links T2 and T4 (~4–6 min); compact single-pier concourses"
        ),
        "KSFO" to HubTerminalSeed(
            zoneId = "America/Los_Angeles",
            walkMin = 15,
            terminalJa = "国際線ターミナル A・G (ANA=G / JAL=A) / 国内線 T1 (Harvey Milk) / T2 / T3 (United)",
            terminalEn = "Intl Terminal Boarding Areas A & G (JAL=A, ANA=G) / Domestic T1, T2, T3 (United)",
            transferJa = "AirTrain（無料）および保安検査後の制限区域内連絡通路で全ターミナル連結（徒歩8〜16分）",
            transferEn = "Free AirTrain plus full post-security airside walkways linking all terminals (~8–16 min)"
        ),
        "KORD" to HubTerminalSeed(
            zoneId = "America/Chicago",
            walkMin = 19,
            terminalJa = "T1 (United・ANA出発) / T2 / T3 (American・JAL出発) / T5 (国際線到着＆Delta・外航)",
            terminalEn = "T1 (United, ANA dep) / T2 / T3 (American, JAL dep) / T5 (All Intl arrivals, Delta & foreign carriers)",
            transferJa = "国際線到着(T5)から国内線(T1〜T3)乗継は無料自動列車 ATS で約7〜10分＋TSA再検査",
            transferEn = "Free ATS train links Intl Arrivals (T5) with Domestic T1–T3 in ~7–10 min + TSA re-screening"
        ),
        "KATL" to HubTerminalSeed(
            zoneId = "America/New_York",
            walkMin = 17,
            terminalJa = "国内線ターミナル ＋ コンコース T・A・B・C・D・E ＋ F (国際線ターミナル)",
            terminalEn = "Domestic Terminal + Parallel Concourses T, A, B, C, D, E & Intl Concourse F",
            transferJa = "地下高速列車 Plane Train で全コンコース(T〜F)間を制限区域内のまま約3〜8分で直結",
            transferEn = "Underground Plane Train connects Concourses T through F airside in ~3–8 min"
        ),
        "KSEA" to HubTerminalSeed(
            zoneId = "America/Los_Angeles",
            walkMin = 15,
            terminalJa = "メインターミナル (A〜D) ＋ 北サテライト(N) ＋ 南サテライト(S: 国際線 ANA・JAL・Delta等)",
            terminalEn = "Central Terminal (A–D) + North (N) & South (S: International ANA, JAL, Delta) Satellites",
            transferJa = "制限区域内の地下列車 SEA Underground で全コンコース・N/Sサテライト間 約3〜7分",
            transferEn = "Airside SEA Underground loop train connects all concourses and N/S satellites (~3–7 min)"
        ),
        "KDFW" to HubTerminalSeed(
            zoneId = "America/Chicago",
            walkMin = 16,
            terminalJa = "ターミナル A・B・C・D (国際線 JAL・AA長距離等)・E",
            terminalEn = "Terminals A, B, C, D (International, JAL & AA flagship), and E",
            transferJa = "制限区域内の高架自動列車 Skylink で全5ターミナル間を平均5〜9分で連絡",
            transferEn = "Airside Skylink train connects all 5 terminals with ~5–9 min ride times"
        ),
        "PHNL" to HubTerminalSeed(
            zoneId = "Pacific/Honolulu",
            walkMin = 15,
            terminalJa = "T1 (ハワイアン航空) / T2 (国際線 JAL・ANA・米本土主要各社) / T3 (Mokulele)",
            terminalEn = "T1 (Hawaiian Airlines) / T2 (International JAL, ANA & US Mainland) / T3 (Commuter)",
            transferJa = "T1⇄T2は保安検査後の通路およびWiki Wikiシャトルで約8〜15分",
            transferEn = "Connected airside between T1 and T2 on foot or via Wiki Wiki shuttle (~8–15 min)"
        ),
        "CYYZ" to HubTerminalSeed(
            zoneId = "America/Toronto",
            walkMin = 17,
            terminalJa = "T1 (エア・カナダ・Star Alliance) / T3 (WestJet・oneworld・SkyTeam)",
            terminalEn = "T1 (Air Canada, Star Alliance) / T3 (WestJet, oneworld, SkyTeam)",
            transferJa = "無料自動列車 Terminal Link で T1⇄T3 約4分",
            transferEn = "Free Terminal Link train connects T1 and T3 in ~4 min"
        ),
        "CYVR" to HubTerminalSeed(
            zoneId = "America/Vancouver",
            walkMin = 14,
            terminalJa = "単一メインターミナル（国際線Dピア・米国線Eピア・国内線A/B/Cピア連結）",
            terminalEn = "Single Main Terminal (Domestic Piers A–C, Intl Pier D, US Transborder Pier E)",
            transferJa = "全ピア同一建物内で徒歩乗継（米国線乗継時は館内で米国事前入国審査 Preclearance あり）",
            transferEn = "All piers under one roof (~6–14 min walk; US-bound connections clear US CBP Preclearance on-site)"
        )
    )

    private val singleZoneByCountry: Map<String, String> = mapOf(
        "JP" to "Asia/Tokyo",
        "KR" to "Asia/Seoul",
        "TW" to "Asia/Taipei",
        "HK" to "Asia/Hong_Kong",
        "MO" to "Asia/Macau",
        "CN" to "Asia/Shanghai",
        "SG" to "Asia/Singapore",
        "MY" to "Asia/Kuala_Lumpur",
        "PH" to "Asia/Manila",
        "TH" to "Asia/Bangkok",
        "VN" to "Asia/Ho_Chi_Minh",
        "KH" to "Asia/Phnom_Penh",
        "LA" to "Asia/Vientiane",
        "MM" to "Asia/Yangon",
        "IN" to "Asia/Kolkata",
        "LK" to "Asia/Colombo",
        "NP" to "Asia/Kathmandu",
        "PK" to "Asia/Karachi",
        "BD" to "Asia/Dhaka",
        "AE" to "Asia/Dubai",
        "OM" to "Asia/Muscat",
        "QA" to "Asia/Qatar",
        "SA" to "Asia/Riyadh",
        "KW" to "Asia/Kuwait",
        "BH" to "Asia/Bahrain",
        "IL" to "Asia/Jerusalem",
        "JO" to "Asia/Amman",
        "TR" to "Europe/Istanbul",
        "GR" to "Europe/Athens",
        "FI" to "Europe/Helsinki",
        "RO" to "Europe/Bucharest",
        "EG" to "Africa/Cairo",
        "ZA" to "Africa/Johannesburg",
        "KE" to "Africa/Nairobi",
        "ET" to "Africa/Addis_Ababa",
        "MA" to "Africa/Casablanca",
        "GB" to "Europe/London",
        "IE" to "Europe/Dublin",
        "PT" to "Europe/Lisbon",
        "IS" to "Atlantic/Reykjavik",
        "FR" to "Europe/Paris",
        "DE" to "Europe/Berlin",
        "NL" to "Europe/Amsterdam",
        "BE" to "Europe/Brussels",
        "LU" to "Europe/Luxembourg",
        "CH" to "Europe/Zurich",
        "AT" to "Europe/Vienna",
        "IT" to "Europe/Rome",
        "ES" to "Europe/Madrid",
        "DK" to "Europe/Copenhagen",
        "NO" to "Europe/Oslo",
        "SE" to "Europe/Stockholm",
        "PL" to "Europe/Warsaw",
        "CZ" to "Europe/Prague",
        "HU" to "Europe/Budapest",
        "NZ" to "Pacific/Auckland",
        "FJ" to "Pacific/Fiji",
        "GU" to "Pacific/Guam",
        "AR" to "America/Argentina/Buenos_Aires",
        "CL" to "America/Santiago",
        "PE" to "America/Lima",
        "CO" to "America/Bogota",
        "PA" to "America/Panama"
    )

    /**
     * Resolves an accurate IANA [ZoneId] for any of the ~5,800 global airports in [WorldAirportCatalog],
     * handling multi-timezone nations (`US`, `CA`, `AU`, `BR`, `MX`, `ID`, `RU`) via ICAO prefix and longitude.
     */
    fun resolveZoneId(airport: AirportHub): ZoneId {
        val icao = airport.icao.uppercase(Locale.US)
        curatedHubGuides[icao]?.zoneId?.let { id ->
            runCatching { return ZoneId.of(id) }
        }

        val cc = airport.countryCode.uppercase(Locale.US)
        singleZoneByCountry[cc]?.let { id ->
            runCatching { return ZoneId.of(id) }
        }

        val lon = airport.longitude
        val lat = airport.latitude
        val multiCountryId = when (cc) {
            "US" -> when {
                icao.startsWith("PH") -> "Pacific/Honolulu"
                icao.startsWith("PA") -> "America/Anchorage"
                icao.startsWith("PG") -> "Pacific/Guam"
                icao.startsWith("TJ") -> "America/Puerto_Rico"
                lon < -114.2 -> "America/Los_Angeles"
                lon < -101.5 -> if (lat in 31.3..37.0 && lon in -114.8..-109.0) "America/Phoenix" else "America/Denver"
                lon < -85.5 -> "America/Chicago"
                else -> "America/New_York"
            }
            "CA" -> when {
                lon < -120.0 -> "America/Vancouver"
                lon < -109.0 -> "America/Edmonton"
                lon < -90.0 -> "America/Winnipeg"
                lon < -63.8 -> "America/Toronto"
                lon < -58.0 -> "America/Halifax"
                else -> "America/St_Johns"
            }
            "AU" -> when {
                lon < 129.0 -> "Australia/Perth"
                lon < 141.0 -> if (lat > -26.0) "Australia/Darwin" else "Australia/Adelaide"
                else -> if (lat > -29.0) "Australia/Brisbane" else "Australia/Sydney"
            }
            "ID" -> when {
                lon < 115.0 -> "Asia/Jakarta"
                lon < 129.0 -> "Asia/Makassar"
                else -> "Asia/Jayapura"
            }
            "MX" -> when {
                lon < -111.0 -> "America/Tijuana"
                lon < -104.5 -> "America/Mazatlan"
                lon > -88.5 -> "America/Cancun"
                else -> "America/Mexico_City"
            }
            "BR" -> if (lon < -58.0) "America/Manaus" else "America/Sao_Paulo"
            "RU" -> when {
                lon < 48.0 -> "Europe/Moscow"
                lon < 68.0 -> "Asia/Yekaterinburg"
                lon < 90.0 -> "Asia/Krasnoyarsk"
                lon < 120.0 -> "Asia/Irkutsk"
                else -> "Asia/Vladivostok"
            }
            else -> null
        }
        if (multiCountryId != null) {
            runCatching { return ZoneId.of(multiCountryId) }
        }

        // Universal solar-meridian whole-hour fallback for smaller island / regional states
        val approxHours = (lon / 15.0).roundToInt().coerceIn(-12, 14)
        return ZoneOffset.ofHours(approxHours)
    }

    /**
     * Builds a complete [AirportTerminalMobilityInfo] profile for [airport] evaluated at [nowEpochSec].
     */
    fun buildMobilityInfo(
        airport: AirportHub,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): AirportTerminalMobilityInfo {
        val instant = Instant.ofEpochSecond(nowEpochSec)
        val zone = resolveZoneId(airport)
        val zonedNow = instant.atZone(zone)
        val offsetSec = zonedNow.offset.totalSeconds
        val offsetLabel = formatUtcOffset(offsetSec)
        val clockStr = clockFormatter.format(zonedNow)
        val icao = airport.icao.uppercase(Locale.US)
        val curated = curatedHubGuides[icao]

        if (curated != null) {
            return AirportTerminalMobilityInfo(
                airportIcao = icao,
                airportDisplayJa = airport.displayNameWithCodes(com.ren.worldflighttracker.domain.model.UiLanguage.JA),
                airportDisplayEn = airport.displayNameWithCodes(com.ren.worldflighttracker.domain.model.UiLanguage.EN),
                zoneIdId = zone.id,
                utcOffsetLabel = offsetLabel,
                currentLocalClockHHmm = clockStr,
                terminalSummaryJa = curated.terminalJa,
                terminalSummaryEn = curated.terminalEn,
                securityToFarGateWalkMin = curated.walkMin,
                interTerminalTransferJa = curated.transferJa,
                interTerminalTransferEn = curated.transferEn,
                isCuratedHubData = true
            )
        }

        val runwayCount = WorldAirportCatalog.runwaysForAirport(icao).size
        val estimatedWalkMin = when {
            airport.tier >= 4 || runwayCount >= 3 -> 15
            airport.tier == 3 || runwayCount == 2 -> 10
            else -> 6
        }
        val sizeSummaryJa = when {
            airport.tier >= 4 -> "大規模国際ハブ空港（複数コンコース構成）"
            airport.tier == 3 -> "主要幹線空港（国内・地域国際線ターミナル）"
            else -> "地方・コンパクト空港（保安検査場から搭乗口まで短距離）"
        }
        val sizeSummaryEn = when {
            airport.tier >= 4 -> "Major international hub (multi-concourse layout)"
            airport.tier == 3 -> "Primary regional/commercial airport"
            else -> "Compact regional terminal (short walk from security to gates)"
        }
        val fallbackTransferJa = if (airport.tier >= 4) {
            "複数ターミナル運用の場合は連絡移動に約10〜15分の余裕を推奨（空港規模からの目安）"
        } else {
            "原則単一または隣接ターミナル構成（館内徒歩約5〜8分・空港規模からの目安）"
        }
        val fallbackTransferEn = if (airport.tier >= 4) {
            "Allow ~10–15 min buffer if transferring between terminals (airport-tier estimate)"
        } else {
            "Single or adjacent terminal layout (~5–8 min indoor walk · airport-tier estimate)"
        }

        return AirportTerminalMobilityInfo(
            airportIcao = icao,
            airportDisplayJa = airport.displayNameWithCodes(com.ren.worldflighttracker.domain.model.UiLanguage.JA),
            airportDisplayEn = airport.displayNameWithCodes(com.ren.worldflighttracker.domain.model.UiLanguage.EN),
            zoneIdId = zone.id,
            utcOffsetLabel = offsetLabel,
            currentLocalClockHHmm = clockStr,
            terminalSummaryJa = sizeSummaryJa,
            terminalSummaryEn = sizeSummaryEn,
            securityToFarGateWalkMin = estimatedWalkMin,
            interTerminalTransferJa = fallbackTransferJa,
            interTerminalTransferEn = fallbackTransferEn,
            isCuratedHubData = false
        )
    }

    /**
     * Computes bilingual timezone difference labels between [origin] and [destination] at [nowEpochSec].
     */
    fun formatTimeDifference(
        origin: AirportHub?,
        destination: AirportHub?,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): Pair<String, String>? {
        if (origin == null || destination == null) return null
        val instant = Instant.ofEpochSecond(nowEpochSec)
        val origZone = resolveZoneId(origin)
        val destZone = resolveZoneId(destination)
        val origSec = instant.atZone(origZone).offset.totalSeconds
        val destSec = instant.atZone(destZone).offset.totalSeconds
        val diffMin = (destSec - origSec) / 60
        val origUtc = formatUtcOffset(origSec)
        val destUtc = formatUtcOffset(destSec)

        if (diffMin == 0) {
            return "時差なし ($origUtc)" to "No time difference ($origUtc)"
        }
        val sign = if (diffMin > 0) "+" else "-"
        val absMin = abs(diffMin)
        val hours = absMin / 60
        val remMin = absMin % 60
        val diffJa = if (remMin == 0) "${sign}${hours}時間" else "${sign}${hours}時間${remMin}分"
        val diffEn = if (remMin == 0) "${sign}${hours}h" else "${sign}${hours}h ${remMin}m"
        return "時差 $diffJa (出発 $origUtc → 到着 $destUtc)" to
            "Time diff $diffEn (Origin $origUtc → Dest $destUtc)"
    }

    private fun formatUtcOffset(offsetSeconds: Int): String {
        if (offsetSeconds == 0) return "UTC±0"
        val sign = if (offsetSeconds > 0) "+" else "-"
        val absMin = abs(offsetSeconds) / 60
        val h = absMin / 60
        val m = absMin % 60
        return if (m == 0) "UTC$sign$h" else String.format(Locale.US, "UTC%s%d:%02d", sign, h, m)
    }
}
