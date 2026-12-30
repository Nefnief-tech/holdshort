package dev.fabi.holdshort.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.fabi.holdshort.MainActivity
import dev.fabi.holdshort.R
import dev.fabi.holdshort.core.Change
import dev.fabi.holdshort.core.ChangeKind
import dev.fabi.holdshort.core.Flight
import dev.fabi.holdshort.core.FlightStatus
import dev.fabi.holdshort.core.LIVE_HOLD
import dev.fabi.holdshort.core.LIVE_LENGTH
import dev.fabi.holdshort.core.liveOf
import dev.fabi.holdshort.core.liveSpan
import dev.fabi.holdshort.core.liveView
import dev.fabi.holdshort.core.nextLive
import dev.fabi.holdshort.ui.DarkColors
import dev.fabi.holdshort.ui.LightColors
import dev.fabi.holdshort.ui.View
import dev.fabi.holdshort.ui.loadAircraft
import java.time.Clock
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

const val EXTRA_FLIGHT_ID = "flight"
private const val LIVE = "live"

private fun Context.accent(): Int {
    val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    return (if (night) DarkColors else LightColors).accent.toArgb()
}

/** What all notifications about a flight share: its color, and that a tap opens it. */
private fun Context.flightNotification(flight: Flight, channel: String, @DrawableRes icon: Int) = NotificationCompat.Builder(this, channel)
    .setSmallIcon(icon)
    .setColor(accent())
    .setContentIntent(openApp(flight))

private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

/** Leads to [flight], or to the list without one. */
fun Context.openApp(flight: Flight?): PendingIntent {
    val open = Intent(this, MainActivity::class.java).putExtra(EXTRA_FLIGHT_ID, flight?.id)
    return PendingIntent.getActivity(this, flight?.id.hashCode(), open, FLAGS)
}

/** Notifications crop pictures to at most 16:9, which would cut off nose and tail. */
private fun padded(aircraft: Bitmap): Bitmap = createBitmap(480, 270).also { box ->
    val height = 480f * aircraft.height / aircraft.width
    Canvas(box).drawBitmap(aircraft, null, RectF(0f, (270 - height) / 2, 480f, (270 + height) / 2), null)
}

private fun Context.mayNotify() = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

/** Interrupts for news. */
@Singleton
class Notifier @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)

    init {
        // One channel per kind, so the system settings can mute each.
        val names = mapOf(
            ChangeKind.DELAY to "Delays",
            ChangeKind.GATE to "Gates",
            ChangeKind.STATUS to "Status",
            ChangeKind.CONNECTION to "Connections"
        )
        names.forEach { (kind, name) ->
            manager.createNotificationChannel(NotificationChannel(kind.name, name, NotificationManager.IMPORTANCE_HIGH))
        }
    }

    /** News that arrives together is one notification: the most important first, the rest below. */
    @SuppressLint("MissingPermission") // mayNotify asks.
    fun announce(flight: Flight, changes: List<Change>) {
        val first = changes.firstOrNull() ?: return
        if (!context.mayNotify()) return
        val rest = changes.drop(1).joinToString("") {
            "\n${it.title.removePrefix("${flight.ident} ").replaceFirstChar(Char::uppercase)}. ${it.body}"
        }
        val notification = context.flightNotification(flight, first.kind.name, iconOf(first.kind, flight.status.value))
            .setContentTitle(first.title)
            .setContentText(first.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(first.body + rest))
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .build()
        // Newer news of the same kind replaces the older one.
        manager.notify("${flight.id}/${first.kind}", 0, notification)
    }

    @DrawableRes
    private fun iconOf(kind: ChangeKind, status: FlightStatus): Int = when {
        kind == ChangeKind.DELAY -> R.drawable.ic_schedule
        kind == ChangeKind.CONNECTION -> R.drawable.ic_warning
        kind == ChangeKind.GATE || status == FlightStatus.BOARDING -> R.drawable.ic_door_open
        status == FlightStatus.CANCELLED -> R.drawable.ic_cancel
        status == FlightStatus.DIVERTED -> R.drawable.ic_alt_route
        status.down -> R.drawable.ic_flight_land
        else -> R.drawable.ic_flight_takeoff
    }
}

/**
 * Keeps one silent notification with the flight that matters now, which Android 16 and later also show on the lock screen
 * and in the status bar. It redraws itself without a connection: on board there is none. The widgets are redrawn with it.
 */
@Singleton
class LiveFlight @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val repository: FlightRepository,
    private val settings: SettingsStore,
    private val widgets: Widgets,
    private val clock: Clock
) {
    private val manager = NotificationManagerCompat.from(context)
    private val lock = Mutex()

    init {
        val channel = NotificationChannel(LIVE, "Live flight", NotificationManager.IMPORTANCE_DEFAULT)
        channel.setSound(null, null)
        manager.createNotificationChannel(channel)
    }

    @SuppressLint("MissingPermission") // mayNotify asks.
    suspend fun update(): Unit = lock.withLock {
        val now = clock.instant()
        val all = repository.flights.first()
        val chosen = settings.current()
        widgets.draw(all, now, chosen.widgets)
        val flights = if (chosen.live && context.mayNotify()) all else emptyList()
        val hidden = settings.hiddenLive()
        val flight = liveOf(flights, hidden, now)
        if (flight == null) {
            manager.cancel(LIVE, 0)
        } else if (context.mayNotify()) {
            manager.notify(LIVE, 0, draw(flight, now))
        }

        // Not WorkManager: with the screen off it held this back for half an hour. This alarm never wakes the phone, but
        // is there as soon as somebody does. After a restart the next refresh sets it again.
        val alarms = context.getSystemService(AlarmManager::class.java)
        val again = PendingIntent.getBroadcast(context, 0, Intent(context, LiveReceiver::class.java), FLAGS)
        val wait = listOfNotNull(nextLive(flights, hidden, now), widgets.next(all, now)).minOrNull()
        if (wait == null) alarms.cancel(again) else alarms.set(AlarmManager.RTC, (now + wait).toEpochMilli(), again)
    }

    /** Swiped away: leave this flight alone, but show the next one. */
    suspend fun hide(id: String) {
        settings.hideLive(id)
        update()
    }

    fun draw(flight: Flight, now: Instant): Notification {
        val view = liveView(flight, now)
        val hide = PendingIntent.getBroadcast(
            context,
            flight.id.hashCode(),
            Intent(context, LiveReceiver::class.java).setAction("hide").putExtra(EXTRA_FLIGHT_ID, flight.id),
            FLAGS
        )
        val builder = context.flightNotification(flight, LIVE, R.drawable.ic_plane)
        val color = context.accent()
        val track = NotificationCompat.ProgressStyle()
            .setProgressSegments(
                listOf(LIVE_HOLD, LIVE_LENGTH - LIVE_HOLD).map {
                    NotificationCompat.ProgressStyle.Segment(it).setColor(color)
                }
            )
            .setProgressPoints(listOf(NotificationCompat.ProgressStyle.Point(LIVE_HOLD).setColor(color)))
            .setProgressTrackerIcon(IconCompat.createWithResource(context, R.drawable.ic_plane).setTint(color))
            .setProgress(view.progress)
        builder
            .setSubText(view.header)
            // Only here: in an alert it would cut the news short.
            .setLargeIcon(loadAircraft(context.assets, flight, View.ANGLE)?.let(::padded))
            .setContentTitle(view.title)
            .setContentText(view.text)
            .setStyle(track)
            .setOngoing(true)
            .setRequestPromotedOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setShortCriticalText(view.chip)
            .setShowWhen(view.until != null)
            .setDeleteIntent(hide)
        view.until?.let { builder.setWhen(it.toEpochMilli()).setUsesChronometer(true).setChronometerCountDown(true) }
        // Goes by itself even if nothing runs any more to take it away.
        liveSpan(flight)?.let { builder.setTimeoutAfter(Duration.between(now, it.endInclusive).toMillis().coerceAtLeast(1)) }
        // Ongoing ones can't be swiped away before Android 14.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) builder.addAction(R.drawable.ic_cancel, "Stop following", hide)
        return builder.build()
    }
}

/** Runs when it is time to redraw, or with a flight when its notification was swiped away. Needs no connection. */
@AndroidEntryPoint
class LiveReceiver : BroadcastReceiver() {
    @Inject lateinit var live: LiveFlight

    override fun onReceive(context: Context, intent: Intent) {
        val swiped = intent.getStringExtra(EXTRA_FLIGHT_ID)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (swiped != null) live.hide(swiped) else live.update()
            } finally {
                pending.finish()
            }
        }
    }
}
