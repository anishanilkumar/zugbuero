package com.anishanilkumar.zugbuero.data

/*
 * Which trains the board shows: those the Deutschlandticket covers, and of the S-Bahn
 * only those outside the big cities' own networks (there they're the city's metro;
 * elsewhere, Mitteldeutschland, Rostock, a city's far end, they run like regional trains).
 */

/**
 * Not on a Deutschlandticket, though a feed files it as a regional train: Flixtrain,
 * the night and cross-border operators, the long-distance lines. Regional trains that
 * cross a border stay (the ticket holds to the border, often beyond; the passport says so).
 */
fun dTicket(operator: String?, line: String?): Boolean {
    val op = operator.orEmpty()
    val ln = line.orEmpty().trim()
    return NOT_D_OPERATOR.none { it.containsMatchIn(op) } && !NOT_D_LINE.matches(ln)
}

/**
 * An S-Bahn of a big city: by its operator where that's the city's S-Bahn company, else
 * (Rhein-Ruhr, Köln, Nürnberg, whose S-Bahn shares its operator with the regional
 * trains) by the station you board at being in the city.
 */
fun citySBahn(mode: String?, operator: String?, lat: Double?, lon: Double?): Boolean {
    if (mode != "SUBURBAN") return false
    val op = operator.orEmpty()
    if (CITY_SBAHN_OPERATOR.any { it.containsMatchIn(op) }) return true
    if (lat == null || lon == null) return false
    return CITY_SBAHN_AREAS.any { (aLat, aLon, r) -> km(lat, lon, aLat, aLon) <= r }
}

/** Shown on the board: covered by the ticket, and not a big city's S-Bahn boarded in it. */
fun onBoard(mode: String?, operator: String?, line: String?, lat: Double?, lon: Double?): Boolean =
    dTicket(operator, line) && !citySBahn(mode, operator, lat, lon)

private val NOT_D_OPERATOR = listOf(
    "flix", "european sleeper", "nightjet", "regiojet", "leo express", "sn[aä]lltåget", "snalltaget",
    "eurostar", "thalys", "sncf voyageurs", "westbahn",
).map { Regex(it, RegexOption.IGNORE_CASE) }

/** Long-distance and night lines: FLX 1243, ES 453, NJ 40490, EN, ICE, IC, EC, ECE, RJ, RJX, TGV, and European Sleeper's DRF. */
private val NOT_D_LINE = Regex("^(FLX|ES|NJ|EN|ICE|IC|EC|ECE|RJ|RJX|TGV|DRF)(\\s*\\d.*)?$", RegexOption.IGNORE_CASE)

private val CITY_SBAHN_OPERATOR = listOf(
    "S-Bahn Berlin", "S-Bahn Hamburg", "S-Bahn M[uü]nchen", "S-Bahn Rhein-Main", "S-Bahn Stuttgart",
).map { Regex(it, RegexOption.IGNORE_CASE) }

/** Cities whose S-Bahn runs under the regional operator's name: centre and radius in km. */
private val CITY_SBAHN_AREAS = listOf(
    Triple(50.938, 6.960, 15.0),    // Köln
    Triple(51.220, 6.792, 12.0),    // Düsseldorf
    Triple(51.451, 7.013, 12.0),    // Essen
    Triple(51.517, 7.459, 12.0),    // Dortmund
    Triple(51.479, 7.223, 8.0),     // Bochum
    Triple(51.430, 6.775, 10.0),    // Duisburg
    Triple(49.446, 11.082, 10.0),   // Nürnberg
)
