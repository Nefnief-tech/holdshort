package dev.fabi.holdshort.core

/** Aircraft type codes and their model. Only the exact type gets an airline's paint. */
private val MODELS =
    mapOf(
        "BCS1" to "a221",
        "BCS3" to "a220",
        "A318" to "a318",
        "A319" to "a319",
        "A320" to "a320",
        "A20N" to "a320",
        "A321" to "a321",
        "A332" to "a332",
        "A333" to "a330",
        "A359" to "a350",
        "A388" to "a380",
        "B463" to "bae146",
        "B738" to "b737",
        "B739" to "b739",
        "B744" to "b744",
        "B748" to "b747",
        "B752" to "b757",
        "B763" to "b767",
        "B772" to "b772",
        "B77L" to "b772",
        "B77W" to "b777",
        "B788" to "b788",
        "B789" to "b787",
        "CRJ7" to "crj7",
        "CRJ9" to "crj9",
        "DH8D" to "dh8d",
        "E170" to "e170",
        "E190" to "e190"
    )

/** Types without a model of their own, and the sibling that stands in for them. Only ever without paint. */
private val SIBLINGS =
    mapOf(
        "A19N" to "a319",
        "A21N" to "a321",
        "A338" to "a332",
        "A339" to "a330",
        "A35K" to "a350",
        "AT45" to "atr72",
        "AT46" to "atr72",
        "AT72" to "atr72",
        "AT75" to "atr72",
        "AT76" to "atr72",
        "B38M" to "b737",
        "B39M" to "b739",
        "B753" to "b757",
        "B764" to "b767",
        "B78X" to "b787",
        "CRJX" to "crj9",
        "E75L" to "e170",
        "E75S" to "e170",
        "E195" to "e190",
        "E290" to "e190",
        "E295" to "e190",
        "RJ1H" to "bae146",
        "RJ85" to "bae146"
    )

/** Sister companies that fly in the paint of their parent. Only those whose whole fleet does. */
private val PAINTED_AS =
    mapOf(
        "EJU" to "EZY",
        "EZS" to "EZY",
        "CFE" to "BAW",
        "EFW" to "BAW",
        "SHT" to "BAW",
        "ANE" to "IBE",
        "KLC" to "KLM",
        "SZS" to "SAS",
        "WMT" to "WZZ",
        "WUK" to "WZZ",
        "TOM" to "TUI",
        "TAM" to "LAN",
        "JZA" to "ACA",
        "EDV" to "DAL",
        "ENY" to "AAL",
        "JIA" to "AAL",
        "GJS" to "UAL",
        "HOP" to "AFR",
        "LHX" to "DLH",
        "EWL" to "EWG",
        "RUK" to "RYR",
        "JAF" to "TUI",
        "TFL" to "TUI",
        "BLX" to "TUI",
        "NOZ" to "NAX",
        "NSZ" to "NAX",
        "AKX" to "ANA",
        "JJP" to "JST",
        "AIQ" to "AXM",
        "AWQ" to "AXM",
        "APG" to "AXM",
        "TAX" to "XAX",
        "TAI" to "AVA",
        "LRC" to "AVA",
        "GLG" to "AVA",
        "LPE" to "LAN",
        "LXP" to "LAN",
        "LNE" to "LAN",
        "ARE" to "LAN"
    )

/** The airline whose paint this callsign flies in, so that sister companies count as one. */
internal fun airlineOf(callsign: String): String = callsign.take(3).let { PAINTED_AS[it] ?: it }

/**
 * Names the picture of this aircraft in this airline's paint, such as "a320_DLH". Null until both are known.
 * The callsign says who really flies; the flight number may belong to a partner airline.
 * Not every name has a picture.
 */
fun liveryOf(flight: Flight): String? {
    val model = MODELS[flight.aircraftType ?: flight.usualType] ?: return null
    val airline = (flight.callsign ?: flight.ident).take(3).takeIf { it.length == 3 && it.all(Char::isLetter) } ?: return null
    return "${model}_${PAINTED_AS[airline] ?: airline}"
}

/**
 * The pictures to try, best first: the airline's paint, then the same aircraft without any. Often nobody says which
 * aircraft it will be until it is heard. Until then it is the one that flew last time, else a plain one of the usual
 * size, and the app says so.
 */
fun picturesOf(flight: Flight): List<String> {
    val type = flight.aircraftType ?: flight.usualType
    val plain = if (type == null) {
        if ((distanceKm(flight.origin, flight.destination) ?: 0.0) > LONG_HAUL_KM) "a350" else "a320"
    } else {
        MODELS[type] ?: SIBLINGS[type]
    }
    return listOfNotNull(liveryOf(flight), plain?.let { "${it}_$PLAIN" })
}

private const val LONG_HAUL_KM = 5000

/** Not three capitals, so no airline can be mistaken for it. */
const val PLAIN = "plain"
