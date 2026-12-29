package io.github.coder7657.epihealth

/*
 * Official lines, word for word, from the checked list of 28 December 2026. Never change their words:
 * OfficialLinesTest compares each of them with the list.
 */

/** A sentence of an official source. [date] is the date of the source, as far as it could be read. */
data class OfficialLine(
    val id: String,
    val words: String,
    val source: String,
    val url: String,
    val date: String,
)

/** When the lines were last compared with their pages. */
const val LINES_CHECKED_ON = "2026-12-28"

object Lines {
    val L01 =
        OfficialLine(
            "L01",
            "Sugar should be less than 5% of the total energy per day for adults.",
            "ICMR-NIN",
            "https://nin.res.in/downloads/DGI_Booklet_English_CMYK.pdf",
            "2024 (from file series; date not read on page)",
        )

    val L02 =
        OfficialLine(
            "L02",
            "No added sugar for children <2 years old.",
            "ICMR-NIN",
            "https://nin.res.in/downloads/DGI_Booklet_English_CMYK.pdf",
            "2024 (from file series; date not read on page)",
        )

    val L03 =
        OfficialLine(
            "L03",
            "The consumption of free sugars should be limited to less than 10% of total daily energy intake",
            "WHO",
            "https://www.who.int/news-room/fact-sheets/detail/healthy-diet",
            "26 January 2026",
        )

    val L04 =
        OfficialLine(
            "L04",
            "Restrict the intake of added salt (sodium chloride) to a maximum of 5g per day.",
            "ICMR-NIN",
            "https://nin.res.in/downloads/DGI_Booklet_English_CMYK.pdf",
            "2024 (from file series; date not read on page)",
        )

    val L05 =
        OfficialLine(
            "L05",
            "For adults, WHO recommends less than 2000 mg/day of sodium (equivalent to less than 5 g/day " +
                "salt)",
            "WHO",
            "https://www.who.int/news-room/fact-sheets/detail/sodium-reduction",
            "11 May 2026",
        )

    val L07 =
        OfficialLine(
            "L07",
            "No more than 10% of total energy intake should come from saturated fat",
            "WHO",
            "https://www.who.int/news-room/fact-sheets/detail/healthy-diet",
            "26 January 2026",
        )

    val L08 =
        OfficialLine(
            "L08",
            "Limit the use of high saturated-fat containing oils/fats such as ghee, butter etc.",
            "ICMR-NIN",
            "https://nin.res.in/downloads/DGI_Booklet_English_CMYK.pdf",
            "2024 (from file series; date not read on page)",
        )

    val L09 =
        OfficialLine(
            "L09",
            "WHO’s recommendation for adults is to limit consumption of trans fat to less than 1% of total " +
                "energy intake",
            "WHO",
            "https://www.who.int/news-room/fact-sheets/detail/trans-fat",
            "24 January 2024",
        )

    val L10 =
        OfficialLine(
            "L10",
            "Avoid using partially hydrogenated fats (ex - vanaspati) as the cooking medium as they contain " +
                "trans-fats and saturated fats.",
            "ICMR-NIN",
            "https://nin.res.in/downloads/DGI_Booklet_English_CMYK.pdf",
            "2024 (from file series; date not read on page)",
        )

    val L11 =
        OfficialLine(
            "L11",
            "limiting the amount of total fat in the diet to 30% or less of total daily energy intake",
            "WHO",
            "https://www.who.int/news-room/fact-sheets/detail/healthy-diet",
            "26 January 2026",
        )

    val L14 =
        OfficialLine(
            "L14",
            "Protein intake at 10–15% of total daily energy intake is generally sufficient to meet the needs " +
                "of adults",
            "WHO",
            "https://www.who.int/news-room/fact-sheets/detail/healthy-diet",
            "26 January 2026",
        )

    val L15 =
        OfficialLine(
            "L15",
            "Combining cereals with pulses in the ratio of 3:1 will improve the quality of protein in a meal.",
            "ICMR-NIN",
            "https://nin.res.in/downloads/DGI_Booklet_English_CMYK.pdf",
            "2024 (from file series; date not read on page)",
        )

    val L16 =
        OfficialLine(
            "L16",
            "Protein powders are unnecessary for normal healthy life.",
            "ICMR-NIN",
            "https://nin.res.in/downloads/DGI_Booklet_English_CMYK.pdf",
            "2024 (from file series; date not read on page)",
        )

    val L20 =
        OfficialLine(
            "L20",
            "Always read food label information to know about content of foods inside a pack.",
            "ICMR-NIN",
            "https://nin.res.in/downloads/DGI_Booklet_English_CMYK.pdf",
            "2024 (from file series; date not read on page)",
        )

    val L21 =
        OfficialLine(
            "L21",
            "The ingredients are presented in a descending order, with the food item that has been used in " +
                "highest quantity stated as the first item.",
            "ICMR-NIN",
            "https://nin.res.in/downloads/DGI_Booklet_English_CMYK.pdf",
            "2024 (from file series; date not read on page)",
        )

    val L22 =
        OfficialLine(
            "L22",
            "Schedule strenuous and outdoor jobs to cooler times of the day i.e., morning and evening hours",
            "MoHFW / NCDC",
            "https://ncdc.mohfw.gov.in/uploads/pdf/5.%20Public%20Health%20Advisory_Extreme%20HeatHeatwave.pdf",
            "2026",
        )

    val L23 =
        OfficialLine(
            "L23",
            "Provide cool drinking water at work place and remind them to drink a cup of water every " +
                "20minutes or more frequently",
            "MoHFW / NCDC",
            "https://ncdc.mohfw.gov.in/uploads/pdf/5.%20Public%20Health%20Advisory_Extreme%20HeatHeatwave.pdf",
            "2026",
        )

    val L24 =
        OfficialLine(
            "L24",
            "Outdoor and manual workers, athletes and civil protection employees are exposed to excess heat " +
                "because of their work",
            "WHO",
            "https://www.who.int/news-room/fact-sheets/detail/climate-change-heat-and-health",
            "31 July 2026",
        )

    val L25 =
        OfficialLine(
            "L25",
            "Do not leave children or pets in parked vehicle.",
            "MoHFW / NCDC",
            "https://ncdc.mohfw.gov.in/uploads/pdf/5.%20Public%20Health%20Advisory_Extreme%20HeatHeatwave.pdf",
            "2026",
        )

    val L26 =
        OfficialLine(
            "L26",
            "Never cover an infant stroller / pram with dry fabric",
            "WHO",
            "https://www.who.int/news-room/fact-sheets/detail/climate-change-heat-and-health",
            "31 July 2026",
        )

    val L27 =
        OfficialLine(
            "L27",
            "Elderly or sick people living alone should be supervised and their health monitored on a daily " +
                "basis.",
            "MoHFW / NCDC",
            "https://ncdc.mohfw.gov.in/uploads/pdf/5.%20Public%20Health%20Advisory_Extreme%20HeatHeatwave.pdf",
            "2026",
        )

    val L28 =
        OfficialLine(
            "L28",
            "Pregnant workers and workers with a medical condition or those taking certain medications should " +
                "discuss with their physicians about working in the heat.",
            "MoHFW / NCDC",
            "https://ncdc.mohfw.gov.in/uploads/pdf/5.%20Public%20Health%20Advisory_Extreme%20HeatHeatwave.pdf",
            "2026",
        )

    val L32 =
        OfficialLine(
            "L32",
            "Exposure during pregnancy may have consequences for child in womb.",
            "MoHFW / NCDC (NPCCHH)",
            "https://ncdc.mohfw.gov.in/uploads/pdf/air4.pdf",
            "September 2022",
        )

    val L33 =
        OfficialLine(
            "L33",
            "Air pollution is one of the greatest environmental risks to child health.",
            "WHO",
            "https://www.who.int/news-room/fact-sheets/detail/ambient-(outdoor)-air-quality-and-health",
            "23 December 2026",
        )

    val all =
        listOf(
            L01,
            L02,
            L03,
            L04,
            L05,
            L07,
            L08,
            L09,
            L10,
            L11,
            L14,
            L15,
            L16,
            L20,
            L21,
            L22,
            L23,
            L24,
            L25,
            L26,
            L27,
            L28,
            L32,
            L33,
        )
}
