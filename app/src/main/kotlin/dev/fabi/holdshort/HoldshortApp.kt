package dev.fabi.holdshort

import android.app.Application
import android.content.Context
import androidx.hilt.work.HiltWorkerFactory
import androidx.room.Room
import androidx.work.Configuration
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.fabi.holdshort.core.AirportDrawings
import dev.fabi.holdshort.core.FlightSource
import dev.fabi.holdshort.data.AppDatabase
import dev.fabi.holdshort.data.FlightDao
import dev.fabi.holdshort.data.SettingsStore
import dev.fabi.holdshort.data.UsageLedger
import java.io.File
import java.time.Clock
import java.time.Duration
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import okhttp3.OkHttpClient

@HiltAndroidApp
class HoldshortApp :
    Application(),
    Configuration.Provider {
    @Inject lateinit var workers: HiltWorkerFactory

    override val workManagerConfiguration get() = Configuration.Builder().setWorkerFactory(workers).build()
}

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "holdshort.db").build()

    @Provides
    fun flights(db: AppDatabase): FlightDao = db.flights()

    @Provides
    @Named("paths")
    fun paths(@ApplicationContext context: Context): File = File(context.filesDir, "paths")

    @Provides
    @Singleton
    fun drawings(@ApplicationContext context: Context, clock: Clock) = AirportDrawings(
        OkHttpClient.Builder().callTimeout(Duration.ofSeconds(25)).build(),
        File(context.filesDir, "airports"),
        clock
    )

    @Provides
    fun clock(): Clock = Clock.systemUTC()

    @Provides
    @Singleton
    fun source(settings: SettingsStore, ledger: UsageLedger, clock: Clock): FlightSource {
        val http = OkHttpClient.Builder().callTimeout(Duration.ofSeconds(25)).build()
        return FlightSource(http, { settings.current().keys }, ledger, clock)
    }
}
