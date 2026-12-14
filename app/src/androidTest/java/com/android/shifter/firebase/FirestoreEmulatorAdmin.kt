// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5 <noreply@anthropic.com>
package com.swent.shifter.firebase

import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Test setup and cleanup only: the emulator's owner token bypasses client rules on the local
 * emulator.
 */
object FirestoreEmulatorAdmin {
  suspend fun deleteDocument(path: String) =
      request("DELETE", "/$path") { status ->
        check(status in 200..299 || status == 404) { "Emulator cleanup failed for $path: $status" }
      }

  /**
   * Whether the document at [path] exists, whatever `firestore.rules` say, so a test can check that
   * a document nobody may read any more is really gone.
   */
  suspend fun documentExists(path: String): Boolean {
    var status = 0
    request("GET", "/$path") { status = it }
    check(status == 200 || status == 404) { "Emulator read failed for $path: $status" }
    return status == 200
  }

  /**
   * The strings of the array [field] of the document at [path], whatever `firestore.rules` say, so
   * a test can check a document its signed-in user may no longer read; null when the document or
   * the field is absent.
   */
  suspend fun stringList(path: String, field: String): List<String>? {
    var document: JSONObject? = null
    request("GET", "/$path", onBody = { document = JSONObject(it) }) { status ->
      check(status == 200 || status == 404) { "Emulator read failed for $path: $status" }
    }
    val array =
        document?.optJSONObject("fields")?.optJSONObject(field)?.optJSONObject("arrayValue")
            ?: return null
    val values = array.optJSONArray("values") ?: return emptyList()
    return List(values.length()) { values.getJSONObject(it).getString("stringValue") }
  }

  /**
   * The names of the fields of the document at [path], whatever `firestore.rules` say, so a test
   * can check what the server holds rather than what a mapper reads from it; null when the document
   * is absent.
   */
  suspend fun fieldNames(path: String): Set<String>? {
    var document: JSONObject? = null
    request("GET", "/$path", onBody = { document = JSONObject(it) }) { status ->
      check(status == 200 || status == 404) { "Emulator read failed for $path: $status" }
    }
    val fields = document?.optJSONObject("fields") ?: return document?.let { emptySet() }
    return fields.keys().asSequence().toSet()
  }

  /**
   * The paths of the documents of the collection at [path], whatever `firestore.rules` say, so a
   * test can check what landed in a collection its signed-in user may not read, such as someone
   * else's inbox. At most 300, which no test reaches.
   */
  suspend fun documentPaths(path: String): List<String> {
    var listing: JSONObject? = null
    request("GET", "/$path?pageSize=300", onBody = { listing = JSONObject(it) }) { status ->
      check(status == 200) { "Emulator listing failed for $path: $status" }
    }
    val documents = listing?.optJSONArray("documents") ?: return emptyList()
    return List(documents.length()) {
      documents.getJSONObject(it).getString("name").substringAfter("/documents/")
    }
  }

  /**
   * Creates the document at [path] with [fields], whatever `firestore.rules` say, so a test can
   * store a document no client may write, such as a malformed one. Each value is null, a [String],
   * a [Boolean], an [Int] or a [Long], a [Double], an [Instant] or a [Timestamp], a nested [Map] or
   * a [List] of them, stored as null, a string, a boolean, an integer, a number, a timestamp, a map
   * or an array.
   */
  suspend fun createDocument(path: String, fields: Map<String, Any?>) {
    val parent = path.substringBeforeLast('/')
    val id = path.substringAfterLast('/')
    val body =
        JSONObject()
            .put(
                "fields",
                JSONObject().apply {
                  fields.forEach { (name, value) -> put(name, toValue(value)) }
                },
            )
            .toString()
    request("POST", "/$parent?documentId=$id", body) { status ->
      check(status in 200..299) { "Emulator setup failed for $path: $status" }
    }
  }

  /**
   * Stores [fields] at [path] whatever `firestore.rules` say, without deleting what is there, so a
   * listener on it sees one update and never an absent document. [createDocument] refuses a path
   * that is taken; this replaces it.
   */
  suspend fun writeDocument(path: String, fields: Map<String, Any?>) =
      commit(listOf(updateWrite(path, fields)))

  /**
   * Creates the documents of [documents], keyed by path, as [createDocument] does, in a single
   * commit: one round trip however many there are, at most 500.
   */
  suspend fun createDocuments(documents: Map<String, Map<String, Any?>>) =
      commit(
          documents.map { (path, fields) ->
            updateWrite(path, fields).put("currentDocument", JSONObject().put("exists", false))
          }
      )

  /**
   * Deletes the documents at [paths], as [deleteDocument] does, in a single commit: one round trip
   * however many there are, at most 500.
   */
  suspend fun deleteDocuments(paths: List<String>) =
      commit(paths.map { JSONObject().put("delete", name(it)) })

  /**
   * Makes [userIds] the participants of the event [eventId], which only the backend writes.
   *
   * @return the path of the created document, for the test to clean up.
   */
  suspend fun createParticipants(eventId: String, userIds: List<String>): String {
    val path = "eventParticipants/$eventId"
    createDocument(path, mapOf("participantIds" to userIds))
    return path
  }

  /** The write that stores [fields] at [path], which a precondition may then narrow. */
  private fun updateWrite(path: String, fields: Map<String, Any?>): JSONObject =
      JSONObject()
          .put(
              "update",
              JSONObject()
                  .put("name", name(path))
                  .put(
                      "fields",
                      JSONObject().apply {
                        fields.forEach { (field, value) -> put(field, toValue(value)) }
                      },
                  ),
          )

  private suspend fun commit(writes: List<JSONObject>) {
    val body = JSONObject().put("writes", JSONArray(writes)).toString()
    request("POST", ":commit", body) { status ->
      check(status in 200..299) { "Emulator commit failed: $status" }
    }
  }

  /** The full name the REST API gives the document at [path]. */
  private fun name(path: String): String =
      "projects/${projectId()}/databases/(default)/documents/$path"

  private fun projectId(): String = checkNotNull(FirebaseApp.getInstance().options.projectId)

  private fun toValue(value: Any?): JSONObject =
      when (value) {
        null -> JSONObject().put("nullValue", JSONObject.NULL)
        is String -> JSONObject().put("stringValue", value)
        is Boolean -> JSONObject().put("booleanValue", value)
        // The REST API takes 64-bit integers as strings.
        is Int,
        is Long -> JSONObject().put("integerValue", value.toString())
        // JSON has no NaN nor infinity, which the REST API takes as strings instead.
        is Double ->
            JSONObject()
                .put(
                    "doubleValue",
                    when {
                      value.isFinite() -> value
                      value.isNaN() -> "NaN"
                      value > 0 -> "Infinity"
                      else -> "-Infinity"
                    },
                )
        is Instant -> JSONObject().put("timestampValue", value.toString())
        is Timestamp ->
            JSONObject()
                .put(
                    "timestampValue",
                    Instant.ofEpochSecond(value.seconds, value.nanoseconds.toLong()).toString(),
                )
        is Map<*, *> ->
            JSONObject()
                .put(
                    "mapValue",
                    JSONObject()
                        .put(
                            "fields",
                            JSONObject().apply {
                              value.forEach { (name, nested) ->
                                put(name as String, toValue(nested))
                              }
                            },
                        ),
                )
        is List<*> ->
            JSONObject()
                .put(
                    "arrayValue",
                    JSONObject().put("values", JSONArray(value.map { toValue(it) })),
                )
        else -> throw IllegalArgumentException("Unsupported field value: $value")
      }

  /**
   * Sends [method] to the documents' URL followed by [suffix]: "/" and a path, or ":commit". A
   * successful answer's body goes to [onBody].
   */
  private suspend fun request(
      method: String,
      suffix: String,
      body: String? = null,
      onBody: (String) -> Unit = {},
      checkStatus: (Int) -> Unit,
  ) =
      withContext(Dispatchers.IO) {
        val url =
            URL(
                "http://${FirestoreEmulator.HOST}:${FirestoreEmulator.PORT}" +
                    "/v1/projects/${projectId()}/databases/(default)/documents$suffix"
            )
        val connection = url.openConnection() as HttpURLConnection
        try {
          connection.requestMethod = method
          connection.setRequestProperty("Authorization", "Bearer owner")
          connection.connectTimeout = 5_000
          connection.readTimeout = 5_000
          if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toByteArray()) }
          }
          checkStatus(connection.responseCode)
          if (connection.responseCode in 200..299) {
            onBody(connection.inputStream.bufferedReader().use { it.readText() })
          }
        } finally {
          connection.disconnect()
        }
      }
}
