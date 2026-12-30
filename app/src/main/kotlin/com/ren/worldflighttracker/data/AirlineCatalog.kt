package com.ren.worldflighttracker.data

import com.ren.worldflighttracker.domain.model.UiLanguage
import java.util.Locale

data class AirlineProfile(
    val code: String,
    val nameJa: String,
    val nameEn: String
) {
    val displayLabel: String
        get() = displayLabel(UiLanguage.JA)

    fun name(lang: UiLanguage): String =
        if (lang == UiLanguage.EN) nameEn else nameJa

    fun displayLabel(lang: UiLanguage): String = when (lang) {
        UiLanguage.JA -> if (nameJa == nameEn) "$nameJa ($code)" else "$nameJa ($nameEn)"
        UiLanguage.EN -> if (nameEn.equals(code, ignoreCase = true) || code == "GA") {
            nameEn
        } else {
            "$nameEn ($code)"
        }
    }
}

/**
 * Resolves 3-letter ICAO (and 2-letter IATA) callsign prefixes to Japanese & English airline names.
 */
object AirlineCatalog {

    private val airlinesByPrefix: Map<String, AirlineProfile> = listOf(
        // Japan
        AirlineProfile("ANA", "全日本空輸", "ANA"),
        AirlineProfile("NH", "全日本空輸", "ANA"),
        AirlineProfile("AKX", "ANAウイングス", "ANA Wings"),
        AirlineProfile("AJX", "エアージャパン", "Air Japan"),
        AirlineProfile("JAL", "日本航空", "JAL"),
        AirlineProfile("JL", "日本航空", "JAL"),
        AirlineProfile("JTA", "日本トランスオーシャン航空", "JTA"),
        AirlineProfile("NU", "日本トランスオーシャン航空", "JTA"),
        AirlineProfile("JAC", "日本エアコミューター", "JAC"),
        AirlineProfile("JC", "日本エアコミューター", "JAC"),
        AirlineProfile("JAR", "ジェイエア", "J-AIR"),
        AirlineProfile("RAC", "琉球エアーコミューター", "RAC"),
        AirlineProfile("HAC", "北海道エアシステム", "HAC"),
        AirlineProfile("SKY", "スカイマーク", "Skymark"),
        AirlineProfile("BC", "スカイマーク", "Skymark"),
        AirlineProfile("ADO", "AIRDO (エア・ドゥ)", "AIRDO"),
        AirlineProfile("HD", "AIRDO (エア・ドゥ)", "AIRDO"),
        AirlineProfile("SFJ", "スターフライヤー", "StarFlyer"),
        AirlineProfile("7G", "スターフライヤー", "StarFlyer"),
        AirlineProfile("SNJ", "ソラシドエア", "Solaseed Air"),
        AirlineProfile("6J", "ソラシドエア", "Solaseed Air"),
        AirlineProfile("APJ", "Peach (ピーチ)", "Peach Aviation"),
        AirlineProfile("MM", "Peach (ピーチ)", "Peach Aviation"),
        AirlineProfile("JJP", "ジェットスター・ジャパン", "Jetstar Japan"),
        AirlineProfile("GK", "ジェットスター・ジャパン", "Jetstar Japan"),
        AirlineProfile("TZP", "ZIPAIR Tokyo", "ZIPAIR"),
        AirlineProfile("ZG", "ZIPAIR Tokyo", "ZIPAIR"),
        AirlineProfile("SJO", "スプリング・ジャパン", "Spring Japan"),
        AirlineProfile("IJ", "スプリング・ジャパン", "Spring Japan"),
        AirlineProfile("FDA", "フジドリームエアラインズ", "FDA"),
        AirlineProfile("JH", "フジドリームエアラインズ", "FDA"),
        AirlineProfile("IBX", "アイベックスエアラインズ", "IBEX"),
        AirlineProfile("FW", "アイベックスエアラインズ", "IBEX"),
        AirlineProfile("NCA", "日本貨物航空", "Nippon Cargo"),
        AirlineProfile("ORC", "オリエンタルエアブリッジ", "ORC"),
        AirlineProfile("AMX", "アエロメヒコ航空", "Aeromexico"), // Note:天草エアラインはMZ/AHX
        AirlineProfile("AHX", "天草エアライン", "Amakusa Airlines"),
        AirlineProfile("TOK", "トキエア", "TOKI AIR"),

        // South Korea
        AirlineProfile("KAL", "大韓航空", "Korean Air"),
        AirlineProfile("KE", "大韓航空", "Korean Air"),
        AirlineProfile("AAR", "アシアナ航空", "Asiana Airlines"),
        AirlineProfile("OZ", "アシアナ航空", "Asiana Airlines"),
        AirlineProfile("JJA", "チェジュ航空", "Jeju Air"),
        AirlineProfile("7C", "チェジュ航空", "Jeju Air"),
        AirlineProfile("JNA", "ジンエアー", "Jin Air"),
        AirlineProfile("LJ", "ジンエアー", "Jin Air"),
        AirlineProfile("TWB", "ティーウェイ航空", "T'way Air"),
        AirlineProfile("TW", "ティーウェイ航空", "T'way Air"),
        AirlineProfile("ESR", "イースター航空", "Eastar Jet"),
        AirlineProfile("ZE", "イースター航空", "Eastar Jet"),
        AirlineProfile("ABL", "エアプサン", "Air Busan"),
        AirlineProfile("BX", "エアプサン", "Air Busan"),
        AirlineProfile("ASV", "エアソウル", "Air Seoul"),
        AirlineProfile("RS", "エアソウル", "Air Seoul"),
        AirlineProfile("EOK", "エアロK航空", "Aero K"),
        AirlineProfile("RF", "エアロK航空", "Aero K"),
        AirlineProfile("APZ", "エアプレミア", "Air Premia"),
        AirlineProfile("YP", "エアプレミア", "Air Premia"),
        AirlineProfile("AIH", "エア・インチョン", "Air Incheon"),

        // Taiwan, Hong Kong & Mainland China
        AirlineProfile("CAL", "チャイナエアライン", "China Airlines"),
        AirlineProfile("CI", "チャイナエアライン", "China Airlines"),
        AirlineProfile("EVA", "エバー航空", "EVA Air"),
        AirlineProfile("BR", "エバー航空", "EVA Air"),
        AirlineProfile("SJX", "スターラックス航空", "STARLUX"),
        AirlineProfile("JX", "スターラックス航空", "STARLUX"),
        AirlineProfile("TTW", "タイガーエア台湾", "Tigerair Taiwan"),
        AirlineProfile("IT", "タイガーエア台湾", "Tigerair Taiwan"),
        AirlineProfile("CPA", "キャセイパシフィック航空", "Cathay Pacific"),
        AirlineProfile("CX", "キャセイパシフィック航空", "Cathay Pacific"),
        AirlineProfile("HKE", "香港エクスプレス", "HK Express"),
        AirlineProfile("UO", "香港エクスプレス", "HK Express"),
        AirlineProfile("CRK", "香港航空", "Hong Kong Airlines"),
        AirlineProfile("AHK", "エア・ホンコン", "Air Hong Kong"),
        AirlineProfile("CCA", "中国国際航空", "Air China"),
        AirlineProfile("CA", "中国国際航空", "Air China"),
        AirlineProfile("CES", "中国東方航空", "China Eastern"),
        AirlineProfile("MU", "中国東方航空", "China Eastern"),
        AirlineProfile("CSN", "中国南方航空", "China Southern"),
        AirlineProfile("CZ", "中国南方航空", "China Southern"),
        AirlineProfile("CHH", "海南航空", "Hainan Airlines"),
        AirlineProfile("CSZ", "深圳航空", "Shenzhen Airlines"),
        AirlineProfile("CXA", "厦門航空", "XiamenAir"),
        AirlineProfile("CQH", "春秋航空", "Spring Airlines"),
        AirlineProfile("DKH", "吉祥航空", "Juneyao Air"),
        AirlineProfile("CSC", "四川航空", "Sichuan Airlines"),
        AirlineProfile("CDG", "山東航空", "Shandong Airlines"),
        AirlineProfile("CSH", "上海航空", "Shanghai Airlines"),

        // Southeast Asia, South Asia & Oceania
        AirlineProfile("SIA", "シンガポール航空", "Singapore Airlines"),
        AirlineProfile("SQ", "シンガポール航空", "Singapore Airlines"),
        AirlineProfile("TGW", "スクート", "Scoot"),
        AirlineProfile("THA", "タイ国際航空", "Thai Airways"),
        AirlineProfile("MAS", "マレーシア航空", "Malaysia Airlines"),
        AirlineProfile("AXM", "エアアジア", "AirAsia"),
        AirlineProfile("XAX", "エアアジアX", "AirAsia X"),
        AirlineProfile("HVN", "ベトナム航空", "Vietnam Airlines"),
        AirlineProfile("VJC", "ベトジェットエア", "VietJet Air"),
        AirlineProfile("PAL", "フィリピン航空", "Philippine Airlines"),
        AirlineProfile("CEB", "セブパシフィック航空", "Cebu Pacific"),
        AirlineProfile("GAR", "ガルーダ・インドネシア航空", "Garuda Indonesia"),
        AirlineProfile("AIC", "エア・インディア", "Air India"),
        AirlineProfile("IGO", "インディゴ", "IndiGo"),
        AirlineProfile("QFA", "カンタス航空", "Qantas"),
        AirlineProfile("JST", "ジェットスター航空", "Jetstar"),
        AirlineProfile("ANZ", "ニュージーランド航空", "Air New Zealand"),

        // Middle East
        AirlineProfile("UAE", "エミレーツ航空", "Emirates"),
        AirlineProfile("EK", "エミレーツ航空", "Emirates"),
        AirlineProfile("QTR", "カタール航空", "Qatar Airways"),
        AirlineProfile("QR", "カタール航空", "Qatar Airways"),
        AirlineProfile("ETD", "エティハド航空", "Etihad Airways"),
        AirlineProfile("THY", "ターキッシュ エアラインズ", "Turkish Airlines"),
        AirlineProfile("SVA", "サウディア", "Saudia"),

        // North America & Cargo
        AirlineProfile("UAL", "ユナイテッド航空", "United Airlines"),
        AirlineProfile("UA", "ユナイテッド航空", "United Airlines"),
        AirlineProfile("AAL", "アメリカン航空", "American Airlines"),
        AirlineProfile("AA", "アメリカン航空", "American Airlines"),
        AirlineProfile("DAL", "デルタ航空", "Delta Air Lines"),
        AirlineProfile("DL", "デルタ航空", "Delta Air Lines"),
        AirlineProfile("SWA", "サウスウエスト航空", "Southwest"),
        AirlineProfile("JBU", "ジェットブルー航空", "JetBlue"),
        AirlineProfile("ASA", "アラスカ航空", "Alaska Airlines"),
        AirlineProfile("HAL", "ハワイアン航空", "Hawaiian Airlines"),
        AirlineProfile("ACA", "エア・カナダ", "Air Canada"),
        AirlineProfile("WJA", "ウエストジェット航空", "WestJet"),
        AirlineProfile("FFT", "フロンティア航空", "Frontier Airlines"),
        AirlineProfile("NKS", "スピリット航空", "Spirit Airlines"),
        AirlineProfile("SKW", "スカイウエスト航空", "SkyWest Airlines"),
        AirlineProfile("QXE", "ホライゾン航空", "Horizon Air"),
        AirlineProfile("RPA", "リパブリック航空", "Republic Airways"),
        AirlineProfile("ENY", "エンヴォイ・エア", "Envoy Air"),
        AirlineProfile("EDV", "エンデバー・エア", "Endeavor Air"),
        AirlineProfile("JIA", "PSA航空", "PSA Airlines"),
        AirlineProfile("MXY", "ブリーズ航空", "Breeze Airways"),
        AirlineProfile("SCX", "サンカントリー航空", "Sun Country Airlines"),
        AirlineProfile("VOI", "ボラリス", "Volaris"),
        AirlineProfile("CMP", "コパ航空", "Copa Airlines"),
        AirlineProfile("UPS", "UPS航空 (貨物)", "UPS Airlines"),
        AirlineProfile("FDX", "フェデックス (貨物)", "FedEx Express"),
        AirlineProfile("GTI", "アトラス航空 (貨物)", "Atlas Air"),
        AirlineProfile("CKS", "カリッタ・エア (貨物)", "Kalitta Air"),
        AirlineProfile("PAC", "ポーラーエアカーゴ", "Polar Air Cargo"),

        // Europe
        AirlineProfile("BAW", "ブリティッシュ・エアウェイズ", "British Airways"),
        AirlineProfile("VIR", "ヴァージン・アトランティック航空", "Virgin Atlantic"),
        AirlineProfile("AFR", "エールフランス航空", "Air France"),
        AirlineProfile("DLH", "ルフトハンザドイツ航空", "Lufthansa"),
        AirlineProfile("KLM", "KLMオランダ航空", "KLM"),
        AirlineProfile("SWR", "スイス インターナショナル エアラインズ", "SWISS"),
        AirlineProfile("FIN", "フィンエアー", "Finnair"),
        AirlineProfile("SAS", "スカンジナビア航空", "SAS"),
        AirlineProfile("AUA", "オーストリア航空", "Austrian"),
        AirlineProfile("BEL", "ブリュッセル航空", "Brussels Airlines"),
        AirlineProfile("IBE", "イベリア航空", "Iberia"),
        AirlineProfile("ITY", "ITAエアウェイズ", "ITA Airways"),
        AirlineProfile("LOT", "LOTポーランド航空", "LOT Polish"),
        AirlineProfile("EIN", "エアリンガス", "Aer Lingus"),
        AirlineProfile("RYR", "ライアンエアー", "Ryanair"),
        AirlineProfile("EZY", "イージージェット", "easyJet"),
        AirlineProfile("WZZ", "ウィズエアー", "Wizz Air"),
        AirlineProfile("CLX", "カーゴルックス航空 (貨物)", "Cargolux"),
        AirlineProfile("BOX", "エアロロジック (貨物)", "AeroLogic"),
        AirlineProfile("VJT", "ビスタジェット (ビジネス)", "VistaJet")
    ).associateBy { it.code.uppercase(Locale.US) }

    private val usCivilTailRegex = Regex("^N[1-9][0-9]{0,4}[A-Z]{0,2}$")

    fun resolveByCode(code: String?): AirlineProfile? =
        code?.trim()?.uppercase(Locale.US)?.takeIf { it.isNotEmpty() }?.let { airlinesByPrefix[it] }

    fun resolveFromCallsign(rawCallsign: String, registration: String? = null): AirlineProfile? {
        val clean = rawCallsign.trim().uppercase(Locale.US)
        if (clean.isEmpty()) return null
        val regClean = registration?.trim()?.uppercase(Locale.US)?.replace("-", "").orEmpty()
        val equalsRegistration = regClean.isNotEmpty() && clean == regClean

        // 1. Standard 3-letter ICAO airline callsign (e.g. ANA106, DAL402, IGO123)
        if (!equalsRegistration && clean.length >= 4) {
            val p3 = clean.substring(0, 3)
            if (p3.all { it in 'A'..'Z' } && clean[3].isDigit()) {
                airlinesByPrefix[p3]?.let { return it }
            }
        }

        // 2. Private / state / military tail-number callsigns matching registration (prevents MM62243 -> Peach or RF76543 -> Aero K)
        if (equalsRegistration ||
            (clean.startsWith("JA") && clean.length >= 5 && clean[2].isDigit()) ||
            (regClean.isEmpty() && usCivilTailRegex.matches(clean))
        ) {
            return AirlineProfile("GA", "プライベート・小型機 / 官公庁機", "Private / General Aviation")
        }

        // 3. 2-letter IATA airline flight numbers including single-digit flagships (e.g. JL1, NH9, UA1, 7G12)
        if (clean.length >= 3) {
            val p2 = clean.substring(0, 2)
            if (p2.all { it in 'A'..'Z' || it in '0'..'9' } && clean[2].isDigit()) {
                airlinesByPrefix[p2]?.let { return it }
            }
        }
        return null
    }
}
