// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.sync

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen

/**
 * The one store of the sync times for the whole process, in the file `sync_times` of the app: two
 * stores on the same file would throw. A corrupt file is replaced by an empty one, so the times are
 * lost until the next sync writes them again.
 */
private val Context.syncTimes: DataStore<Preferences> by
    preferencesDataStore(
        "sync_times",
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
    )

/**
 * The [SyncTimeRepository] of the app, kept in [dataStore], a file of the app on this phone, as
 * `DataStoreReadMarkerRepository` keeps the read markers. Each time is stored as the ISO-8601 text
 * of its [Instant].
 *
 * @param dataStore where the times are kept. The app passes the one of [of]; a test passes one on a
 *   temporary file.
 */
class DataStoreSyncTimeRepository(private val dataStore: DataStore<Preferences>) :
    SyncTimeRepository {

  override fun lastSynced(userId: String, scope: SyncScope): Flow<Instant?> {
    val key = keyOf(userId, scope)
    return dataStore.data
        // A file that cannot be read loses the times only while it fails: the screens then say
        // nothing of when they synced, and the file is read again [RETRY_DELAY_MILLIS] later.
        .retryWhen { cause, _ ->
          if (cause !is IOException) throw cause
          emit(emptyPreferences())
          delay(RETRY_DELAY_MILLIS)
          true
        }
        .map { preferences -> preferences[key]?.let(Instant::parse) }
        .distinctUntilChanged()
  }

  // One edit reads and writes at once, so two calls in a row cannot move the time back.
  override suspend fun markSynced(userId: String, scope: SyncScope, at: Instant) = editTimes {
    val key = keyOf(userId, scope)
    val stored = it[key]?.let(Instant::parse)
    if (stored == null || at.isAfter(stored)) it[key] = at.toString()
  }

  override suspend fun forget(userId: String) = editTimes { times ->
    val prefix = encode(userId) + "/"
    times.asMap().keys.filter { it.name.startsWith(prefix) }.forEach { times -= it }
  }

  /**
   * Applies [transform] to the stored times, in one read and write. Discards the preferences that
   * [edit] answers, as [markSynced] and [forget] answer nothing.
   */
  private suspend fun editTimes(transform: suspend (MutablePreferences) -> Unit) =
      dataStore.edit(transform).let {}

  companion object {
    /** How long [lastSynced] waits before reading the file again after it could not be read. */
    private const val RETRY_DELAY_MILLIS = 5_000L

    /** The repository of the app, on the file of [context]'s application. */
    fun of(context: Context): DataStoreSyncTimeRepository =
        DataStoreSyncTimeRepository(context.applicationContext.syncTimes)

    /**
     * The key of the time of [userId] in [scope]. Each part is URL-encoded, so no id can make two
     * times share a key, whatever characters it holds.
     */
    private fun keyOf(userId: String, scope: SyncScope): Preferences.Key<String> {
      val scopeParts =
          when (scope) {
            SyncScope.MyEvents -> listOf("myEvents")
            is SyncScope.Event -> listOf("event", scope.eventId)
          }
      return stringPreferencesKey(
          (listOf(userId) + scopeParts).joinToString("/", transform = ::encode)
      )
    }

    private fun encode(part: String): String = URLEncoder.encode(part, "UTF-8")
  }
}
