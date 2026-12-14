// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.swent.shifter.ui.event

import com.swent.shifter.R
import com.swent.shifter.ui.components.BackStackMessage

/**
 * How the join screen tells My Events, under it, that a request was sent, with the event's title:
 * left by the join screen as it leaves, and said by My Events (see [BackStackMessage]).
 */
val RequestSent =
    BackStackMessage<String>("requestSentTo") { resources, eventTitle ->
      resources.getString(R.string.join_event_request_sent, eventTitle)
    }
