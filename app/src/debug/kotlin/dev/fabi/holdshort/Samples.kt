package dev.fabi.holdshort

import dev.fabi.holdshort.core.AircraftPosition
import dev.fabi.holdshort.core.Airports
import dev.fabi.holdshort.core.Flight
import dev.fabi.holdshort.core.FlightStatus
import dev.fabi.holdshort.core.Provider
import dev.fabi.holdshort.core.Report
import dev.fabi.holdshort.core.Sighting
import dev.fabi.holdshort.core.Sourced
import dev.fabi.holdshort.core.StopReport
import dev.fabi.holdshort.core.observe
import dev.fabi.holdshort.core.reconcile
import java.time.Duration
import java.time.Instant

/** Made-up flights covering every state, for screenshots and the emulator. Debug builds only. */
object Samples {
    fun all(now: Instant): Map<String, Flight> {
        fun make(
            ident: String,
            from: String,
            to: String,
            status: FlightStatus,
            departsIn: Long,
            flown: Long,
            late: Long? = null,
            gate: String? = null,
            arrivalGate: String? = null,
            baggage: String? = null,
            age: Long = 2,
            noTimes: Boolean = false,
            source: Provider = Provider.AEROAPI
        ): Flight {
            val origin = checkNotNull(Airports.find(from))
            val departs = now.plus(Duration.ofMinutes(departsIn))
            val arrives = departs.plus(Duration.ofMinutes(flown))

            fun stop(at: Instant, done: Boolean, gate: String?, terminal: String?, baggage: String? = null): StopReport {
                if (noTimes) return StopReport()
                val revised = late?.let { at.plus(Duration.ofMinutes(it)) }
                return StopReport(at, revised.takeIf { !done }, (revised ?: at).takeIf { done }, gate, terminal, baggage)
            }
            return reconcile(
                null,
                listOf(
                    Report(
                        source,
                        now.minus(Duration.ofMinutes(age)),
                        ident,
                        departs.atZone(origin.zone).toLocalDate().toString(),
                        origin,
                        checkNotNull(Airports.find(to)),
                        status,
                        stop(departs, status.airborne || status.down, gate, "1"),
                        stop(arrives, status.down, arrivalGate, "2", baggage),
                        aircraftType = "A320"
                    )
                )
            )
        }

        val gateChanged = make("LH1112", "FRA", "MAD", FlightStatus.SCHEDULED, 95, 160, late = 35, gate = "B12").let { f ->
            f.copy(departure = f.departure.copy(gate = f.departure.gate?.copy(changedAt = now.minus(Duration.ofMinutes(4)))))
        }
        return linkedMapOf(
            "in_air" to make("LH400", "FRA", "JFK", FlightStatus.EN_ROUTE, -300, 520, late = 0, gate = "Z50", arrivalGate = "8"),
            "boarding" to make("BA979", "HAJ", "LHR", FlightStatus.BOARDING, 20, 95, late = 0, gate = "A7"),
            "taxiing" to make("LX1071", "FRA", "ZRH", FlightStatus.BOARDING, -4, 55, late = 0, gate = "A24")
                .copy(taxiing = Sourced(true, Provider.ADSB_LOL, now)),
            "taxi_in" to make("OS122", "FRA", "VIE", FlightStatus.LANDED, -90, 85, late = 0, arrivalGate = "F12", baggage = "Belt 4")
                .copy(taxiing = Sourced(true, Provider.ADSB_LOL, now)),
            "delayed" to gateChanged.copy(callsign = "DLH1112"),
            "on_time" to make("IB3201", "MAD", "BER", FlightStatus.SCHEDULED, 300, 175, late = 0, gate = "K81"),
            "cancelled" to make("AF1235", "BER", "CDG", FlightStatus.CANCELLED, 420, 110),
            "diverted" to make("KL1770", "FRA", "AMS", FlightStatus.DIVERTED, -90, 75),
            "scheduled" to make("NH204", "FRA", "HND", FlightStatus.SCHEDULED, 14_400, 790),
            "stale" to make("SK676", "FRA", "CPH", FlightStatus.EN_ROUTE, -80, 95, late = 0, age = 75),
            "no_data" to make("XQ999", "FRA", "AYT", FlightStatus.UNKNOWN, 60, 60, noTimes = true),
            "landed" to
                make("LH123", "MUC", "FRA", FlightStatus.ARRIVED, -75, 60, -12, gate = "G20", arrivalGate = "A22", baggage = "Belt 14"),
            "waiting" to make("LH404", "FRA", "JFK", FlightStatus.SCHEDULED, 200, 520, noTimes = true, source = Provider.ADSBDB)
                // Only the last aircraft is known.
                .copy(aircraftType = null, usualType = "B748"),
            "tracked" to observe(
                make("EW9462", "FRA", "MAD", FlightStatus.SCHEDULED, 0, 150, noTimes = true, source = Provider.ADSBDB),
                Sighting(AircraftPosition(45.9, 2.9, 36_000, 430, 225.0, now, Provider.ADSB_LOL), false, "3c0000"),
                now
            ),
            "overdue" to make("EN8886", "FRA", "LHR", FlightStatus.SCHEDULED, -14, 100, late = 0, gate = "A12", age = 1),
            "left_late" to make("DL107", "MAD", "JFK", FlightStatus.EN_ROUTE, -60, 500, late = 0, age = 3).let { f ->
                f.copy(
                    departure = f.departure.copy(
                        actual = f.departure.actual?.let {
                            it.copy(value = it.value.plus(Duration.ofMinutes(26)))
                        }
                    )
                )
            },
            "past" to make("LX1077", "FRA", "ZRH", FlightStatus.ARRIVED, -60 * 24 * 40, 55, late = 22, age = 60 * 24 * 40)
        )
    }
}
