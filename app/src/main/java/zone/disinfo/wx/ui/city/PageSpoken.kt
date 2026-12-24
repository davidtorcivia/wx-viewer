package zone.disinfo.wx.ui.city

/** The page as one sentence for TalkBack: signs become words, for it reads them as it likes. */
internal object PageSpoken {
    /** [whenIs] and [number] are read together, then the [rest], one after the other. */
    fun of(whenIs: String, number: String?, rest: List<String>): String =
        (listOf(listOfNotNull(whenIs, number).joinToString(", ")) + rest.map { it.trim().removeSuffix(".") }).filter { it.isNotEmpty() }.joinToString(". ") { words(it) } + "."

    fun words(text: String): String = SIGNS.fold(text) { t, (sign, word) -> sign.replace(t, word) }

    private val SIGNS = listOf(
        Regex("(?<![\\w-])1°") to "1 degree",
        Regex("-(\\d+)°") to "minus $1 degrees",
        Regex("°") to " degrees",
        Regex("\\bmph\\b") to "miles per hour",
        Regex("km/h") to "kilometers per hour",
        Regex("\\bkt\\b") to "knots",
        Regex("(?<![\\d.])1″") to "1 inch",
        Regex("″") to " inches",
        Regex("(?<![\\d.])1 cm\\b") to "1 centimeter",
        Regex("\\bcm\\b") to "centimeters",
    )
}
