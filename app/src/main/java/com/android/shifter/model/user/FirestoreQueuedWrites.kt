// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.model.user

import android.database.sqlite.SQLiteDatabase
import com.google.firebase.firestore.FirebaseFirestore
import java.net.URLEncoder

/**
 * Whether the cache of [firestore], which must be terminated, still holds a write of any account
 * that the backend has not confirmed (#999).
 *
 * Firestore keeps the writes of every account in one table of its SQLite cache, `mutations`, and
 * deletes each row once the backend confirmed it: the table is empty exactly when no account, the
 * one signed in or any other, has a write left to send. Its public API only answers for the account
 * signed in ([FirebaseFirestore.waitForPendingWrites]), so the table is read directly, read-only,
 * once the instance has closed it.
 *
 * The file and the table belong to the SDK, not to its API: a missing file, a missing table or any
 * other failure throws, which the caller must take as "maybe", never as "none".
 */
fun hasQueuedWrites(firestore: FirebaseFirestore): Boolean {
  val app = firestore.app
  val file = app.applicationContext.getDatabasePath(databaseName(app.name, app.options.projectId))
  check(file.exists()) { "Firestore's cache is not at ${file.name}" }
  SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
    db.rawQuery("SELECT EXISTS (SELECT 1 FROM mutations)", null).use { row ->
      check(row.moveToFirst()) { "Firestore's queue could not be read" }
      return row.getInt(0) != 0
    }
  }
}

/** The name the SDK (`SQLitePersistence.databaseName`) gives the cache of the default database. */
private fun databaseName(persistenceKey: String, projectId: String?): String =
    listOf("firestore", persistenceKey, checkNotNull(projectId), DEFAULT_DATABASE).joinToString(
        "."
    ) {
      URLEncoder.encode(it, "utf-8")
    }

private const val DEFAULT_DATABASE = "(default)"
