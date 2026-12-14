package bg.callguard

import java.util.Locale

/**
 * A country and how numbers are dialed in it.
 *
 * @param iso ISO 3166 code (BG, GB…). The name comes from the system in the app's language.
 * @param code the calling code without `+`. For NANP countries sharing zone +1 (Jamaica etc.) the code
 *   also includes the area code (1876), to tell them apart from the US and Canada.
 * @param trunk the national dialing prefix (0 in Bulgaria, 8 in Russia, "" if none).
 *   It turns the national format into the international one.
 * @param exit the international dialing prefix, if it is not 00 (011 in the US, 0011 in Australia).
 */
data class Country(val iso: String, val code: String, val trunk: String = "0", val exit: String = "00") {
    /** A NANP member (+1): 10-digit national numbers without a prefix. */
    val nanp: Boolean get() = code.startsWith("1")
}

/** A table of calling codes. Plain Kotlin, so it can be tested without Android. */
object Countries {

    private fun c(iso: String, code: String, trunk: String = "0", exit: String = "00") = Country(iso, code, trunk, exit)
    private fun none(iso: String, code: String) = Country(iso, code, trunk = "")
    private fun nanp(iso: String, code: String) = Country(iso, code, trunk = "1", exit = "011")

    /**
     * When several countries share a code (+1, +44, +61…), the main one is first: it is shown for a number
     * that cannot be narrowed down further (+1 416… is both the US and Canada).
     */
    val ALL: List<Country> = listOf(
        // Europe
        c("BG", "359"), c("AL", "355"), none("AD", "376"), c("AT", "43"), c("BY", "375", "8", "810"),
        c("BE", "32"), c("BA", "387"), c("HR", "385"), none("CY", "357"), none("CZ", "420"), none("DK", "45"),
        none("EE", "372"), none("FO", "298"), c("FI", "358"), c("AX", "358"), c("FR", "33"), c("DE", "49"),
        none("GI", "350"), none("GR", "30"), c("HU", "36", "06"), none("IS", "354"), c("IE", "353"),
        none("IT", "39"), c("XK", "383"), none("LV", "371"), none("LI", "423"), c("LT", "370"), none("LU", "352"),
        none("MT", "356"), c("MD", "373"), none("MC", "377"), c("ME", "382"), c("NL", "31"), c("MK", "389"),
        none("NO", "47"), c("SJ", "47"), none("PL", "48"), none("PT", "351"), c("RO", "40"), c("RU", "7", "8", "810"),
        none("SM", "378"), c("RS", "381"), c("SK", "421"), c("SI", "386"), none("ES", "34"), c("SE", "46"),
        c("CH", "41"), c("TR", "90"), c("UA", "380"), c("GB", "44"), c("GG", "44"), c("IM", "44"), c("JE", "44"),
        // Caucasus and Central Asia
        c("AM", "374"), c("AZ", "994"), c("GE", "995"), c("KZ", "77", "8", "810"), c("KG", "996"),
        c("TJ", "992", "8", "810"), c("TM", "993", "8", "810"), c("UZ", "998", "8", "810"), c("MN", "976"),
        // Middle East
        c("AF", "93"), none("BH", "973"), c("IR", "98"), c("IQ", "964"), c("IL", "972"), c("JO", "962"),
        none("KW", "965"), c("LB", "961"), none("OM", "968"), c("PS", "970"), none("QA", "974"), c("SA", "966"),
        c("SY", "963"), c("AE", "971"), c("YE", "967"),
        // Asia
        c("BD", "880"), none("BT", "975"), none("BN", "673"), c("KH", "855"), c("CN", "86"), none("HK", "852"),
        c("IN", "91"), c("ID", "62"), c("JP", "81", exit = "010"), c("KP", "850"), c("KR", "82"), c("LA", "856"),
        none("MO", "853"), c("MY", "60"), none("MV", "960"), c("MM", "95"), c("NP", "977"), c("PK", "92"),
        c("PH", "63"), none("SG", "65"), c("LK", "94"), c("TW", "886", exit = "002"), c("TH", "66"),
        none("TL", "670"), c("VN", "84"),
        // Oceania
        c("AU", "61", exit = "0011"), c("CX", "61", exit = "0011"), c("CC", "61", exit = "0011"),
        none("CK", "682"), none("FJ", "679"), none("PF", "689"), none("KI", "686"), none("MH", "692"),
        none("FM", "691"), none("NR", "674"), none("NC", "687"), c("NZ", "64"), none("NU", "683"),
        none("NF", "672"), none("PW", "680"), none("PG", "675"), none("WS", "685"), none("SB", "677"),
        none("TK", "690"), none("TO", "676"), none("TV", "688"), none("VU", "678"), none("WF", "681"),
        // Africa
        c("DZ", "213"), none("AO", "244"), none("BJ", "229"), none("BW", "267"), none("BF", "226"),
        none("BI", "257"), none("CV", "238"), none("CM", "237"), none("CF", "236"), none("TD", "235"),
        none("KM", "269"), none("CG", "242"), c("CD", "243"), none("CI", "225"), none("DJ", "253"), c("EG", "20"),
        none("GQ", "240"), c("ER", "291"), none("SZ", "268"), c("ET", "251"), none("GA", "241"), none("GM", "220"),
        c("GH", "233"), none("GN", "224"), none("GW", "245"), c("KE", "254"), none("LS", "266"), c("LR", "231"),
        c("LY", "218"), c("MG", "261"), c("MW", "265"), none("ML", "223"), none("MR", "222"), none("MU", "230"),
        c("MA", "212"), c("EH", "212"), none("MZ", "258"), c("NA", "264"), none("NE", "227"), c("NG", "234"),
        c("RE", "262"), c("YT", "262"), c("RW", "250"), none("SH", "290"), none("ST", "239"), none("SN", "221"),
        none("SC", "248"), c("SL", "232"), c("SO", "252"), c("ZA", "27"), c("SS", "211"), c("SD", "249"),
        c("TZ", "255"), none("TG", "228"), none("TN", "216"), c("UG", "256"), c("ZM", "260"), c("ZW", "263"),
        none("IO", "246"),
        // North and Central America, the Caribbean
        nanp("US", "1"), nanp("CA", "1"), none("MX", "52"), none("BZ", "501"), none("CR", "506"),
        none("SV", "503"), none("GT", "502"), none("HN", "504"), none("NI", "505"), none("PA", "507"),
        c("CU", "53"), none("HT", "509"), none("GL", "299"), none("PM", "508"),
        nanp("AG", "1268"), nanp("AI", "1264"), nanp("AS", "1684"), nanp("BB", "1246"), nanp("BM", "1441"),
        nanp("BS", "1242"), nanp("DM", "1767"), nanp("DO", "1809"), nanp("GD", "1473"), nanp("GU", "1671"),
        nanp("JM", "1876"), nanp("KN", "1869"), nanp("KY", "1345"), nanp("LC", "1758"), nanp("MP", "1670"),
        nanp("MS", "1664"), nanp("PR", "1787"), nanp("SX", "1721"), nanp("TC", "1649"), nanp("TT", "1868"),
        nanp("VC", "1784"), nanp("VG", "1284"), nanp("VI", "1340"),
        none("AW", "297"), c("CW", "599"), c("BQ", "599"), c("GP", "590"), c("BL", "590"), c("MF", "590"),
        c("MQ", "596"),
        // South America
        c("AR", "54"), c("BO", "591"), c("BR", "55"), none("CL", "56"), none("CO", "57"), c("EC", "593"),
        none("FK", "500"), c("GF", "594"), none("GY", "592"), c("PY", "595"), c("PE", "51"), none("SR", "597"),
        c("UY", "598"), c("VE", "58"),
    )

    /** Bulgaria: the original behavior and the value for users from before the country choice existed. */
    val DEFAULT: Country = ALL.first { it.iso == "BG" }

    private val BY_ISO = ALL.associateBy { it.iso }

    fun byIso(iso: String?): Country? = iso?.let { BY_ISO[it.uppercase()] }

    /**
     * The country of a number in international format (+…) by the longest matching code. For a shared
     * code [preferred] (the home country) wins, otherwise the main one. null if the code is unknown.
     */
    fun forNumber(international: String, preferred: Country? = null): Country? {
        if (!international.startsWith("+")) return null
        val digits = international.substring(1)
        val matches = ALL.filter { digits.startsWith(it.code) }
        val longest = matches.maxOfOrNull { it.code.length } ?: return null
        val best = matches.filter { it.code.length == longest }
        return best.firstOrNull { it == preferred } ?: best.first()
    }

    /** The country's name in [locale] from the system; the ISO code if the system does not know it. */
    fun name(c: Country, locale: Locale): String =
        Locale.Builder().setRegion(c.iso).build().getDisplayCountry(locale).ifEmpty { c.iso }

    /** A flag from the ISO code (regional indicator symbols). */
    fun flag(iso: String): String = iso.uppercase().map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }
        .joinToString("")
}
