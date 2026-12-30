package dev.fabi.holdshort.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import dev.fabi.holdshort.core.Baseline
import dev.fabi.holdshort.core.Flight
import dev.fabi.holdshort.core.WireJson
import kotlinx.coroutines.flow.Flow

/** The flight is stored as one JSON snapshot: it is always read and replaced as a whole. */
@Entity(tableName = "flight")
data class FlightRow(
    @PrimaryKey val id: String,
    val snapshot: String,
    /** What the user has been told so far; see [Baseline]. */
    val baseline: String,
    /** Epoch millis of the last refresh try, successful or not, so failures back off. */
    val attemptedAt: Long
) {
    val flight: Flight get() = WireJson.decodeFromString(snapshot)
    val known: Baseline get() = WireJson.decodeFromString(baseline)
}

fun rowOf(flight: Flight, baseline: Baseline, attemptedAt: Long) =
    FlightRow(flight.id, WireJson.encodeToString(flight), WireJson.encodeToString(baseline), attemptedAt)

/** Spend per provider and period ("2026-12" or "2026-12-26"). */
@Entity(tableName = "usage", primaryKeys = ["provider", "period"])
data class UsageRow(val provider: String, val period: String, val spent: Int)

@Dao
interface FlightDao {
    @Query("SELECT * FROM flight")
    fun observeAll(): Flow<List<FlightRow>>

    @Query("SELECT * FROM flight WHERE id = :id")
    fun observe(id: String): Flow<FlightRow?>

    @Query("SELECT * FROM flight")
    suspend fun all(): List<FlightRow>

    @Query("SELECT * FROM flight WHERE id = :id")
    suspend fun get(id: String): FlightRow?

    @Upsert
    suspend fun put(row: FlightRow)

    /** Updates only, so a refresh that finishes late can't resurrect a deleted flight. */
    @Query("UPDATE flight SET snapshot = :snapshot, baseline = :baseline, attemptedAt = :attemptedAt WHERE id = :id")
    suspend fun update(id: String, snapshot: String, baseline: String, attemptedAt: Long): Int

    @Query("UPDATE flight SET attemptedAt = :at WHERE id = :id")
    suspend fun markAttempt(id: String, at: Long)

    @Query("DELETE FROM flight WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM flight")
    suspend fun deleteAll()

    @Query("SELECT * FROM usage WHERE period IN (:periods)")
    fun observeUsage(periods: List<String>): Flow<List<UsageRow>>

    @Query("SELECT spent FROM usage WHERE provider = :provider AND period = :period")
    suspend fun spent(provider: String, period: String): Int?

    @Upsert
    suspend fun putUsage(row: UsageRow)

    @Transaction
    suspend fun spendIf(provider: String, period: String, cost: Int, allowed: (Int) -> Boolean): Boolean {
        val spent = spent(provider, period) ?: 0
        if (!allowed(spent)) return false
        putUsage(UsageRow(provider, period, spent + cost))
        return true
    }
}

@Database(entities = [FlightRow::class, UsageRow::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun flights(): FlightDao
}
