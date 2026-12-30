package dev.fabi.holdshort

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import dev.fabi.holdshort.core.Change
import dev.fabi.holdshort.core.ChangeKind
import dev.fabi.holdshort.data.FlightRepository
import dev.fabi.holdshort.data.LiveFlight
import dev.fabi.holdshort.data.Notifier
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Fills the app with sample flights and posts one sample alert and the live notification. */
@AndroidEntryPoint
class SeedReceiver : BroadcastReceiver() {
    @Inject lateinit var repository: FlightRepository

    @Inject lateinit var notifier: Notifier

    @Inject lateinit var live: LiveFlight

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            val samples = Samples.all(Instant.now())
            // "--es only in_air" shows a single one, to look at its live notification.
            val only = intent.getStringExtra("only")
            if (only != null) repository.deleteAll()
            // "--es reg D-AIZS" makes the flights wait for this real aircraft, to look at where it is now.
            // "--es callsign DLH22C" does the same for a flight in the air.
            val reg = intent.getStringExtra("reg")
            val callsign = intent.getStringExtra("callsign")
            samples.filterKeys { only == null || it == only }.values.forEach {
                repository.add(
                    it.copy(
                        registration = reg ?: it.registration,
                        icao24 = it.icao24.takeIf { reg == null },
                        callsign = callsign ?: it.callsign
                    )
                )
            }
            live.update()
            notifier.announce(
                samples.getValue("delayed"),
                listOf(
                    Change(ChangeKind.GATE, "LH1112 departs from gate B12", "Was gate B14. At Frankfurt Main Airport."),
                    Change(ChangeKind.DELAY, "LH1112 now departs 15:10", "Was 14:35.")
                )
            )
            pending.finish()
        }
    }
}
