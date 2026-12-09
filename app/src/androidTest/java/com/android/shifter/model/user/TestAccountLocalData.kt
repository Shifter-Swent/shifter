// Co-authored-by: Claude Opus 5 (1M context) <noreply@anthropic.com>
package com.swent.shifter.model.user

/** In memory, so an emulator kept between two runs carries no deletion from one into the next. */
class TestAccountLocalData : AccountLocalData {

  private val owed = mutableSetOf<String>()

  override fun pendingDeletions(): Set<String> = owed.toSet()

  override fun startDeletion(uid: String): Boolean {
    owed += uid
    return true
  }

  override suspend fun clear(uid: String) = Unit

  override fun endDeletion(uid: String): Boolean {
    owed -= uid
    return true
  }
}
