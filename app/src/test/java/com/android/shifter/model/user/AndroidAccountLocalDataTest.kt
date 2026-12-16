// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.swent.shifter.model.chat.ChatChannelId
import com.swent.shifter.model.chat.FakeReadMarkerRepository
import com.swent.shifter.model.sync.FakeSyncTimeRepository
import com.swent.shifter.model.sync.SyncScope
import java.io.File
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What the phone keeps of one account goes, and nothing of any other account does: files, read
 * markers and sync times.
 */
@RunWith(RobolectricTestRunner::class)
class AndroidAccountLocalDataTest {

  private val context = RefusingContext(ApplicationProvider.getApplicationContext())
  private val readMarkers = FakeReadMarkerRepository()
  private val syncTimes = FakeSyncTimeRepository()
  private val localData = fresh()

  @Test
  fun deletion_isRememberedUntilItIsEnded() {
    assertTrue(localData.pendingDeletions().isEmpty())

    assertTrue(localData.startDeletion(UID))
    // Read through another instance, as the next launch does: only what was written counts.
    assertEquals(setOf(UID), fresh().pendingDeletions())

    assertTrue(localData.endDeletion(UID))
    assertTrue(fresh().pendingDeletions().isEmpty())
  }

  @Test
  fun deletion_ofOneAccount_neverDiscardsAnother() {
    localData.startDeletion(UID)
    localData.startDeletion(OTHER)

    assertEquals(setOf(UID, OTHER), fresh().pendingDeletions())

    localData.endDeletion(UID)

    assertEquals("the other account still owes it", setOf(OTHER), fresh().pendingDeletions())
  }

  @Test
  fun clear_removesTheFilesAndMarkersOfThatAccountAlone() = runTest {
    val channel = ChatChannelId.General("event-1")
    readMarkers.markRead(UID, channel, NOON)
    readMarkers.markRead(OTHER, channel, NOON)
    ACCOUNT_FILES.forEach { file ->
      prefs(file, UID).edit(commit = true) { putString("k", "v") }
      prefs(file, OTHER).edit(commit = true) { putString("k", "v") }
    }

    localData.clear(UID)

    assertNull(readMarkers.lastRead(UID, channel).first())
    assertEquals(NOON, readMarkers.lastRead(OTHER, channel).first())
    ACCOUNT_FILES.forEach { file ->
      // The file itself, not what it reads as: an unreadable one reads as empty.
      assertFalse(file, prefsFile(file, UID).exists())
      assertEquals(file, "v", prefs(file, OTHER).getString("k", null))
    }

    // Again, as an interrupted cleanup is run again: there is nothing left and it still succeeds.
    localData.clear(UID)
  }

  @Test
  fun clear_forgetsTheSyncTimesOfThatAccountAlone() = runTest {
    val event = SyncScope.Event("event-1")
    syncTimes.markSynced(UID, event, NOON)
    syncTimes.markSynced(UID, SyncScope.MyEvents, NOON)
    syncTimes.markSynced(OTHER, event, NOON)

    localData.clear(UID)

    assertNull(syncTimes.lastSynced(UID, event).first())
    assertNull(syncTimes.lastSynced(UID, SyncScope.MyEvents).first())
    assertEquals(NOON, syncTimes.lastSynced(OTHER, event).first())
  }

  @Test
  fun unsyncedMark_isRememberedUntilThatMarkIsSynced() {
    assertTrue(localData.unsyncedAccounts().isEmpty())

    val mark = localData.markUnsynced(UID)

    assertNotNull(mark)
    assertEquals(setOf(UID), fresh().unsyncedAccounts())
    assertTrue(localData.markSynced(UID, mark!!)) // Just asserted not null.
    assertTrue(fresh().unsyncedAccounts().isEmpty())
    // Again, as a confirmation that comes twice: there is nothing left and it still succeeds.
    assertTrue(localData.markSynced(UID, mark))
  }

  @Test
  fun markSynced_withAnEarlierMark_keepsTheLaterOne() {
    val earlier = localData.markUnsynced(UID)!! // Kept: Robolectric's commit succeeds.
    val later = localData.markUnsynced(UID)

    assertNotEquals(earlier, later)
    assertTrue(localData.markSynced(UID, earlier))
    assertEquals("the later sign-out is still owed", setOf(UID), fresh().unsyncedAccounts())
  }

  @Test
  fun unsyncedMark_ofOneAccount_neverTouchesAnother() {
    val mark = localData.markUnsynced(UID)!! // Kept: Robolectric's commit succeeds.
    localData.markUnsynced(OTHER)

    localData.markSynced(UID, mark)

    assertEquals(setOf(OTHER), fresh().unsyncedAccounts())
    assertEquals("a deletion is another file", emptySet<String>(), fresh().pendingDeletions())
  }

  @Test
  fun markUnsynced_whenThePhoneRefusesTheWrite_keepsTheEarlierMark() {
    val earlier = localData.markUnsynced(UID)!! // Kept: the phone still accepts writes.
    context.refuse = true

    assertNull(localData.markUnsynced(UID))

    context.refuse = false
    // Only the earlier mark is stored, so its confirmation forgets the account.
    assertTrue(localData.markSynced(UID, earlier))
    assertTrue(fresh().unsyncedAccounts().isEmpty())
  }

  @Test
  fun markSynced_whenThePhoneRefusesTheWrite_keepsTheAccountOwed() {
    val mark = localData.markUnsynced(UID)!! // Kept: the phone still accepts writes.
    context.refuse = true

    assertFalse(localData.markSynced(UID, mark))

    context.refuse = false
    assertEquals(setOf(UID), fresh().unsyncedAccounts())
  }

  @Test
  fun endDeletion_keepsTheUnsyncedMark() {
    localData.startDeletion(UID)
    localData.markUnsynced(UID)

    assertTrue(localData.endDeletion(UID))

    assertEquals("the account can still send it", setOf(UID), fresh().unsyncedAccounts())
    assertTrue(fresh().pendingDeletions().isEmpty())
  }

  @Test
  fun finishDeletion_forgetsTheUnsyncedMarkOfThatAccountAlone() {
    localData.startDeletion(UID)
    localData.markUnsynced(UID)
    localData.markUnsynced(OTHER)

    assertTrue(localData.finishDeletion(UID))

    assertEquals("nobody can send what it left", setOf(OTHER), fresh().unsyncedAccounts())
    assertTrue(fresh().pendingDeletions().isEmpty())
  }

  @Test
  fun finishDeletion_whenThePhoneRefusesToForgetTheMark_keepsTheDeletionOwed() {
    localData.startDeletion(UID)
    localData.markUnsynced(UID)
    context.refuse = true

    assertFalse(localData.finishDeletion(UID))

    context.refuse = false
    assertEquals(setOf(UID), fresh().unsyncedAccounts())
    assertEquals(setOf(UID), fresh().pendingDeletions())
    assertTrue(fresh().cachesToClear().isEmpty())
  }

  @Test
  fun finishDeletion_marksTheCacheInTheWriteThatForgetsTheDeletion() {
    localData.startDeletion(UID)
    localData.startDeletion(OTHER)

    assertTrue(localData.finishDeletion(UID))

    assertEquals(setOf(UID), fresh().cachesToClear())
    assertEquals("the other deletion is still owed", setOf(OTHER), fresh().pendingDeletions())
    // Again, as a deletion finished twice: the cache is still marked once.
    assertTrue(localData.finishDeletion(UID))
    assertEquals(setOf(UID), fresh().cachesToClear())
  }

  @Test
  fun finishDeletion_whenThePhoneRefusesToForgetTheDeletion_keepsItOwedAndTheCacheUnmarked() {
    localData.startDeletion(UID)
    context.refuse = true

    assertFalse(localData.finishDeletion(UID))

    context.refuse = false
    assertEquals(setOf(UID), fresh().pendingDeletions())
    assertTrue(fresh().cachesToClear().isEmpty())
  }

  @Test
  fun finishDeletion_whenThePhoneRefuses_keepsACacheMarkAlreadyOwed() {
    localData.startDeletion(UID)
    localData.finishDeletion(UID)
    localData.startDeletion(UID)
    context.refuse = true

    assertFalse(localData.finishDeletion(UID))

    context.refuse = false
    assertEquals("an earlier cleanup is still owed", setOf(UID), fresh().cachesToClear())
  }

  @Test
  fun cacheCleared_forgetsOnlyTheCleanupsItWasGiven() {
    listOf(UID, OTHER).forEach {
      localData.startDeletion(it)
      localData.finishDeletion(it)
    }

    assertTrue(localData.cacheCleared(setOf(UID)))
    // Again, and with nothing owed: it changes nothing and still succeeds.
    assertTrue(localData.cacheCleared(setOf(UID)))

    assertEquals("a later deletion is still owed", setOf(OTHER), fresh().cachesToClear())
  }

  @Test
  fun cacheCleared_whenThePhoneRefusesTheWrite_keepsTheCleanupOwed() {
    localData.startDeletion(UID)
    localData.finishDeletion(UID)
    context.refuse = true

    assertFalse(localData.cacheCleared(setOf(UID)))

    context.refuse = false
    assertEquals(setOf(UID), fresh().cachesToClear())
  }

  @Test
  fun rememberDeleted_keepsTheAccountsAcrossLaunches() {
    assertTrue(localData.knownDeleted().isEmpty())

    assertTrue(localData.rememberDeleted(setOf(UID, OTHER)))
    // Again, and with nothing new: it changes nothing and still succeeds.
    assertTrue(localData.rememberDeleted(setOf(UID)))
    assertTrue(localData.rememberDeleted(emptySet()))

    assertEquals(setOf(UID, OTHER), fresh().knownDeleted())
    assertTrue("none of them is a deletion owed", fresh().pendingDeletions().isEmpty())
  }

  @Test
  fun rememberDeleted_whenThePhoneRefusesTheWrite_keepsOnlyWhatItKeptBefore() {
    localData.rememberDeleted(setOf(UID))
    context.refuse = true

    assertFalse(localData.rememberDeleted(setOf(UID, OTHER)))

    context.refuse = false
    assertEquals(setOf(UID), fresh().knownDeleted())
  }

  /** A store over the same files, as a later launch builds. */
  private fun fresh() =
      AndroidAccountLocalData(context, readMarkers, syncTimes) { _, cleanup -> cleanup() }

  private fun prefs(file: String, uid: String) =
      context.getSharedPreferences("${file}_$uid", Context.MODE_PRIVATE)

  private fun prefsFile(file: String, uid: String) =
      File(context.dataDir, "shared_prefs/${file}_$uid.xml")

  /**
   * A context whose preferences report every `commit` refused while [refuse] is set, after making
   * the change, as Android does when the disk write fails after the change in memory.
   */
  private class RefusingContext(base: Context) : ContextWrapper(base) {
    var refuse = false

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
      val prefs = super.getSharedPreferences(name, mode)
      return object : SharedPreferences by prefs {
        override fun edit(): SharedPreferences.Editor {
          val editor = prefs.edit()
          return object : SharedPreferences.Editor by editor {
            override fun commit(): Boolean = editor.commit() && !refuse
          }
        }
      }
    }
  }

  private companion object {
    /** The files kept per account, which the cleanup deletes: notifications and tutorials. */
    val ACCOUNT_FILES = listOf("notification_shown_items", "notification_seen", "tutorial_progress")

    const val UID = "uid-1"
    const val OTHER = "uid-2"
    val NOON: Instant = Instant.parse("2026-01-01T12:00:00Z")
  }
}
