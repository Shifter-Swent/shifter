// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.chat

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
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
 * The one store of the markers for the whole process, in the file `read_markers` of the app: two
 * stores on the same file would throw. A corrupt file is replaced by an empty one, so the markers
 * are lost but can be written again.
 */
private val Context.readMarkers: DataStore<Preferences> by
    preferencesDataStore(
        "read_markers",
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
    )

/**
 * The [ReadMarkerRepository] of the app, kept in [dataStore], a file of the app on this phone.
 *
 * Each marker is stored as the ISO-8601 text of its [Instant], which keeps every digit of the
 * backend's time: a marker rounded down to the millisecond would leave the last message read
 * counted as unread.
 *
 * @param dataStore where the markers are kept. The app passes the one of [of]; a test passes one on
 *   a temporary file.
 */
class DataStoreReadMarkerRepository(private val dataStore: DataStore<Preferences>) :
    ReadMarkerRepository {

  override fun lastRead(userId: String, channel: ChatChannelId): Flow<Instant?> {
    val key = keyOf(userId, channel)
    return dataStore.data
        // A file that cannot be read loses the markers only while it fails: every channel then
        // reads as unread, and the file is read again [RETRY_DELAY_MILLIS] later, so the markers
        // and the next moves show again once it can be read.
        .retryWhen { cause, _ ->
          if (cause !is IOException) throw cause
          emit(emptyPreferences())
          delay(RETRY_DELAY_MILLIS)
          true
        }
        .map { preferences -> preferences[key]?.let(Instant::parse) }
        .distinctUntilChanged()
  }

  override suspend fun markRead(userId: String, channel: ChatChannelId, upTo: Instant) {
    val key = keyOf(userId, channel)
    // One edit reads and writes at once, so two calls in a row cannot move the marker back.
    dataStore.edit { preferences ->
      val stored = preferences[key]?.let(Instant::parse)
      if (stored == null || upTo.isAfter(stored)) preferences[key] = upTo.toString()
    }
  }

  override suspend fun forget(userId: String) {
    val prefix = URLEncoder.encode(userId, "UTF-8") + "/"
    dataStore.edit { markers ->
      markers.asMap().keys.filter { it.name.startsWith(prefix) }.forEach { markers -= it }
    }
  }

  companion object {
    /** How long [lastRead] waits before reading the file again after it could not be read. */
    private const val RETRY_DELAY_MILLIS = 5_000L

    /** The repository of the app, on the file of [context]'s application. */
    fun of(context: Context): DataStoreReadMarkerRepository =
        DataStoreReadMarkerRepository(context.applicationContext.readMarkers)

    /**
     * The key of the marker of [userId] in [channel]. Each part is URL-encoded, so no id can make
     * two markers share a key, whatever characters it holds.
     */
    private fun keyOf(userId: String, channel: ChatChannelId): Preferences.Key<String> {
      val channelParts =
          when (channel) {
            is ChatChannelId.Team -> listOf("team", channel.eventId, channel.teamId)
            is ChatChannelId.General -> listOf("general", channel.eventId)
            is ChatChannelId.Admin -> listOf("admin", channel.eventId)
            is ChatChannelId.Direct -> listOf("direct", channel.eventId, channel.otherUserId)
          }
      return stringPreferencesKey(
          (listOf(userId) + channelParts).joinToString("/") { URLEncoder.encode(it, "UTF-8") }
      )
    }
  }
}
