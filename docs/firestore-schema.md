<!-- Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com> -->
<!-- Co-authored-by: Claude Opus 5 <noreply@anthropic.com> -->

# Firestore schema

The single reference for how Shifter stores its data in Cloud Firestore. It replaces the
discussion in #103. When you change a collection, a field or a rule, update this file in the same
PR.

The source of truth stays the code: each entity has a `*Schema` object holding its collection and
field names, next to its mapper in `model/<entity>/`. This page explains how they fit together.

## Overview

```
users/{uid}
  ├── notifications/{id}
  ├── blockedUsers/{blockedUid}
  └── deletedEvents/{eventId}
publicProfiles/{uid}
deletionRequests/{uid}
events/{eventId}
  ├── teams/{teamId}
  │     └── liveLocations/{uid}
  ├── publicTeams/{teamId}
  ├── cover/image
  ├── shifts/{shiftId}
  ├── publicShifts/{shiftId}
  ├── missions/{missionId}
  │     └── checkIns/{uid}
  ├── reports/{reportId}
  └── membershipRequests/{uid}
eventParticipants/{eventId}
joinCodes/{code}
```

| Path | What it holds | Schema object |
|---|---|---|
| `users/{uid}` | A user's private profile, keyed by their Firebase Auth uid | `UserRepositoryFirestore` |
| `users/{uid}/notifications/{id}` | The user's inbox: a notification waiting for their phone | `InboxSchema` |
| `users/{uid}/blockedUsers/{blockedUid}` | Someone the user blocked, keyed by their uid | `BlockSchema` |
| `users/{uid}/deletedEvents/{eventId}` | The notice an event's deletion leaves to a member, keyed by the event | `DeletedEventSchema` |
| `publicProfiles/{uid}` | What any signed-in user may see of a user | `UserRepositoryFirestore` |
| `deletionRequests/{uid}` | What the administrative cleanup still has to remove for a deleted account | `UserRepositoryFirestore` |
| `events/{eventId}` | An event created by an organizer | `EventSchema` |
| `events/{eventId}/teams/{teamId}` | A team of the event | `TeamSchema` |
| `events/{eventId}/teams/{teamId}/liveLocations/{uid}` | Where a volunteer or the manager of the team is, keyed by their uid | `LiveLocationSchema` |
| `events/{eventId}/teams/staff/liveLocations/{uid}` | Where the event's organizer is, for its managers (#889): the staff channel, with no team document | `LiveLocationSchema`, `LiveLocationTarget.STAFF_CHANNEL` |
| `events/{eventId}/publicTeams/{teamId}` | What any signed-in user may see of a team, under the team's id | `PublicTeamSchema` |
| `events/{eventId}/cover/image` | The cover photo of the event, a JPEG | `EventCoverSchema` |
| `events/{eventId}/managers/{uid}` | The teams of the event a user manages, keyed by their uid | `ManagerIndexSchema` |
| `events/{eventId}/channels/general/messages/{messageId}` | A message of the event's general chat channel | `ChatMessageSchema` |
| `events/{eventId}/channels/admin/messages/{messageId}` | A message of the event's admin chat channel, for its organizer and managers | `ChatMessageSchema` |
| `events/{eventId}/reports/{reportId}` | A report of a message of the event, for its organizer to handle | `ReportSchema` |
| `events/{eventId}/shifts/{shiftId}` | A 2 h slot the organizer opened for volunteers to choose | `ShiftSchema` |
| `events/{eventId}/publicShifts/{shiftId}` | What any signed-in user may see of a shift, under the shift's id | `PublicShiftSchema` |
| `events/{eventId}/missions/{missionId}` | A task with its own time slot | `MissionSchema` |
| `events/{eventId}/missions/{missionId}/checkIns/{uid}` | A volunteer's presence at a mission, keyed by their uid | `CheckInSchema` |
| `events/{eventId}/membershipRequests/{uid}` | A volunteer's request to join, keyed by their uid | `MembershipRequestSchema` |
| `eventParticipants/{eventId}` | The accepted volunteers of an event | written by `MembershipRequestRepositoryFirestore` |
| `joinCodes/{code}` | The event a join code opens | `JoinCodeSchema` |

## Conventions

- **Ids come from the path, never from fields.** A document's own id and its parent event's id are
  read from the document path. Storing them as fields would create a second source of truth that
  could contradict the path.
- **References are ids only.** A manager, member or assignee is stored as a `users/{uid}` id. No
  profile data (name, email) is copied, because it would go stale. To show another user, read their
  `publicProfiles/{uid}`.
- **Instants are Firestore `Timestamp`s** with microsecond precision. Time slots are named
  `startAt` / `endAt` everywhere.
- **Enums are stored by name** (`"PENDING"`, `"MUSIC"`…).
- **Lists of ids** (`memberIds`, `assigneeIds`…): an absent field reads as an empty list. An
  explicit `null` or a non-string entry is rejected.
- **Malformed documents fail loudly.** A mapper throws `IllegalStateException` naming the entity,
  the document and the field, rather than returning `null` or a default. The shared readers live in
  `model/firestore/FirestoreMapperUtils.kt`; new mappers should use them.
- **Naming:** `teams` / `teamId` (not poles or sectors), `membershipRequests` (not applications),
  `startAt` / `endAt` (not `startsAt`).

## Collections

### `users/{uid}`

| Field | Type | Notes |
|---|---|---|
| `displayName` | string | |
| `email` | string | |
| `locationSharingEnabled` | bool | Opt-in, always `false` at creation |
| `createdAt` | timestamp | Set to the server time on creation. Read as `null` while the write is pending |
| `mode` | string | `UserMode` by name: `"VOLUNTEER"` or `"ORGANIZER"`. Saved at sign-in from the screen used, when the profile has none; changed in Settings. Absent on profiles from before modes. A value the app does not know is read as no mode |
| `notificationSettings` | map<string, bool> | Whether each kind of notification is on, keyed by `NotificationKind` name (e.g. `{"ANNOUNCEMENT": false}`). Changed one kind at a time in Settings. A missing map or kind is on. The rules accept booleans only, and a changed key must be a known kind; a kind the app does not know is skipped when read |
| `acceptedTermsVersion` | string | The version of the terms of use and the privacy policy the user last accepted (e.g. `"2026-11"`, as each page of `site/` states). Written with the profile, in the same commit: a profile is only created once the terms are accepted, so it always has one, apart from profiles created before #684. Read at sign-in and at launch: a profile without one, or with one older than `CURRENT_TERMS_VERSION` (compared as strings, as versions are year-month), is asked for the terms again; a newer one, accepted in a newer app, is not. Changed only together with `termsAcceptedAt`, and never removed. Accepting the same version again only moves `termsAcceptedAt`. The rules accept a non-empty string of at most 32 characters |
| `termsAcceptedAt` | timestamp | When the user accepted `acceptedTermsVersion`: the server's time, which the rules require, so a device cannot date an acceptance. Not read by the app, kept as a record |

Only its owner reads it: what others may see of a user lives in their public profile.

### `users/{uid}/notifications/{id}`

The user's inbox (#613): what happened for them, waiting for their phone. The app of the person who
acts adds a notification in the same batch or transaction as the action, with
`InboxDocs.documents`; the owner's phone reads it, shows it as an Android notification and deletes
it. It holds data, not text, so the recipient's phone writes the text in its own language. The
document id is generated by Firestore. Nobody writes in their own inbox: the one acting is never
told about their own action, and `InboxDocs.documents` leaves them out of the recipients, so an
action never fails because its writer forgot to.

The owner's phone reads it with `FirestoreNotificationInbox` (#616), oldest first by
`createdAt`, and deletes what it handled without waiting for the server, so that works offline;
a delete the rules refuse is logged and the notification comes back. A notification the app
cannot read is skipped and left in place, so it never blocks the others: one of a kind the app
does not know, shown once the app is updated, or a malformed one, which only a write outside
the app can leave and which is logged. Emptying an inbox for an account deletion goes the other
way: it reads the collection from the server, waits for every delete, and takes the
notifications the app cannot read with the rest.

| Field | Type | Notes |
|---|---|---|
| `kind` | string | `NotificationKind` by name, one of those with `inInbox` (table below). `MISSED_CHECK_IN` and `OPEN_SPOTS` are computed on the phone and never stored. A kind the app does not know is skipped when read, so a newer app can add one |
| `eventId` | string | The event the notification is about |
| `eventTitle` | string | Its title when the notification was written, so the phone shows it without reading the event |
| `senderId` | string | uid of the user whose action wrote it, always the signed-in writer |
| `data` | map of strings | The details of the kind, under the keys of `NotificationData.Key` (table below). A key the app does not know is left out when read |
| `createdAt` | timestamp | Server timestamp, equal to `request.time` |

| Kind | Written by | For | `data` keys |
|---|---|---|---|
| `NEW_APPLICATION` | applying (#595) | the event's organizer | `userName` |
| `APPLICATION_DECIDED` | accepting or rejecting (#603) | the volunteer | `decision`: `ACCEPTED` or `REJECTED` |
| `TEAM_CHANGED` | what changes `memberIds` (#599) | the team's manager | `change`: `JOINED` or `LEFT`, `userName`, `teamId`, `teamName`, and `missions` for `LEFT` only |
| `MISSION_ASSIGNED` | changing the assignees (#617), accepting a proposed schedule (`addAssignees`, #606: one per volunteer for all their new missions) | the volunteer | `change`: `ADDED` or `REMOVED`, `missions` (earliest first) |
| `MISSION_CHANGED` | changing a mission (#617) | its assignees | `missions`, `what`: `TIME`, `PLACE` or `TIME_AND_PLACE`, and `address` for the last two only, absent when the mission no longer has a place |
| `ANNOUNCEMENT` | sending an announcement (#618) | the channel's members: the participants for the general channel, the team's members and manager for a team's, the managers of the teams not being deleted for the admin channel | `channel`: a `ChannelKind` name, `teamId` and `teamName` for a team's channel only, `preview`: the text on one line, at most 80 characters with its "…". No `senderName`: the phone reads it from the sender's public profile |

`missions` holds one mission per line, `id|title|startAt|endAt` with the times in ISO-8601
(`MissionLine`): the title and times as they are once the action is done, so the phone shows them
without reading the mission, which may have changed again or be gone.

### `users/{uid}/blockedUsers/{blockedUid}`

The people the user blocked (#692): the chat hides their messages from the user in every channel
(#693), the rules hide the user's live position from them unless the user manages their team
(see `liveLocations` below), and no screen tells them. The refusal the rules return is nevertheless
one a raw Firestore client can tell from a position never shared, so the person blocked can infer
the block; see "A block hides where a volunteer goes next" below. The document id is the uid
blocked, so blocking someone twice writes the same document and unblocking them deletes it, and a
rule can tell in one read whether someone is blocked, as the direct messages will (#400).
`FirestoreBlockRepository` writes and deletes these documents without waiting for the server, so
blocking and unblocking work offline and show at once; a write the rules refuse is logged, and
Firestore undoes it on the phone. Emptying the list for an account deletion goes the other way: it
reads from the server and waits for every delete.

| Field | Type | Notes |
|---|---|---|
| `blockedAt` | timestamp | Server timestamp, equal to `request.time`. Read as an estimate while the write is pending. Blocking someone again renews it |

### `users/{uid}/deletedEvents/{eventId}`

What the deletion of an event leaves to those who were in it (#802), so it does not vanish from
their events without a reason. The organizer's app writes one for each accepted volunteer and
pending applicant, right after marking the event as being deleted and before its requests go,
and none when the event is over. The document id is the event's, so a retried deletion writes the
same document. Notices go a few at a time (`NOTICES_PER_BATCH`), as the rules of each read its
request and a batch may read 20 documents. The user's app reads them with
`EventRepository.getDeletedEvents` and removes one with `removeDeletedEvent`. Deleting the
account sweeps them with the inbox and the blocked users; what a sweep cannot reach is left to the
administrative cleanup (#817).

A notice and its event can exist together: the notices are written before the event is gone, so a
deletion interrupted and never finished leaves both. Whoever reads the notices must expect it (see
"Known gaps").

| Field | Type | Notes |
|---|---|---|
| `title` | string | The event's title when it was deleted |
| `startAt` | timestamp | When the event was to start |
| `endAt` | timestamp | When it was to end; the notice is of no use after it |

### `publicProfiles/{uid}`

Created on sign-in, in the same transaction as `users/{uid}`, and on the next sign-in for a profile
created before public profiles existed. It never holds sensitive data: an email or a phone number
stays in `users/{uid}`.

| Field | Type | Notes |
|---|---|---|
| `displayName` | string | Always the one of `users/{uid}` (checked by the rules), or `Deleted user` once `deleted` |
| `deleted` | boolean | Absent until the account is deleted, and read as `false` then. `true` marks the tombstone: the private profile is gone, the name is the fixed one, and neither can change again |

### `deletionRequests/{uid}`

What the administrative cleanup (#817) still has to remove for a deleted account: the data the
rules give to nobody, or to someone else, such as a position left under a deleted team, a name
copied into another user's inbox, or a team still naming the deleted uid as its `managerId` once
its index entry is gone. Written by the user being deleted, in the one commit that deletes their
private profile and writes the tombstone, and never read, changed or removed by a client: only
the maintainer's script touches it, through the Admin SDK, which does not go through the rules.

The three permissions the tombstone opens — dropping a rejected application, a manager index entry
and an assignment to an open mission — read it with `getAfter`, so they ride in that commit or
follow it, never precede it. Each costs document accesses against the 20 a batch may make: an
unassignment 6 (with its event, which it reads to stay closed while the event is being deleted,
#799), an index entry 3, an application 3, and the deletion's own three writes 7 together. So
three unassignments commit at once and nothing else with them, or two beside the tombstone itself.
An unassignment is refused while its event is being deleted; the two deletes are not, as they leave
nothing behind.
A commit over the budget is refused, so the app of the account being deleted writes them in small
batches, while it still holds the signed-in token. An unassignment races a check-in written from
another device: the rules refuse whichever is evaluated after the other has committed, but neither
write's rules run again when it commits, so one evaluated earlier still lands behind. Reading the
mission's check-in inside the unassignment's own transaction records a precondition even though no
check-in is there, so one written meanwhile aborts it and it tries again. The other order stays open
— a check-in landing after the unassignment leaves attendance on a mission that no longer lists its
assignee — and only a check-in written in a transaction that reads the mission would close it.

| Field | Type | Notes |
|---|---|---|
| `requestedAt` | timestamp | Server timestamp, equal to `request.time` |

### `events/{eventId}`

| Field | Type | Notes |
|---|---|---|
| `organizerId` | string | uid of the organizer, cannot change after creation |
| `title` | string | |
| `description` | string | |
| `type` | string | `MUSIC`, `MARKET`, `NATURE`, `FOOD`, `SPORT`, `PARTY`, `OTHER`. An unknown value reads as `OTHER` |
| `hasCover` | boolean | Whether the event has a cover photo, in `cover/image` (#1011). Absent reads as `false`. The `imageUrl` of #920 is no longer read |
| `startAt`, `endAt` | timestamp | |
| `location` | map | `address` (string), `latitude` (-90 to 90) and `longitude` (-180 to 180) (number \| null, both set or both null) |
| `emergencyContacts` | list of maps | `name`, `phoneNumber` (string), `role` (string \| null) |
| `joinCode` | string | Unique, generated on creation and reserved in `joinCodes/{code}`. Never changes |
| `status` | string | `PREPARATION`, `ONGOING`, `COMPLETED`, `ARCHIVED` |
| `createdAt` | timestamp | |
| `deleting` | boolean | `true` once the organizer starts deleting the event, until it is gone; it never goes back to `false`. Absent or `false` otherwise, and when the event is created (see "Deleting an event" below). Read by the app as `Event.deleting` |

#### Deleting an event

An event is deleted from its organizer's app, everything under it first and the event last (#170):
once the event is gone, the rules no longer know its organizer, so nobody could delete what is
left under it. The rules let this happen in this way (#799):

1. The organizer marks the event `deleting: true`. From then on the event no longer changes, so a
   deletion is never undone; only an update that changes nothing passes, so a deletion tried again
   may mark it again. Every write under it is refused to everyone, except those its deletion
   needs: nobody applies, changes their shifts, withdraws, is accepted, rejected or moved, and
   nobody writes a team, a mission, a check-in, a shared position, a shift, a message in any
   channel, a report, the managers index or the participants. A document written after the
   deletion read its collection would otherwise outlive the event.
2. The organizer may still mark each team `deleting` (see "Deleting a team" below), even one the
   current rules would refuse, as long as nothing else of it changes (#800), take
   volunteers out of the shifts, take teams out of the managers index (never add one), take a
   deleted team out of its pending requests (#581), and delete
   everything under the event: its teams, missions and check-ins, shared positions, the messages
   of all its channels, its reports, its requests whatever their status, its shifts, its managers
   index, `eventParticipants/{eventId}`, `joinCodes/{code}` and the cover, then the event. While
   the event exists, deleting a document already gone succeeds too, so a deletion can be tried
   again; once the event is gone, its organizer can no longer delete anything under it, so it
   goes last. The event itself is only deleted once marked in an earlier commit, so it never goes
   around this process.
   A volunteer may still delete their own shared position.

**A new collection under `events/{eventId}` follows the same rule:** its writes require
`isEventOpen(eventId)`, and its organizer may delete its documents while
`isEventBeingDeleted(eventId)`. An event that does not exist is not being deleted, so the rules
under it stay as they were.

The rules only close the event once the server has stored the mark, so the deletion leaves
nothing behind only if:

- each collection is read after the server acknowledged the mark (`update(...).await()`), and
  from the server (`Source.SERVER`): a document written before the mark reached the server, or one
  the organizer's cache never saw, would be missed, and a default `get()` falls back to the cache
  offline without failing;
- `eventParticipants/{eventId}` and `joinCodes/{code}` are deleted before the event or in the same
  batch, since the rules read the event as it was before the commit to find its organizer.

What it costs:

- A volunteer cannot withdraw while one of their events is being deleted, and an account being
  deleted (#689) cannot leave the event at all: neither its participants, its teams, its shifts
  nor its missions, so neither can their account be deleted until the event is gone. Its rejected
  application and manager index entry may still be deleted.
- Check-ins a manager recorded offline and syncs during the deletion are refused, and lost with the
  event.
- Every write under the event now reads it, one more document among those the rules may read in a
  commit for the few that did not already, such as a member's message, a `SELF` check-in or a
  volunteer's own shift change and withdrawal.

`EventRepository.deleteEvent` deletes it in this order (#800), each step reading from the server
once the mark is acknowledged, so a deletion interrupted halfway is completed by calling it again:

1. The event is marked `deleting: true`.
2. The notice of each accepted volunteer and pending applicant, unless the event is over (#802): the
   requests that find them go with the requests below, so this comes before. A
   notice left by an interrupted attempt is written again, and may outlive the event if the
   deletion is never finished.
3. At the same time (#1101): each team, through `TeamRepository.deleteTeam` (see "Deleting a team"
   below), with its missions, check-ins, messages and shared positions, its pending applications
   losing their team (#581); the messages of the general and admin channels; the reports; and the
   organizer's position in the staff channel.
4. Once every team is gone, since a team's deletion deletes its card, takes its pending
   applications out of it and its manager out of the index, at the same time:
   - any card left without its team;
   - the missions left, which belong to no team by then, each in one commit with its check-ins;
   - the shifts: emptied of their volunteers, then deleted in other commits, since the rules only
     delete a shift that nobody is in before the commit. Each goes with its public slot, 8 shifts
     per batch: the rules of each read the other after the commit, and a batch may read at most 20
     documents. Then any slot left without its shift;
   - the requests, whatever their status, 500 per batch;
   - the managers index.
5. `eventParticipants/{eventId}`, `joinCodes/{code}`, `cover/image` and the event, in one batch
   (#923): a Firestore delete leaves the subcollections, so the cover would otherwise outlive the
   event. Its rules need no event and let its `organizerId` delete it even once it is gone, and a
   cover that is not there deletes nothing, so an event without one is deleted the same way.

When a part of steps 3 or 4 fails, the others are cancelled and the event is not deleted: it stays
`deleting`, and the deletion is completed by calling it again.

Deleting an event that no longer exists does nothing. The deletions of the app run one at a time,
so a second tap waits for the first, then finds the event gone. One running at the same time on
another device of the organizer may still fail on a document the other deleted first, while the
event ends up deleted all the same; one refused once the event is gone ends without an error.
Anyone but the organizer is refused at the mark, before anything is deleted. Offline, the deletion
fails at its first read; if the connection drops halfway, it fails at its next read, or waits for
the connection while a write is queued, like any write.

Once marked, nothing new arrives under the event, so the deletion leaves nothing behind under it,
except what an earlier deletion of one of its teams left (see "Deleting a team" below), which
nothing can find any more: the position of a former member who left a team outside the
repositories, and a check-in recorded while its mission was being deleted. Outside the event, the
notifications its members received stay in their inboxes, and the apps keep what they cached until
they read the event again (#802).

Known limits, which no event of the app comes near: a batch holds at most 500 writes, so a team
with more than 497 members and pending applications together, or a mission with more than 499
check-ins, can never be deleted. Since the mark cannot be undone, its event then stays closed.

### `events/{eventId}/teams/{teamId}`

| Field | Type | Notes |
|---|---|---|
| `name` | string | |
| `description` | string | What the team does, written when it is created |
| `icon` | string | Icon identifier |
| `managerId` | string \| null | `null` until the organizer appoints a manager |
| `memberIds` | list of string | The volunteers of the team. **Never contains the manager**. A volunteer belongs to at most one team per event: the one their accepted request names |
| `volunteersNeeded` | number \| null | Whole number. `null` until the staffing need is set: it is not asked for when the team is created |
| `createdAt` | timestamp | |
| `deleting` | boolean | `true` once the organizer starts deleting the team, until it is gone: a deletion interrupted halfway leaves it `true` until it is tried again. Absent otherwise. Read by the rules only, never by the app (see "Deleting a team" below) |

#### Deleting a team

`TeamRepository.deleteTeam` deletes the team with everything that belongs to it (#398). A batch
holds at most 500 writes, so it takes several commits, in an order that lets a deletion interrupted
halfway be completed by calling it again:

1. The team is marked `deleting: true`. From then on nobody sends a message to its channel, adds
   a mission to it or applies to it, and the organizer may delete its messages.
2. Each of its missions, all at the same time, in one commit with its check-ins: the rules only let
   a check-in go with its mission.
3. Its messages.
4. The team itself, last, in one batch with its public card, its manager's index entry and the
   positions its members and its manager shared with it (by the uids of `memberIds` and
   `managerId`), and with the `PENDING` applications to it, which lose their `teamId` (#581). The
   manager and the members are read again just before, in case they changed. The positions go in
   this commit because a member's or the manager's app republishes theirs every few minutes, which
   the rules refuse only once the team is gone. The rules read the team to list its messages, and
   let an application lose its team only once the team is gone, which is that commit.

Everything is read from the server, so offline the deletion fails before deleting anything instead
of missing what the cache does not hold. If the connection drops halfway, it fails at its next read,
or waits for the connection while a write is queued, like any write. Its members stay participants:
their `ACCEPTED` requests and `eventParticipants` are left as they are, and they can still withdraw,
unless the event is being deleted.
`REJECTED` requests stay too, so the rejection still holds. Its `PENDING` applications stay pending,
as requests of no team with the shifts they chose: the organizer decides them like those of #1083,
and an accepted volunteer has no team until moved to one from People. Deleting a team that no longer
exists does nothing. A deletion interrupted after step 1 leaves the team `deleting`, its chat
closed, until it is tried again.

What it leaves behind: a check-in recorded between the moment it reads a mission's check-ins and the
commit that deletes them, and the position of a former member who left the team outside the
repositories without deleting it. The first is a window of a few round trips, in which someone has
to act, unlike a position, which a member's app sends on its own. An application accepted,
rejected or withdrawn in the same window makes the final batch fail, until the deletion is tried
again.
The final batch holds four writes plus one per member and one per pending application, so a team
with more than 496 members and pending applications together can never be deleted: no event of the
app comes near it. Shifts belong to the event, not to a team, so deleting a team leaves them.

### `events/{eventId}/publicTeams/{teamId}`

The public card of a team (#474): what any signed-in user may see of it, under the team's id. A
candidate needs no more to pick a team, so the join screen reads the cards
(`TeamRepository.getTeamChoices`) instead of the teams, whose `memberIds` and `managerId` a
candidate may not read.

| Field | Type | Notes |
|---|---|---|
| `name` | string | The team's `name` |
| `description` | string | The team's `description` |
| `icon` | string | The team's `icon` |

The three fields are always there, nothing else is, and each equals the team's after the same
commit, as the rules check. A team is created with its card and deleted with it, as the rules
require too. `TeamRepository` writes the card in the commit of every change of them: `createTeam`,
`updateTeam`, and `deleteTeam`, whose last batch deletes it with the team. The deletion of an event
deletes each team this way, then any card left without its team.

A team created before the cards has none. `TeamRepository.ensurePublicCards` writes those
missing, and those that differ from their team, without writing again a card equal to its team; the
organizer's Team setup and Overview call it when they open, so no script writes them.

### `events/{eventId}/cover/image`

The cover photo of the event (#1011), written by `FirestoreEventCoverRepository`. The project has
no Firebase Cloud Storage, which needs the Blaze plan, so the JPEG itself is stored as `bytes`, in a
document of its own: reading an event or a list of events never downloads its photo.

| Field | Type | Notes |
|---|---|---|
| `jpeg` | bytes | The JPEG, not empty and at most 700 KB: the app writes one of at most 1600 px, 150 to 350 KB, and a document holds at most 1 MiB |
| `organizerId` | string | uid of the user who uploaded it, the event's organizer |
| `updatedAt` | timestamp | Server timestamp, equal to `request.time` |

The cover is uploaded while its event is being created, before the event document exists, under the
id `EventRepository.newEventId` gives it, so the rules cannot read the organizer from the event: the
cover records who uploaded it in `organizerId`. The event then sets `hasCover`.

It goes with its event, in the last batch of the event's deletion (see "Deleting an event"). A
cover left without its event, by a creation that failed or was given up, goes with its uploader's
account: once the account deletion has written the tombstone, `EventCoverRepository.deleteOrphans`
finds the user's covers by a collection-group query on `cover` filtered by `organizerId`, from the
server, and deletes those whose event does not exist (#923). Running it again finds nothing left.

### `events/{eventId}/managers/{uid}`

The teams of the event that a user manages: an index of the teams' `managerId`, so the rules can
tell whether someone manages any team of the event, which they cannot ask the teams themselves.
It is never read by the app.

| Field | Type | Notes |
|---|---|---|
| `teamIds` | list of string | Ids of the teams whose `managerId` is this user, each once. Empty once they manage none: the document stays |

It is written in the same commit as the team: `createTeam` with a manager, `setManager`,
`deleteTeam`, and the withdrawal or rejection of a manager, which takes them out of their team. A
team written directly, outside the repositories, is not re-indexed: the rules check every write to
the index against the team, but cannot require a write to the team to come with one to the index.
Managers appointed before the index existed are not in it until `setManager` appoints them again,
the same manager included.

### `events/{eventId}/teams/{teamId}/liveLocations/{uid}`

The last position a volunteer shared with their team, while their `locationSharingEnabled` is on
and the event is running. The team's members see their teammates' positions one document at a
time, except the position of a teammate who blocked them; its manager and the event's
organizer read every position of the team, and are the only ones who may query the whole
collection. The team's manager shares theirs there too (#888), under their own uid, which the
event's other managers also read. The document id is the uid, so a user shares one position per
team, and overwriting it is the only way to update it.

**The staff channel** (#889). The organizer belongs to no team, so they share their position under
the reserved team id `staff` (`LiveLocationTarget.STAFF_CHANNEL`), with the same fields: at
`events/{eventId}/teams/staff/liveLocations/{organizerId}`. No team document exists at
`teams/staff`, and the rules refuse to create one, so no team can ever be read in its place. Only
the event's organizer writes there, with sharing on and within the event's period like anyone
else; its managers read it, never its volunteers. The publisher targets it for each running event
the user organizes (`RepositoryLiveLocationTargets`).

At `endAt` the client stops starting new work: it collects no more GPS and starts no new write,
without waiting for the coordinator's next eligibility refresh; see `LiveLocationSessions.of`. The
end of the event changes the publishing lifecycle only, and leaves the read and write margins of
the rules as they are. What then becomes of a volunteer's position is five things, kept
deliberately separate:

- **The client stops initiating writes at `endAt`.** No GPS is collected and no new `shareLocation`
  is started after it, independently for each concurrent event.
- **A write already queued offline may still reach Firestore after `endAt`.** `shareLocation` hands
  the write to Firestore, which offline keeps it in its local queue and sends it on reconnect even
  once the publishing coroutine is cancelled. The hour the rules keep accepting writes for is the
  backstop that lets that last queued write land: the session bounds what the client *starts*, not
  what the server eventually receives.
- **The stored position stays readable until `endAt` plus one hour, not at `endAt` itself.** The
  end of the event deletes nothing, and the rules' read margin (`duringEvent`, an hour on each
  side) lets the team and the event's organizer still read it during the wind-down.
  `MapViewModel.READABLE_AFTER_END` mirrors it: the map follows the positions for that same hour
  after the end.
- **After `endAt` plus one hour, nobody reads it.** The rules deny every `get` and `list` past that
  point, and the map stops following the positions at `READABLE_AFTER_END`, without waiting for a
  refusal that may never come. Only a `delete` (sharing turned off, leaving the team, the event
  deleted) removes a position earlier.
- **At any time, the manager's map hides a position older than an hour** by its `measuredAt`
  (`MapViewModel.HIDDEN_AFTER`), having greyed it out once it was older than ten minutes
  (`STALE_AFTER`); it shows again with the volunteer's next position. That is a reader-side
  staleness bound, independent of the end of the event: a position measured just before `endAt`
  is shown as usual for ten minutes, then greyed out, then hidden once it is an hour old, which
  is also when the map stops following the positions; one measured an hour before the end is
  hidden while the event is still running.

| Field | Type | Notes |
|---|---|---|
| `position` | map | `latitude` (number, -90 to 90) and `longitude` (number, -180 to 180), both required and nothing else |
| `measuredAt` | timestamp | When the GPS measured `position`, **not** when the write reached the server. At most 5 min after `request.time`, and never older than the measure it replaces |

`measuredAt` is the device's time on purpose: a position measured offline keeps the time it was
measured at when it is finally sent, so a reader can tell how old it is. `LiveLocationPublisher`
writes the measure's own time (`MeasuredPosition.measuredAt`), not the time the app collected
the position, which would make one answered from the provider's cache look newer than it is. The
provider works that time out as the device's time now less the age of the fix, read off the elapsed
realtime clock, the only one Android guarantees to be monotonic: `Location.time` is set from the
satellites' clock or the device's depending on the fix, and Android documents that it must not be
used to order or compare fixes. The age is therefore exact, but the time it is mapped onto is the
writer's clock, right or wrong: a phone running late dates every position of its own late with it,
so a volunteer whose clock is ten minutes behind is greyed out on the map
(`MapViewModel.STALE_AFTER`) and one more than an hour behind is not shown at all (`HIDDEN_AFTER`),
although their position is fresh and the rules accept it. The past is therefore open, and how old a
position may be before it is ignored is the reader's call. The rules bound the field on two sides
all the same, because the reader's call is made on this very field:

- **Not in the future**, beyond 5 min of tolerance for a device clock that runs ahead. A measure
  dated 2099 would otherwise be considered fresh for ever, pinning the volunteer at a wrong place
  with no time limit, and a wrong clock is enough for that.
- **Not older than the measure it replaces.** With two devices, a replayed write or offline writes
  sent out of order, the position the manager sees would otherwise jump back to where the volunteer
  was earlier. The same measure sent twice is still accepted, so a retry is not an error. The
  publisher skips a measure older than the one it shared instead of having it refused, and shares
  the next one that passes its own gates as usual.

Both are refused as a permission denial, which the backend does not tell apart from a revoked
consent. The two bounds can also work against each other: a clock 4 min fast is within the 5 min
tolerance, so it stores a position dated in the future, and once the clock is corrected the
device's own later measures look older than the stored one until it is caught up with: the
publisher skips the ones it would send in the same session, and the rules refuse the others. A
rejected write means the attempted measurement was not stored, but does not necessarily
indicate revoked consent. A publisher must not delete an existing position solely because of such
a denial; see `LiveLocationRepositoryException.PermissionDenied`.

### `events/{eventId}/teams/{teamId}/messages/{messageId}`

The team's chat channel during the event. The document id is generated by Firestore. A message is
final: it is never edited, and only deleted with its team. The event's organizer can only remove one
reported to them (#694): its `text` is deleted and `removed` set, and the rest stays, so the channel
shows "Message deleted" at its place.

| Field | Type | Notes |
|---|---|---|
| `senderId` | string | uid of the sender, always the signed-in user. Only the uid is stored: names are read from the public profiles, so a renamed user never shows up under an old name |
| `text` | string | Trimmed, 1 to 1000 characters. Absent once the message is `removed` |
| `sentAt` | timestamp | Server timestamp, equal to `request.time` |
| `announcement` | boolean | `true` for an announcement, which only the team's manager can send: not its members, nor the organizer, and a team with no manager has none. In the general and admin channels, only the event's organizer can send one. Absent on the messages sent before announcements existed, which are read as normal messages. Never changed, like the rest of the message |
| `removed` | boolean | `true` once the organizer removed the message, which then has no `text` and cannot be reported any more. Absent otherwise |

The channel is read with `orderBy(sentAt)` and `limitToLast(100)`, which only needs Firestore's
automatic single-field index. A message sent offline is shown at once, before the server has set
`sentAt`: it is read with an estimate of the server time (`ServerTimestampBehavior.ESTIMATE`)
instead of being rejected as malformed. Firestore sorts it last until the server has it, then by the
time the server received it.

### `events/{eventId}/channels/general/messages/{messageId}`

The event's general channel, where its organizer and all its participants talk, the managers of its
teams included. Its messages have the same fields as a team's message above, are read the same way
and are final too. Only the event's organizer sends announcements there. `channels/general` is only a path: no document is stored there. The event's
other channels, such as the admin channel below, sit next to it in `channels`.

### `events/{eventId}/channels/admin/messages/{messageId}`

The event's admin channel, where its organizer and the managers of its teams coordinate, which the
volunteers who manage no team do not see. Its messages have the same fields as a team's message
above, are read the same way and are final too. Only the event's organizer sends announcements
there. A manager is someone `events/{eventId}/managers/{uid}` lists with at least one team, while
they still take part in the event (`participantIds`): the index can go stale, for example when a
team is written directly, outside the repositories, so it is not trusted alone. `channels/admin` is
only a path: no document is stored there.

### `events/{eventId}/reports/{reportId}`

A report a member of the event made of a message of one of its channels, for the event's organizer
to handle (#692). Its id is `{messageId}_{reporterId}`, so a user reports a message only once until
it is handled: reporting it again writes the same document, which nobody may update. The organizer
handles a report by deleting it, as the privacy policy keeps a report about someone only until it is
handled (`site/privacy.html`, section 7); a report nobody handles stays until the event is deleted.

The message is copied into the report, the one exception to "references are ids only": the
organizer's list then reads nothing else, offline included, and still shows the message if it is
removed later. The rules check that the copy is the message stored in the channel it names, so
nobody can report what was never said.

| Field | Type | Notes |
|---|---|---|
| `reporterId` | string | uid of the reporter, always the signed-in user |
| `channel` | string | The channel of the message: `TEAM`, `GENERAL` or `ADMIN` (`ChannelKind`) |
| `teamId` | string | The team of the channel, for `TEAM` only; absent otherwise |
| `messageId` | string | The id of the message in its channel |
| `senderId` | string | uid of the message's sender, never the reporter |
| `text` | string | The message's `text`, as stored |
| `sentAt` | timestamp | The message's `sentAt`, as stored |
| `reason` | string | `HARASSMENT`, `HATE_SPEECH`, `SPAM`, `ILLEGAL` or `OTHER` (`ReportReason`). A reason the app does not know, added by a later version, is read as `OTHER`, so the organizer still sees the report |
| `details` | string | What the reporter added, trimmed, 1 to 500 characters; absent when they added nothing |
| `createdAt` | timestamp | Server timestamp, equal to `request.time` |

The organizer's list reads the whole collection, as every report in it is open, and sorts it on the
phone, the most recent first: a report not confirmed yet has no server time to sort on. A report the
app cannot read is left out of the list and logged, so it never hides the others.

### `events/{eventId}/shifts/{shiftId}`

A slot of the event that its organizer opened, for volunteers to choose when they apply (#585). It
has no name and no number of spots. The document id is the epoch milliseconds of `startAt`
(`shiftIdOf`), so a slot can never be stored twice, and opening it again gives the same document.

| Field | Type | Notes |
|---|---|---|
| `volunteerIds` | list of string | The volunteers whose pending or accepted request chose this shift (`shiftIds`). Absent reads as empty |
| `startAt` | timestamp | An even hour, 00 to 22, in the zone the event's days are shown in: the phone's |
| `endAt` | timestamp | The next even hour on the clock: 2 h after `startAt`, but 1 h or 3 h on the nights the clocks change, so the slots of a day never overlap nor leave a gap. A duration is read from `startAt` and `endAt` |
| `createdAt` | timestamp | When the organizer opened the slot |

The slot of a shift is never edited, only opened and closed; its `volunteerIds` follow the requests
that chose it (#594). The mapper ignores the `teamId` and `assigneeIds` of the shifts of the old
model, which nothing wrote.

`FirestoreShiftRepository` opens a slot in a transaction that creates the shift only if it does not
exist, since the rules refuse any update of the slot: opening a slot twice leaves the shift as it
was. A transaction needs the backend, so a slot cannot be opened offline. The shift is then read
back from the server, the only one to know its `createdAt`; if another device closed it in between,
the closing stands and the opening fails. The transaction writes the shift's public slot with it;
closing a slot deletes both in one batch.

### `events/{eventId}/publicShifts/{shiftId}`

The public slot of a shift (#474): what any signed-in user may see of it, under the shift's id. A
candidate needs no more to pick the shifts they apply to, so the join screen and the sheet that
changes the shifts of a pending request read the slots (`ShiftRepository.getShiftSlots`) instead of
the shifts, without their `volunteerIds`. The candidate's own picks come from their request's
`shiftIds`. Applying and changing shifts check that each chosen shift is still open by reading its
slot. Leaving shifts, when a volunteer withdraws, changes shifts, is rejected or deletes their
account, reads the shifts that still list them, and checks a shift only their request names
through its slot: a pending or rejected volunteer may not read a shift they are no longer in.

| Field | Type | Notes |
|---|---|---|
| `startAt` | timestamp | The shift's `startAt` |
| `endAt` | timestamp | The shift's `endAt` |

The two fields are always there, nothing else is, and each equals the shift's after the same
commit, as the rules check. A shift is opened with its slot and closed with it, as the rules
require too: `openSlot` writes it in the transaction that creates the shift, `closeSlot` deletes
both in one batch, and the deletion of an event deletes each shift with its slot, then any slot left
without its shift. The shifts opened before the slots existed have none, and none is written for
them: their events offer no shift to pick, and only events whose shifts were opened since are used.

### `events/{eventId}/missions/{missionId}`

| Field | Type | Notes |
|---|---|---|
| `title` | string | |
| `description` | string | |
| `teamId` | string \| null | `null` means "General": the mission belongs to no team |
| `volunteersNeeded` | number | Whole number, at least 1 (checked by the app) |
| `startAt`, `endAt` | timestamp | A mission has its own slot, with no `shiftId`: it may cover only part of a shift |
| `location` | map \| null | `address` (non-blank string), `latitude` (-90 to 90) and `longitude` (-180 to 180) (number \| null, both set or both null). Absent or null: no location. A mission with one is "GeoTimed", whether or not it holds a point |
| `assigneeIds` | list of string | Queried with `array-contains` across all events to list a volunteer's missions; a mission the app cannot read is left out of that list and logged, so it never hides the others (#625) |
| `createdAt` | timestamp | |
| `completed` | boolean | `true` once closed by hand before its end, which cannot be undone (checked by the rules). A mission past its `endAt` is completed whatever this says: that is computed, never written |

A mission keeps its `location` without a point, as an event does: the place is picked on a map,
which does not load offline and cannot be used with a screen reader. Such a mission is still
GeoTimed, so it takes its team's slot like any other (see below), but nothing says where it is on
the map: it is left off the map and its volunteers are checked in by a manager, since the
automatic check-in has no zone to watch. **Only a build that reads a point-less location may be
given one**: an older build takes it for a malformed document and fails loudly on its `location`,
showing an error where it would show the mission.

Two GeoTimed missions of the same team must not overlap; adjacent slots are allowed. The app checks
this before writing (`FirestoreMissionRepository.createMission` and `updateMission`), not the
rules, and the check is not atomic. `updateMission` only writes `title`, `description`,
`volunteersNeeded`, `startAt`, `endAt` and `location`. It refuses a mission already completed and a
`volunteersNeeded` lower than the number of `assigneeIds`, and keeps the check-ins.

**A mission written after the fact keeps its assignees (#1122).** A mission may be created already
completed, closed by hand (`completed` is `true`) or past its `endAt`, the boundary where `endAt`
equals the clock included, with the people it is written with: a shift can then be recorded after
it happened, so its volunteers show in the attendance. The app (`requireValidCreation`) and the
`create` rule agree on it: they bound its assignees as any new mission's, and never compare its
slot to the clock. Both refuse an assignee listed twice and more assignees than
`volunteersNeeded`; the rule alone checks that they are members of the team for a manager, or
participants for the organizer, which the app only ensures by offering no one else in its picker. Once written, it is completed like any other: its details are kept,
nobody is added (`addsNobodyOnceCompleted`, on updates), and its volunteers cannot take themselves
off it, since it is over; its manager or the organizer can still take them off, or delete it.

### `events/{eventId}/missions/{missionId}/checkIns/{uid}`

The proof that a volunteer was present at a mission. The document id is the volunteer's uid, so a
volunteer is checked in at most once per mission. A check-in is never changed or deleted.

| Field | Type | Notes |
|---|---|---|
| `userId` | string | Same as the document id. Stored so a volunteer's check-ins can be queried across all missions (a collection-group query cannot filter on the document id alone) |
| `method` | string | `SELF` (the volunteer's own app) or `MANAGER` (recorded by the team's manager or the organizer) |
| `checkedInAt` | timestamp | Server timestamp, equal to the request time: when the check-in reached the server. Kept for auditing |
| `checkedInBy` | string | uid of who recorded it: the volunteer for `SELF`, the manager or organizer for `MANAGER` |
| `occurredAt` | timestamp, optional | When the check-in happened on the device that recorded it: the volunteer's arrival, or the manager's tap. The time the app shows (#341). Absent from the check-ins written before it, which are read with `checkedInAt` instead |

**Why two times (#341).** Offline, Firestore queues the write and only sends it once the device is
back online, so `checkedInAt` is the time of the sync: a volunteer who arrived at 18:00 with no
network and synced at 19:30 would be shown, and counted, as arriving at 19:30. `occurredAt` keeps
18:00. It comes from the client, so the rules bound it from below only: not before the check-in
window opens, 15 minutes before the mission's `startAt` (`CheckInRules.OPENS_BEFORE_START`), no
lower bound for a mission without `startAt`. The app only writes it inside that window, with the
very reading of its clock that was checked, so a phone whose clock runs slow never goes below.
There is no upper bound, so a phone whose clock runs fast never has a check-in refused, a queued one
at sync included: an `occurredAt` after `checkedInAt` is read as `checkedInAt`
(`CheckInFirestoreMapper`), as a check-in cannot happen after the server got it. A modified client
can still choose any `occurredAt` from that bound on: it is the declared arrival, while
`checkedInAt` and `checkedInBy` stay set by the server. It is optional, so the app versions already
installed, which do not write it, can still check in.

The rules check no upper bound on the mission's end, nor the location. A `SELF` check-in made
offline during the slot can reach the server after `endAt`, and a manager's tap at the end of the
window too: both must be accepted. A position would come from the client, so it could be forged.
The app checks both instead: the eligibility logic (#164) says whether the volunteer is in the slot
and the zone, and the automatic check-in (#168) only records a `SELF` check-in when they are.

The lower bound is read at sync: if the organizer moves a mission's `startAt` later while an early
check-in is still queued offline, the rules refuse it then. A `MANAGER` check-in is reported as
`NotAllowed` while its screen waits for the answer. A `SELF` one has stopped waiting: it leaves the
volunteer's check-ins, and the automatic check-in tries again, at a later time, while they are
still in the slot and the zone; otherwise it is lost. A check-in refused once its caller stopped
waiting, for example after the manager left the screen, is reported to `RefusedWrites`, so the
user is told it was not saved, unless the server already holds a check-in for the volunteer
(#1106). For a `MANAGER` one, the message names the volunteer (#391); for a `SELF` one, it adds
that the app will try again while their shift runs and they are in the zone.

`FirestoreCheckInRepository` reads and writes these documents:

- **A second check-in** is refused by the rules with `PERMISSION_DENIED`, like any forbidden
  write. The repository then reads the document from the server: if it exists, the error is
  `AlreadyCheckedIn`, otherwise `NotAllowed`.
- **`checkedInAt` of a pending write** (offline, or not yet acknowledged) is read with an estimate
  of the server time (`ServerTimestampBehavior.ESTIMATE`), so a pending check-in is listed
  straight away. `checkIn` itself only returns once the server has accepted the write.
  `occurredAt` needs no estimate: the device wrote it.
- **A volunteer's check-ins of one event:** the collection-group query on `userId` returns their
  check-ins of every event. The repository then keeps those of the requested event, reading the
  event id from each document's path (`events/{eventId}/…`), since the document has no `eventId`
  field.

### `events/{eventId}/membershipRequests/{uid}`

The document id is the volunteer's uid, so a volunteer can send only one request per event.

| Field | Type | Notes |
|---|---|---|
| `userId` | string | Same as the document id |
| `teamId` | string, optional | The team of the same event the volunteer applies to. Absent for a request of no team: sent while the event has no team (#1083), or pending when its team was deleted (#581). Never null nor blank. Changes only when the organizer moves an accepted volunteer to another team, a volunteer of no team included, and when the organizer deletes the team of a pending request, which then has none; nobody accepted is moved back to no team |
| `availability` | list of maps | `startAt`, `endAt` (timestamp); at least one slot. With shifts, the slots of the chosen shifts joined back to back |
| `shiftIds` | list of string | Ids of the shifts the volunteer chose. Absent reads as empty, as for the requests sent before shifts existed. At most 490. The app puts the volunteer in each listed shift's `volunteerIds` in the same commit, which the rules cannot require (see Known gaps) |
| `status` | string | `PENDING`, then `ACCEPTED` or `REJECTED`. The organizer may set a `REJECTED` one back to `PENDING` (#200) |
| `createdAt` | timestamp | |

### `eventParticipants/{eventId}`

| Field | Type | Notes |
|---|---|---|
| `participantIds` | list of string | uids of the volunteers whose request is `ACCEPTED`; an account being deleted takes itself out, see "What an account deletion leaves in an event" |

Accepting or rejecting a request updates the request, this document and the `memberIds` of the
requested team in the same transaction, which also tells the team's manager. The rules check that
they agree (see below). Deciding a request of no team (#1083) changes no team and tells no manager.
The transaction refuses a decision on a request whose status changed since the organizer saw it
(see Known gaps). A volunteer who withdraws deletes their request and leaves this document
and their team in the same transaction, so they can apply again later. The organizer moves an
accepted volunteer to another team in one transaction too: their request names the new team, they
join its `memberIds`, and they leave the old team, the position they shared with it, and its
missions that are neither completed nor over. A volunteer of no team leaves neither a team nor a
mission, so they stay on their General missions.

#### What an account deletion leaves in an event

Once the public profile is a tombstone, the uid takes itself out of every event it is still part of,
with no notification: a departure would copy the name being deleted into a manager's inbox. The
events are the ones its membership requests name, plus the ones it only reaches through a mission
assignment, found by the collection-group query on `missions.assigneeIds`. Both reads go to the
server, after the writes this device still has queued are settled.

Each event is left in **one commit**: the request deleted whatever its status, the uid taken out of
`participantIds`, every team of the event it is in or manages left, the positions it shared with
those teams deleted, its chosen shifts freed, and `managers/{uid}` deleted outright rather than
mirrored. One commit, never several, because the request is the only thing a later run finds the
event by once no mission of it is assigned, and a team may only be left after that request is gone.
The five hundred writes a commit holds are the bound: with the 490 shifts the rules allow there is
room for three teams of one event, and beyond that the commit is refused and nothing is written.
The participants are written with a merging `arrayRemove`, so an event with no such document, which
a mission assigned before the rules checked the participants (#1121) can leave, gets the empty list
instead of a refusal; that write is skipped for a request still `PENDING`, the one state with no
participation to take.
An event being deleted refuses the commit outright, so it is swept once the event is gone (see
"Deleting an event").

Then the uid leaves the missions that record nothing of it, one transaction per mission, each
reading the mission and its own check-in first. A mission that is completed, at or past its end, or
holding that check-in keeps the uid among its `assigneeIds`, pseudonymously, and no check-in is ever
deleted. Participation goes first, so a preserved assignment grants no write afterwards: creating a
check-in needs the volunteer to still be a participant, whoever writes it.

Running it again finishes a sweep that stopped halfway, and takes nothing out where nothing is
left. Every event is tried and the first refusal is reported once they have all been, so one the
backend keeps refusing fails the call alone, without blocking the others. What stays for the
administrative cleanup: a team still naming the uid as its `managerId`
after its index entry is gone, a position under a team the uid had already left when the sweep ran,
and anything written during or after it.

### `joinCodes/{code}`

| Field | Type | Notes |
|---|---|---|
| `eventId` | string | The event whose `joinCode` is the document id |

Written by `FirestoreEventRepository.createEvent` in the same transaction as the event and the
teams set up while creating it (#415), after checking that the code is free, so two events never
share a code. A volunteer finds an event by
reading this document, then the event, instead of querying `events` by `joinCode`. Events created
before this collection have no document here, so their code no longer finds them: they have to be
recreated.

## Offline writes and conflicts

What each write a user can make does without a connection, and when two people change the same
data (#1105, #181). Firestore keeps a write made offline on the phone and sends it once the
connection is back, so a plain `set`, `update` or batch is **queued**. A transaction, or a write
that first reads from the server (`Source.SERVER`), **needs a connection** and fails offline. A
write that first reads from the server within its wait, and else from the cache, is queued offline
only when the cache holds what it reads: a document it does not hold fails with `UNAVAILABLE`, and
nothing is written; a query reads what the cache holds, which may miss a document added elsewhere.

A queued write that the app waits for is bounded by `WRITE_CONFIRMATION_TIMEOUT` (10 s, in
`model/firestore/WriteConfirmation.kt`): past it, the repository answers `Saved.pending` and the
card says "Not synced yet", read from `metadata.hasPendingWrites()`. If the backend refuses it
later, `RefusedWrites` tells the user (#1058). A write the app does not wait for is applied to the
phone's cache at once; a later refusal rolls it back, and is usually only logged: a few screens
tell it, such as the notification switches of Settings.

When two people change the same data, the outcome is one of:

- **Last write per field**: an `update` or a merging `set` changes only its fields, so each field
  keeps the last write that reached the server.
- **Last write of the whole list**: the list is written whole, so the last write replaces a change
  made meanwhile.
- **Transaction**: Firestore runs it again when a document it read changed, so it decides on the
  stored data, or fails.
- **Refused by the rules**: the rules check the stored data when the write arrives, so a write
  queued before the data changed may be refused at sync.
- **No conflict**: a new document, or one only its owner writes.

| Action | Repository method | Offline | Two people, same data | What the user sees |
|---|---|---|---|---|
| Sign in, first profile | `UserRepository.getOrCreateUser` | Needs a connection (transaction) | Transaction | Sign-in fails, retry |
| Accept the terms | `UserRepository.acceptTerms` | Queued, not waited for | No conflict (own profile) | Enters the app at once; asked again at the next launch if it never reaches the server |
| Change mode | `UserRepository.setMode` | Queued, not waited for (#842) | Last write per field | Applied at once; a refusal is logged |
| Share one's location | `UserRepository.setLocationSharing` | Queued (batch), 10 s wait in `SettingsViewModel` | Last write per field | "Saved on this phone" past the wait |
| Turn a notification on or off | `UserRepository.setNotificationEnabled` | Queued, applied at once | Last write per field (one key of the map) | Switch moves at once; a refusal shows under it |
| Delete one's account | `AccountDeletion` (`UserRepository.deleteAccountData`, `MembershipRequestRepository.leaveEveryEvent`, `MissionRepository.leaveAssignedMissions`, `NotificationInbox.deleteAll`, `BlockRepository.deleteAll`, `EventRepository.removeAllDeletedEvents`, `EventCoverRepository.deleteOrphans`), then `AuthRepository.deleteAccount` | Needs a connection (server reads, transactions) | Transactions, on what the server holds | Error, retry |
| Block, unblock someone | `BlockRepository.block`, `unblock` | Queued, not waited for | No conflict (own list) | Applied at once; a refusal rolls it back |
| Report someone | `ReportRepository.report` | Queued, not waited for | A replay of the same write lands in the same place, but a second report of the same message by the same person is an update, which the rules refuse while the first one stands (see Known gaps) | "Thanks for your report" at once, even when it is refused; a refusal is only logged |
| Handle reports | `ReportRepository.handle` | Queued (batches), not waited for | No conflict: deleting one already gone succeeds | Removed at once; a refusal brings them back |
| Clear notifications | `NotificationInbox.remove` | Queued (batches), not waited for | No conflict | Removed at once; a refusal brings them back |
| Send a message | `ChatRepository.send` | Queued, 10 s wait; the answer stays open and reports a late refusal (#860) | No conflict (new document) | Pending message, then sent or refused |
| Send an announcement | `ChatRepository.send(announce = true)` | Needs a connection: the members are read from the server, so it is not tried when the phone is known offline, and fails with `NeedsConnection` otherwise (#823) | No conflict | "Sending an announcement needs a connection. Your message was kept.", the draft kept as an announcement; Send is disabled while one is being sent |
| Remove a message | `ChatRepository.remove` | Queued, not waited for | Last write per field | Removed at once; a refusal rolls it back |
| Share one's position | `LiveLocationRepository.shareLocation`, `removeLocation` | Queued, 10 s wait | Last write (own document) | Past the wait, `Unavailable`, the write staying queued |
| Join an event | `MembershipRequestRepository.apply` | Needs a connection (transaction) | Transaction | "You are offline, try again later" |
| Accept, reject, undo a rejection | `MembershipRequestRepository.accept`, `reject`, `undoRejection` | Needs a connection (transaction) | Transaction: refused when the request changed since the organizer saw it (#1051) | Offline, "Accepting or rejecting a request needs a connection", or "Undoing a rejection needs a connection"; on a conflict, "This request was decided meanwhile", with its current status |
| Withdraw from an event | `MembershipRequestRepository.withdraw` | Needs a connection (transaction) | Transaction | Error, retry |
| Change one's shifts | `MembershipRequestRepository.updateShifts` | Needs a connection (transaction) | Transaction | "You are offline: your shifts could not be saved" |
| Move a volunteer to another team | `MembershipRequestRepository.moveToTeam` | Needs a connection (transaction) | Transaction | Error, retry |
| Create an event | `EventRepository.createEvent`, with the teams set up in the creation (#415) | Needs a connection (transaction for the join code): only the server can tell a code is free, so an event is never queued offline. The flow says so on its first step when the phone is offline, and keeps the draft to try again | No conflict (new event). The event, its code and its teams go in one commit, so a failure writes none of them; at most 8 teams, for the 20 documents a commit's rules may read | "Creating an event needs a connection" |
| Upload its cover | `EventCoverRepository.upload` | Queued, waited for | Last write (one document) | Past the wait, the form says the organizer is offline; a cover left without its event is swept (#920) |
| Delete an event | `EventRepository.deleteEvent` | Needs a connection (server reads) | The first deletion wins; the other finds the event gone | Error, retry |
| Create a team | `TeamRepository.createTeam` | Queued (batch), 10 s wait | No conflict (new team) | "Saved on this phone", then "Not synced yet" |
| Edit a team | `TeamRepository.updateTeam` | Queued (batch), 10 s wait | Last write per field | "Not synced yet" until confirmed |
| Appoint or remove a manager | `TeamRepository.setManager` | Needs a connection (transaction), 15 s bound in `ParticipantsViewModel` | Transaction | Error, retry |
| Add or remove a team member | `TeamRepository.addMember`, `removeMember` | Needs a connection (transaction) | Transaction, with `arrayUnion` and `arrayRemove` | Error, retry |
| Delete a team | `TeamRepository.deleteTeam` | Needs a connection (server reads) | Read, then deleted in one batch: what is added meanwhile, such as a check-in, may be left behind | "Deleting a team needs a connection" |
| Open a slot | `ShiftRepository.openSlot` | Needs a connection (transaction) | Transaction: an open slot stays as it is | "Open a slot once you are back online" |
| Close a slot | `ShiftRepository.closeSlot` | Queued (batch), 10 s wait | Refused by the rules once a volunteer chose it | "Slot closed on this phone", then a refusal if any (#1058) |
| Create a mission | `MissionRepository.createMission` | Queued, 10 s wait; past it, the overlap check reads the missions in the cache | No conflict on the document, but the overlap check is not atomic, and offline it may miss a mission added elsewhere (#181) | "Mission saved on this phone", then "Not synced yet" |
| Edit a mission | `MissionRepository.updateMission` | Needs a connection (transaction) | Transaction | "Editing a mission needs a connection" |
| Assign people, from the Overview | `MissionRepository.updateAssignees` | Queued (batch), 10 s wait; offline, the mission, and the event when someone else is told, must be in the cache, or nothing is written | Last write of the whole list: a change made meanwhile is overwritten (see Known gaps) | "Not synced yet" until confirmed |
| Assign people, from the dialog or a generated schedule | `MissionRepository.addAssignees` | Needs a connection (transaction) | Transaction: refused above the need or on a completed mission | "Assigning volunteers needs a connection", "Saving the schedule needs a connection" |
| Mark a mission completed | `MissionRepository.markCompleted` | Queued, 10 s wait | Last write per field; once completed, the rules refuse most changes | "Not synced yet", then a refusal if any (#1058) |
| Check a volunteer in, as a manager | `CheckInRepository.checkIn` | Queued, waited for until sent | Refused by the rules: one check-in per volunteer and mission (`checkIns/{uid}`), so the second is `AlreadyCheckedIn`, which counts as done | "Not synced yet" on the row until sent |
| Check in on one's own | `CheckInRepository.checkIn` (`AutoCheckInViewModel`) | Queued, 10 s bound in the ViewModel | Refused by the rules: the first check-in stands; one queued before the mission moved may fall outside its window at sync | "Could not reach the server", retried later; the queued write lands on the same document |

## Security rules

Defined in `firestore.rules` and loaded by the emulator through `firebase.json`.

Rules **do not cascade** into subcollections: every subcollection needs its own `match` block, or
every access to it is denied.

| Path | Read | Write |
|---|---|---|
| `users/{uid}` | The user | Create and update by the user. Only `displayName`, `locationSharingEnabled`, `mode`, `notificationSettings`, `acceptedTermsVersion` and `termsAcceptedAt` can change; a new `displayName` must be written to the public profile in the same commit, a `mode` must be a known one, `notificationSettings` changes on its own, with every value a boolean and every key it changes a known `NotificationKind` name (a key already stored may stay, even one the app no longer knows), and the acceptance of the terms changes on its own too (or with the `mode` of a profile that takes one), with a version of 1 to 32 characters and `termsAcceptedAt` equal to the request time. A create must hold such an acceptance. No create once the public profile is a tombstone, read as the commit leaves it. Delete by the user only as one of the three writes that start a deletion |
| `users/{uid}/notifications/{id}` | The user | Create only, by any signed-in user but the owner, with only `kind` (a kind of the inbox), `eventId` and `eventTitle` strings, `senderId` equal to the signed-in user, `data` with known keys and string values, and `createdAt` equal to the request time. No update. Delete by the user |
| `users/{uid}/blockedUsers/{blockedUid}` | The user | Create and update by the user, never for their own uid, with only `blockedAt` equal to the request time. Delete by the user, even of someone not blocked |
| `users/{uid}/deletedEvents/{eventId}` | The user | Create and update by the organizer of the event, only while it is being deleted, for a user who has a request in it, with only `title`, `startAt` and `endAt`, each equal to the event's. Delete by the user. No update by the user |
| `publicProfiles/{uid}` | Any signed-in user, one document at a time (`get`): listing the collection is denied | Create and update by the user, with only `displayName`, equal to the one of `users/{uid}` after the same commit; or the tombstone, as one of the three writes that start a deletion. A stored tombstone refuses every later write, so the deletion is never taken back. No delete |
| `deletionRequests/{uid}` | Nobody: the cleanup reads it with the Admin SDK | Create by the user, with only `requestedAt` equal to the request time, and only in the commit that deletes their private profile, so a uid whose request the cleanup already handled writes no second one. No update, no delete |
| `events/{eventId}` | `get`: any signed-in user, by id. `list`: the organizer, for their own events only, so nobody collects every event and its join code | Create with yourself as `organizerId`, unless the same commit leaves your public profile a tombstone, so a deletion cannot open an event beside itself, and never with `deleting` other than `false`. Update and delete by the organizer only, never changing `joinCode`, with `deleting` a boolean when present. No update once `deleting` is `true`, except one that changes nothing. Delete only once `deleting` is `true` in an earlier commit, or once it is gone, so deleting it again succeeds |
| `joinCodes/{code}` | Any signed-in user, one document at a time (`get`): listing is denied | Create only, by the organizer of `eventId`, with only `eventId`, when the event has this `joinCode` after the same commit and is not `deleting`. Never updated, so a code is never taken over. Delete by the event's organizer, or once it is gone, so deleting it again succeeds |
| `membershipRequests/{uid}` | The volunteer, or the event's organizer | Created `PENDING` by the volunteer, for a `teamId` that exists in the event and is not `deleting`, or without `teamId` (#1083; that the event has no team is the app's to check, as a rule cannot list the teams), while the event has not ended, with `shiftIds` a list of at most 490 when present, the app putting the volunteer in those shifts in the same commit, unless the same commit leaves their public profile a tombstone, so a deleted account applies nowhere. The volunteer updates it while it is `PENDING`, changing only `shiftIds` (still at most 490) and `availability` (still not empty), while the event has not ended and the team, if any, is not `deleting`. Otherwise only the organizer updates it. Either only `status`: `ACCEPTED`, only before the event's `endAt`, needs the volunteer in the team's `memberIds` after the same commit, `REJECTED` needs them out of it; both need the same of `participantIds`, which alone decides a request of no team. Or `REJECTED` back to `PENDING`, while the event has not ended, the team, if any, is not `deleting` and the volunteer's public profile is no tombstone (#200). Or, to move an `ACCEPTED` volunteer, only `teamId`, to a team: after the same commit they are in the `memberIds` of the new team, and out of the old one, if they had one and it still exists, both as a member and as its manager. Or, for a `PENDING` request of a team, only removing `teamId` (never setting it to null), once that team is gone: in the commit that deletes it (#581), also while the event is `deleting`. Delete by the volunteer when they withdraw (see below), by the volunteer whose account is being deleted for a `REJECTED` one, or by the organizer for any request while the event is `deleting` |
| `eventParticipants/{eventId}` | The event's organizer. A volunteer reads their own request instead | The organizer only: at most one uid added or removed per write. An added uid needs an `ACCEPTED` request, a removed one a `REJECTED` request, in the same commit. Delete by the organizer while the event is `deleting` |
| `teams` | The event's organizer and participants, the team's manager (`managerId`) and its members (`memberIds`), so a manager or a member who is no participant still queries the teams by those fields. A candidate reads `publicTeams` instead (#474) | The organizer only, with valid fields (see below), never with `managerId` among the `memberIds`, except a volunteer leaving their team when they withdraw (see below). Nothing is written under an event that does not exist after the same commit: a team is created with its event, in the commit that creates it (#415), or under one that exists. `deleting` is one of its fields (see below), so the organizer sets it like any other. Created only with its public card, equal to it after the same commit, and deleted only once the card is gone after the same commit. A change of `name`, `description` or `icon` needs the team's public card equal to it after the same commit; the other fields change without it. While the event is `deleting`, the organizer only sets `deleting` to `true` and changes nothing else, whatever the rest of the team holds |
| `cover/image` | Any signed-in user, one document at a time (`get`), like the event. `list`: only the user in `organizerId`, across all events (see below) | Create by the signed-in user as `organizerId`, unless their account is being deleted, update by the user already in `organizerId`, with only `jpeg` (bytes, 1 byte to 700 KB), `organizerId` and `updatedAt` equal to the request time, and no other document of `cover`. Once the event exists, only by its organizer and not while it is `deleting`. Delete by the user in `organizerId`, even while the event is `deleting` or once it is gone, or once the cover is gone, so deleting it again succeeds |
| `publicTeams` | Any signed-in user | Create and update by the organizer only, read after the same commit, so with the event that the commit creates too (#415), while the event is not `deleting`, for a team that exists after the same commit, with only `name`, `description` and `icon`, each equal to the team's after the same commit. Delete by the organizer only, once the team is gone after the same commit, so with the team or after it |
| `shifts` | The event's organizer and participants (`participantIds`), and a volunteer the shifts whose `volunteerIds` list them, so they can query their own with `array-contains`. A candidate reads `publicShifts` instead (#474) | Create by the organizer only, with all four fields and no other: the id equal to `startAt` in milliseconds, `startAt` on a quarter of an hour (every time zone's whole hours are), a length of 1 to 3 whole hours, a slot that runs during the event at least in part (`endAt` after the event's `startAt`, `startAt` before its `endAt`), an empty `volunteerIds` and `createdAt` equal to the request time, and with its public slot, equal to it after the same commit. Update of `volunteerIds` only, never listing anyone twice: by a volunteer adding themself at the end, before the slot's `startAt`, while their request is `PENDING` and lists the shift after the same commit, or removing themself once it no longer lists it or is withdrawn, the others staying in their order; by the organizer removing volunteers, in any order, whether or not that changes anything, or adding one at the end before the slot's `startAt`, whose request goes from `REJECTED` to `PENDING` or `ACCEPTED` in the same commit and lists the shift (#200). A write that leaves `volunteerIds` as it is passes for anyone the shift lists, whatever the time and their request, and for anyone else only where their request named the shift before the commit or they are a participant of the event, and no longer names it after. Delete by the organizer while `volunteerIds` is empty, or once the shift is gone, so closing again succeeds, and only once its public slot is gone after the same commit. Nothing is written under an event that does not exist |
| `publicShifts` | Any signed-in user | Create and update by the organizer only, while the event is not `deleting`, for a shift that exists after the same commit, with only `startAt` and `endAt`, each equal to the shift's after the same commit. Delete by the organizer only, once the shift is gone after the same commit, so with the shift or after it |
| `missions` | The organizer and the event's participants, and an assignee whose account is being deleted, to take themself off it. A volunteer who withdrew or was rejected stays in `assigneeIds` but no longer reads it (#337) | The organizer, or the manager of the mission's team (`teamId`), for the missions of that team only, before and after the write. A manager only adds members of the team to `assigneeIds`, each once, and never more than `volunteersNeeded`; assignees already on the mission may stay. The organizer's writes of `assigneeIds` list nobody twice and, when a mission is created or someone is added to one, stay within `volunteersNeeded` (#753) and add only participants of the event, listed in `eventParticipants/{eventId}`, or the organizer themself (#1121), so a save sent after someone left the event or deleted their account cannot put them back; assignees already on the mission may stay, and taking someone off is allowed, as long as nobody is left listed twice. Only the organizer writes a mission of no team. Once completed (`completed` is `true` or `endAt` has passed, by the server's clock), its `title`, `description`, `volunteersNeeded`, `startAt`, `endAt`, `location` and `teamId` no longer change, and nobody is added to its `assigneeIds` by anyone, also not by the write that completes it; its assignees may still be taken off and its volunteers may still be checked in. No mission is created in, or moved to, a team that is `deleting`. Always with valid fields (see below). A volunteer whose account is being deleted may take only themself out of `assigneeIds`, leaving the others in their order and nothing else changed, and only on a mission that is not completed, has an `endAt` still to come (one already under way included, one with no end never) and holds no check-in of theirs after the same commit, while the event is not `deleting`. A uid already out is refused, so the caller skips a mission it has left. Nothing is allowed under an event that does not exist |
| `managers/{uid}` | The event's organizer, and the user themself | Create and update by the organizer, or by the user only to take a team out, as when they withdraw, and only under an event that exists. At most one team added or removed per write, which must agree with the team after the same commit: a team added has `managerId` equal to the uid, a team removed no longer has. Delete by the organizer, or by the user themself while their account is being deleted |
| `teams/staff/liveLocations/{uid}` | `get`: the user themself, the event's organizer, and its managers: the users whose `managers/{uid}` lists at least one team, while they are in `participantIds`, as for the admin channel. `list`: the organizer and the managers. Never a volunteer. All only within the event's period | Create and update by the event's organizer only, as themself (`uid` is the document id), within the event's period, with `locationSharingEnabled` on and a valid `position` and `measuredAt`, as for a team. Delete always allowed to the user themself and to the organizer, who are the same person here. No `teams/staff` document: creating a team with that id is refused |
| `teams/{teamId}/liveLocations/{uid}` | `get`: the user themself, the members (`memberIds`) and the manager of that team, and the event's organizer; a member is refused a teammate's position once that teammate blocked them, which is `users/{uid}/blockedUsers/{reader}` existing. A block never hides the manager's own position, which their team's members read either way (#888, #889). The position of the team's manager (`uid` equal to its `managerId` as it is now) also by the event's managers: the users whose `managers/{uid}` lists at least one team, while they are in `participantIds`, as for the admin channel, and no block narrows that either. `list`: the manager and the organizer only, checked on the team as it is now, so a manager who is replaced stops reading at once, and on the path, so the whole collection can be queried; a member is refused, because a query cannot leave one position out. All only within the event's period (see below) | Create and update by the user themself (`uid` is the document id), only within the event's period, while they are in the team's `memberIds` or are its `managerId`, and their `users/{uid}.locationSharingEnabled` is `true`, and only with a valid `position` and `measuredAt`. Delete always allowed to the user themself, so they can clean up after turning sharing off, leaving the team, or the event ending or being deleted. To the event's organizer, who is the one who takes a volunteer out of a team (see below), only when the commit leaves `uid` out of the team, neither among its `memberIds` nor its `managerId`, or leaves no team at all: their delete rides with the removal rather than standing on its own. Not to the team's manager, who writes neither `memberIds` nor `managerId` |
| `teams/{teamId}/messages/{messageId}` | The team's members (`memberIds`), its manager (`managerId`) and the event's organizer, checked on the team as it is now, so someone removed from the team or who withdraws loses access at once. Checked on the path, so the whole channel can be queried | Create by the same users, with only `senderId` equal to the signed-in user, `sentAt` equal to the request time and a trimmed `text` of 1 to 1000 characters, and an optional boolean `announcement`, `true` only from the team's manager, and none while the team is `deleting`. Update by the organizer only to remove it: `removed` set to `true` and `text` deleted, nothing else. Delete by the organizer while the team is `deleting` |
| `channels/general/messages/{messageId}` | The event's organizer and its participants (`participantIds`), checked on the participants as they are now, so someone who withdraws or is rejected loses access at once. A team's manager is always a participant, since they are appointed among its members. Checked on the path, so the whole channel can be queried | Create by the same users, with the same fields as a team's message, an announcement only from the organizer. Update by the organizer only to remove it, as in a team's channel. Delete by the organizer while the event is `deleting` |
| `channels/admin/messages/{messageId}` | The event's organizer, and its managers: the users whose `managers/{uid}` lists at least one team, while they are in `participantIds`. Both are checked as they are now, so a manager who is replaced, withdraws or is rejected loses access at once, and a new one gets it. Checked on the path, so the whole channel can be queried | Create by the same users, with the same fields as a team's message, an announcement only from the organizer. Update by the organizer only to remove it, as in a team's channel. Delete by the organizer while the event is `deleting` |
| `reports/{reportId}` | The event's organizer only, not even the reporter. Checked on the path, so the reports can be queried | Create by a signed-in user who can use the channel of the message, as its messages say (none of a team's message while the team is `deleting`, and none at all while the event is `deleting`), under the id `{messageId}_{reporterId}`, with `reporterId` equal to the signed-in user and every field above: `teamId` only for a team's channel, `details` only when the reporter added some, a known `reason` and `createdAt` equal to the request time. The message must have been sent by someone else, and `senderId`, `text` and `sentAt` must equal the message stored in that channel. No update. Delete by the organizer only, which handles the report, also on a report already gone |
| `missions/{missionId}/checkIns/{uid}` | The volunteer while they are a participant of the event or while their account is being deleted, the manager of the mission's team, or the organizer. A volunteer who withdrew or was rejected no longer reads theirs (#337). Checked on the path, so a missing check-in can be read | Create only, for a uid in the mission's `assigneeIds` who is still a participant of the event (a volunteer who withdrew or was rejected stays assigned until unassigned), with `userId` equal to the document id, `checkedInBy` equal to the signed-in user, `checkedInAt` equal to the request time and, if given, `occurredAt` a timestamp no earlier than 15 minutes before the mission's `startAt`, when the check-in window opens. `SELF` by the volunteer themself; `MANAGER` by the manager of the mission's team or the organizer (only the organizer for a mission of no team). No update. Delete by the organizer, in the commit that deletes the mission |

A collection-group rule (`/{path=**}/membershipRequests/{uid}`) lets a volunteer list their own
requests across all events.

Likewise, `/{path=**}/missions/{missionId}` lets a volunteer list the missions whose `assigneeIds`
contain them, across all events, and nobody else's.

`/{path=**}/checkIns/{uid}` lets a volunteer list their own check-ins across all missions, filtered
by `userId`.

Both only allow `list`: rules combine with OR, so a `read` there would also let anyone on
`assigneeIds` `get` a mission, or their check-in, directly, past the participation the rules of the
event check (#337).

`/{path=**}/cover/{coverId}` lets a user list the covers they uploaded across all events, filtered
by `organizerId`, and nobody else's (#923).

Collection-group queries need a collection-group index on the filtered field, declared in
`firestore.indexes.json` (`membershipRequests.userId`, `missions.assigneeIds`, `checkIns.userId`,
`cover.organizerId`).
The emulator does not check indexes, so a missing one only fails in production. The "Deploy
Firestore" workflow deploys `firestore.rules` and `firestore.indexes.json` on every push to `main`
that changes them; it can also be run by hand from the Actions tab.

**Valid fields** of `teams` and `missions`: no field outside the ones of this page
(except the legacy `checkInZone` of teams written before #164, kept as it was or removed, never added), and each field that is there with its type above (`volunteersNeeded` of a mission an integer of
at least 1, a `location` with a non-blank address and either coordinates in range or none at all). A time slot ends after it
starts. A field may still be absent: the mappers fail loudly on a missing required one, and a rule
requiring every field would refuse the partial documents the emulator tests write.

A withdrawal is the one exception to the table above: a volunteer may delete their own request
and, in the same commit, remove themself (and only themself) from `eventParticipants` and from their
team: from its `memberIds`, or, for its manager, from `managerId`, which becomes `null`. A request
can only be deleted once its volunteer is no longer a participant, and never once it is
`REJECTED`, so a volunteer cannot undo a rejection by applying again.

An event being deleted is the other exception: while it is `deleting`, every write the table
allows under it, and to its `eventParticipants`, is refused, except those its deletion needs, which
only its organizer makes, and a volunteer's delete of their own position (see "Deleting an event").

## Known gaps

- **A request of no team is refused only by the app in an event that has teams** (#1083). A rule
  cannot list an event's teams, so the rules accept a request without `teamId` in any event. The
  app reads the teams' public cards again right before sending it, outside the transaction (which
  cannot query them): if the organizer adds the first team in between, if the volunteer's cache is
  stale, or if the teams have no public card yet, the request still arrives without a team, as one
  from another client would. A request whose team was deleted (#581) is of no team too, in an event
  that may have other teams. It is decided like any other, and an accepted volunteer stays in no
  team until the organizer moves them into one from People.
- **Two concurrent decisions on a request are refused by the app, not by the rules (#200).** The
  app decides in a transaction that reads the request first, and refuses with a conflict when its
  status is no longer the one the organizer saw. The rules cannot know which status that was: a
  client writing outside the app, or an older version of it, can still overwrite a decision taken
  meanwhile by another organizer, within the transitions the rules allow.
- **Anyone signed in can write in anyone's inbox.** Which actions concern whom cannot be checked
  by the rules: requiring the sender and each recipient to share the event would take a read per
  recipient, and a batch is allowed 20, so an announcement to a large event would be refused with
  its message. Only `senderId` is trusted, as the rules make it the writer: someone could fill an
  inbox they know the uid of (uids cannot be listed, so mostly the people of their events). The
  real cost is the text, not the data: anyone who can open an event (its join code is enough)
  can read the uids of its volunteers in its teams and send them a false `ANNOUNCEMENT` ("Event cancelled, don't come") or `MISSION_CHANGED` ("07:00, gate B")
  under the real `eventTitle`, with any name in `data`. It shows up as a system notification, and
  people act on it without tapping it, so the rules protecting the screens it opens do not help.
  The phone shows the sender's name from the public profile of `senderId` rather than the one in
  `data` when it can read it (`NotificationEngine`, #614), and the one in `data` otherwise, such
  as offline with the profile not cached; the rest of the text cannot be checked. Neither the number
  nor the size of the notifications is bounded, not even on the phone: dropping a sender's
  notifications past a number would also drop real ones, such as six missions assigned while the
  phone was offline, and the format grouping them by event already limits how many the shade
  shows. A size limit would only stop someone writing outside the app (in
  the app, the preview comes from a chat message, at most 1000 characters, and titles and team
  names from forms), who could still send as many short ones as they like. Refusing the requests
  that do not come from the app (Firebase App Check) would make both much harder, which the rules
  cannot do. Nothing ties the keys of `data` to the `kind`. A server writing the notifications
  (Cloud Function) would close all of it.
- **An action notifies at most 499 people.** A batch or transaction holds at most 500 writes, and
  the notifications go in the one of their action, so the two are stored together or not at all:
  an announcement in an event of 500 participants or more would be refused, its message with it.
  Splitting the notifications into other commits would lose that; a Cloud Function writing them
  would not have the limit.
- **A second report of the same message looks sent, but is refused.** A report is keyed by the
  message and its reporter, so a replayed write lands on the same document. Reporting the same
  message again, once the first report reached the server, is then an update, which the rules
  refuse (`allow update: if false` on `reports/{reportId}`) until the organizer handles the
  first. `ReportRepository.report` does not wait for the server, so the chat says "Thanks for
  your report" and the refusal is only logged: the organizer sees the first report, with its
  reason and details, not the second.
- **Some bounds on a mission's assignees are only checked by the app.** The rules check the
  organizer's assignees as a manager's: nobody listed twice, and never above `volunteersNeeded`
  when a mission is created or someone is added to one, and only participants of the event, or
  the organizer themself, added (#1121). Nobody is added to a mission completed by hand or past
  its `endAt` by the server's clock either, whoever writes it, but only on an update: a mission
  created already completed keeps the assignees it was written with, on purpose (see the missions
  above, #1122). The organizer's bound does not apply when nobody is added,
  though: lowering `volunteersNeeded` below the assignees already listed, without touching
  `assigneeIds`, is only refused by the app (`VolunteersBelowAssigneesException`), as for a manager
  the rules check the size on every write. Nor do the rules check that a volunteer is free at
  that time: they cannot query their other missions.
- **Only the app keeps assignees within their shifts.** In an event with shifts, the Assign dialog
  and the add mission form refuse someone whose chosen shifts do not cover the whole mission
  (#925), but the rules do not: checking it would take a read of every shift the mission spans
  for each assignee, and a mission's time can change after its people are assigned. Moving a
  mission keeps its assignees, even outside their shifts. The app reads the shifts from the
  server for that check, so picking assignees needs a connection.
- **Saved assignees replace the whole list.** Saving who is assigned to a mission is a read, then
  a batch rather than a transaction, so it is kept on the phone offline (#1077). The read and the
  commit are not atomic, online too, and offline the commit may be sent much later. It writes the
  whole `assigneeIds` the organizer picked, checked against the mission as the phone last read it,
  so both the list and its notifications may rest on stale data:
  - a change made meanwhile on another phone is overwritten once it is sent, and the notifications
    may tell someone of an assignment the stored list already had, or no longer had;
  - a cleanup that took someone off the mission meanwhile is undone when that person is still
    picked and still a participant of the event: someone moved out of the team, who then also gets
    a MISSION_ASSIGNED in an inbox `deleteAll` may already have emptied. The transaction this
    replaced also wrote the picked list, so the same happened when the cleanup ran while the dialog
    was open; offline, the window lasts until the save is sent. Someone who left the event
    (`leaveEveryEvent`) or deleted their account (`leaveAssignedMissions`) is out of
    `eventParticipants`, so the rules now refuse the save that would put them back (#1121).

  The rules still refuse a list above `volunteersNeeded`, onto a completed mission, or one that adds
  someone who is no longer a participant, but such a refusal, once the app said the change was
  kept, is not reported.

- **A mission assigned during a move keeps the volunteer.** The missions to leave are found by a
  query, which a transaction cannot run, so they are read before it: a mission of the old team
  assigned to the volunteer between that query and the commit keeps them, as it would if it were
  assigned right after the move. The missions that are completed or over keep them on purpose,
  since their attendance is built from their assignees.
- **The rules do not require every field of `teams` and `missions`.** They refuse
  unknown fields and wrong types, but a document missing a required field is only caught by the
  mappers.
- **A volunteer who left can still list their missions and check-ins.** They stay in
  `assigneeIds` until unassigned, and the collection-group queries of their missions and
  check-ins cannot check participation: nothing in such a query binds the event of each document.
  They can no longer `get` one directly (#337). Taking them off `assigneeIds` when they withdraw or
  are rejected would close it, but #259 keeps them there so the organizer sees whom to unassign.
  The tombstone that lets an account being deleted take itself off its missions is the user's own
  write, so a former participant can also reopen those direct reads by starting their own
  deletion: it cannot be undone and ends with the account gone, but a deletion that fails after
  the tombstone keeps these reads until it is resumed.
- **A shift opened before the public slots has none.** No slot is written for it afterwards, so a
  candidate sees no shift to pick on such an event, and applying to it or changing to it reads it
  as closed. Only the events whose shifts were opened since are used.
- **The rules check the link between a request and its shifts from the shift's side only.** A
  rule cannot go through a request's `shiftIds`, so it cannot check that each of those shifts lists
  the volunteer, that its elements are distinct shift ids, nor that `availability` matches the
  chosen slots: the app keeps them right. Nor can it require the shifts to be written with the
  request: a pending volunteer can drop a shift from their `shiftIds` and stay in it, so freeing a
  volunteer's shifts looks for those whose `volunteerIds` list them rather than trust `shiftIds`.
  The other way, a pending request still listing a shift the organizer took the volunteer out of
  lets them put themself back before it starts; the organizer can still reject them. The organizer
  may remove any volunteer from a shift, since a rule cannot check several removed at once, which
  deleting the event needs; they may reject anyone anyway.
- **A write that changes nothing tells who chose a shift.** A volunteer's write of a shift that
  leaves `volunteerIds` as it is passes, so a withdrawal, a change of shifts or an account deletion
  still commits when the organizer already took them out of a shift their request names, which the
  app takes them out of again without reading it.

  **Closed.** It passes for one of the shift's own volunteers, who read it anyway. For anyone else
  it needs both that their request named the shift or they are a participant of the event, who reads
  every shift of it, and that the commit leaves their request not naming it, which is what those
  three workflows do. Someone signed in who may not read the shift, and whose request does not name
  it, is refused and learns nothing.

  **Left.** An `arrayUnion` of someone else's uid changes nothing exactly when that uid is already
  in the shift, and an `arrayRemove` of it exactly when it is not, so the commit that takes the
  shift out of the writer's own `shiftIds` answers whether a given uid is in it. Anyone who can open
  the event can get there while it recruits: applying is enough, `shiftIds` is never checked against
  the event's shifts (see above), so it may name any of them, and it may name the shift again
  afterwards. Nor is an answer dear: one commit may drop a whole group of shifts and write every one
  of them, and it passes only if every one of those writes changes nothing, which answers for the
  group at once, as a conjunction that a few more commits narrow to the shift. For a shift that has
  not started the answer tells them no more than joining it would, which the gap above leaves them;
  for one that has started, which they may no longer join, it tells them more.

  **Why it stays.** Refusing it on a shift that has started would stop a volunteer withdrawing from
  an event in progress, and no rule can tell the app's cleanup from a probe: both leave
  `volunteerIds` exactly as it was. Closing it needs the shifts to record a volunteer one document
  at a time rather than in a list, where leaving is a delete of one's own document and addresses
  nobody else, which these rules do not change.
- **Leaving a shift can fail once if the organizer takes the volunteer out meanwhile.** Leaving
  shifts finds those that list the volunteer with an `array-contains` query, which a transaction
  cannot run, then reads them in the transaction. If the organizer takes a pending volunteer out
  of one of them in between, that read is refused, since the shift no longer lists them, and the
  withdrawal or the change of shifts fails. Trying again works: the query no longer finds it. An
  accepted volunteer is a participant of the event, so that read passes, and so does the write that
  takes them out of a shift they are already out of, which is why a participant may make one.
- **The organizer can close a slot volunteers chose, in two writes.** They may take every
  volunteer out of it, then close it once empty. In the app they only do so by rejecting those
  volunteers, but a pending request could then list a shift that no longer exists: the app skips
  the shifts that are gone when a volunteer withdraws or changes their shifts.
- **A request chooses at most 490 shifts.** A product bound, more than 40 days of 2 h slots, every
  one chosen: applying, changing them and leaving them all each write the request and those shifts
  in one commit, so the bound keeps those commits small. Every shift write reads the event, to see
  who organizes it or that it is not being deleted. One that puts the writer in a shift or takes
  them out reads their request again in the rules; one that changes nothing, by someone the shift
  does not list, reads it once before the commit instead, and the event's participants when that
  leaves it undecided; one that changes nothing by a volunteer the shift lists reads neither. The
  emulator does not stop such a commit, which shows nothing about the limits: it enforces none. The
  limits count the reads of one document once only where it is cached, which the official wording
  says may happen rather than promising it, so production is to be checked once deployed.
- **The rules do not check that a slot starts on an even hour.** That depends on the time zone,
  which only the app knows (`slotOf`): the rules accept any start on a quarter of an hour.
- **`displayName` is in both `users/{uid}` and `publicProfiles/{uid}`.** The rules keep them equal,
  so the copy cannot go stale; #234 proposes to keep it in the public profile only.
- **Deleting an event does not delete its subcollections.** Whoever implements event deletion has
  to remove them explicitly, as "Deleting an event" lets the organizer do. `liveLocations` is the
  one place the rules already account for it: every read and write under a deleted event is
  denied, since a team's manager and members would otherwise go on reading the positions orphaned
  under it. Only the volunteer's own delete still works, so the orphans can be cleaned up: the
  organizer's delete is not an exception here, because it is granted by reading the event's
  `organizerId`, which a deleted event no longer has. Its
  `joinCodes/{code}` is in the same case: its delete is granted by reading the event, so the code
  has to be deleted before the event, or in the same batch, or it stays reserved for good.
- **A shared position outlives the consent, until an hour after the event ends.** Listing
  `liveLocations` is allowed by the path alone, because a condition on each document would make the
  manager's query of the collection fail as soon as one volunteer no longer satisfied it (rules are
  not query filters). Turning `locationSharingEnabled` off, or leaving the team, therefore stops
  the updates at once but does not hide the last position, and neither does the rest of the rules:
  `memberIds` and the consent are read with the document's `uid`, so requiring either of them for
  `list` would break the readers' query instead of hiding one document.

  What bounds the exposure is the event's period: once `endAt` plus the hour of margin has passed,
  nobody reads the position any more, whatever happened to the consent or the membership. Inside
  the period, only a delete hides it, which the volunteer may always do and the organizer only
  with the removal from the team (see below):

  - **Sharing turned off:** done in Settings (#404). `UserRepository.setLocationSharing` writes
    the setting and deletes the volunteer's position in each of their teams **in one batch**, so
    the server receives both at once and the team stops seeing the position at that moment.
    The teams are those the volunteer staffs or manages, in every event they were accepted to,
    and the batch also deletes their position in the staff channel of every event they organize.

    What the team still sees while the change has not reached the server:

    - **Offline:** the batch is saved on the device and sent as a whole once it reconnects, also
      after the app was closed. Until then the team sees the **last position this device shared
      before going offline**, and no newer one from it: a device sends its queued writes in order,
      so a position it queued after the change arrives after the setting and is refused. Settings
      tells the volunteer so.
    - **Another device of the same user:** the rules check the consent stored on the server, so a
      device that is online keeps publishing until the server receives the change.
    - **A team the device never loaded:** offline, the teams come from the cache, so a team never
      opened on this device is missed. The publisher removes its position at its next session in
      that team, since it removes it whenever the consent is off. Sessions run only within
      the event's period and stop at `endAt`: if none comes before the end, the position stays
      stored and readable until an hour after `endAt`, then nobody can read it.
    - **Uninstalled, or never reconnected:** the batch never leaves the device, and the position
      stays stored, and readable to the team and the organizer until an hour after `endAt`. The
      organizer cannot clear it for them either, its owner still being in the team. What the period
      bounds is the reading: the document itself stays until that owner's app deletes it, which
      deleting their account does for every team they are in. So a volunteer who revokes the
      consent from a device that never comes back, and never deletes their account, leaves a
      position nobody reads after the event, and nobody removes.
  - **Leaving the team:** done. Every path that takes a volunteer out of a team's `memberIds`
    deletes their position in the same commit, so the team stops seeing it at once:

    | Path | Who writes it | Atomic because |
    |---|---|---|
    | `MembershipRequestRepository.withdraw` | the volunteer | one transaction, with the request and `memberIds` |
    | `MembershipRequestRepository.reject` of an accepted volunteer | the organizer | the same transaction as the status and `memberIds` |
    | `TeamRepository.removeMember` | the organizer | one transaction, with the `memberIds` update |

    A manager's own position (#888) follows the same paths: a manager who withdraws or is rejected
    leaves the management in the transaction that deletes it, `deleteTeam` deletes it with the team,
    and turning sharing off deletes it with the positions of the teams they staff. `setManager`
    deletes no position: the member it appoints keeps the one they shared, now read as the
    manager's, and the manager it replaces goes back to the members with theirs, which their team
    still reads but the event's other managers no longer do.

    The organizer's position in the staff channel (#889) leaves no team, so none of these paths
    concerns it. Deleting the event deletes it, by its id, and turning sharing off deletes it in
    the same batch as the setting, for each event the user organizes that this device has cached:
    they are read from the cache only, so the batch is queued at once even on a bad connection. An
    event never loaded on this device is missed, as a team can be, and the publisher removes that
    position at its next session.

    `delete` is therefore allowed to the volunteer **and** to the event's organizer: a removal the
    organizer makes cannot wait for the volunteer's device, which may be offline, killed or
    uninstalled. The manager is deliberately left out, since they write neither `memberIds` nor
    `managerId` and so never remove anyone. A batch or a transaction commits whole, so a membership
    change that is refused deletes nothing either.

    The organizer's delete is bounded by the team the commit leaves behind (`isInTheTeamAfter`): it
    is allowed only once `uid` is out of the team, neither among its `memberIds` nor its
    `managerId`, or once there is no team left to read. Every path above satisfies it, each
    deleting the position in the very commit that takes the volunteer out, and so do `deleteTeam`
    and the deletion of an event, which delete the team with the positions. What it refuses is the
    delete that stands on its own, on someone the team still has: one commit cannot take a valid
    position off the maps that read it and put nowhere in its place. It reads the membership, not
    the right to share one - the consent and the period decide that - so turning the consent off
    still leaves the position to its owner alone to delete. It still allows one left under a team
    that is gone, and the organizer's own in the staff channel, which has no team document.

    It costs that delete one `getAfter` of the team, so one on its own makes 2 of the 10 document
    accesses a single-document request may make, while a delete of one's own position makes none,
    `request.auth.uid == uid` being tested first.

    What it costs in a commit rests on something Firebase does not promise: the limits say only
    that "some document access calls may be cached, and cached calls do not count towards the
    limits", without saying which. That one team read by several writes of a batch counts once is
    therefore an assumption, the one `MAX_CARDS_PER_BATCH` already makes, its "10 cards are already
    refused" fitting no other count. On it, `reject` and `moveToTeam` pay nothing, the rules of the
    decision they write already reading that same team with `getAfter` (`isTeamMemberAfter`,
    `isMove`), while `removeMember` and the last batch of `deleteTeam` pay one access more,
    whatever the number of positions. Counted once per write instead, that batch makes 8 accesses
    plus 2 per position and per pending application where it made 8 plus 1 and 2, so a team of
    about six would stop being deletable - and `ensurePublicCards` would already be refused at the
    five cards it allows itself (5 x 5). The emulator enforces no access limit, as it enforces no
    index, so only production tells the two counts apart.

    What this is **not** is a guarantee that a stored position always matches `memberIds`. Rules
    *can* inspect the state a commit will leave behind, with `getAfter()` and `existsAfter()`:
    `membershipRequests` already uses them to require a decision to agree with `memberIds` after
    the same commit (`isTeamMemberAfter`), and the organizer's delete above is conditioned the same
    way. What no rule can do is the converse - require a write to `memberIds` to be accompanied by
    the delete - so two gaps are left:

    - **Not enforced, and not enforceable by rules:** an organizer writing `memberIds` directly,
      rather than through these repositories, removes a volunteer without deleting their position.
      It then stays readable until the volunteer's app deletes it, the organizer deletes it (which
      the condition above still allows, the volunteer being out of the team) or an hour after
      `endAt`. Only a backend mechanism closes it.
    - **Two commits still do what one cannot.** The condition is read per commit, so an organizer
      writing Firestore directly can take a volunteer out with their position, then put them back
      in `memberIds`: the volunteer is in the team again with no position, until their app shares
      the next one. The app itself never does this, and the removal it does make tells the team's
      manager (`TEAM_CHANGED`), which a raw client would not.

    What they leave readable is bounded by the event's period, like every read here. Closing the
    first properly needs the backend mechanism the consent gap needs too (see above), which no PR
    of #305 plans.

  A collection-group query over `liveLocations` is not an option for finding a volunteer's
  positions to delete: there is no `match /{path=**}/liveLocations/{uid}` rule, so the query is
  denied however the documents are shaped, and adding a `userId` field would not change that.
- **A block hides where a volunteer goes next, not where they have been.** The rules refuse a
  blocked teammate every `get` of the volunteer's position, and only the manager and the organizer
  query the collection, so there is nothing to query around it. Three things stay out of reach:

  - **What the reader's phone already cached.** Rules run on the server, so a position read before
    the block stays in that phone's Firestore cache, and an offline or `Source.CACHE` read still
    answers from it for as long as the cache keeps it.
  - **A block made while its owner is offline.** It is recorded on the phone and sent on
    reconnect, while the rules read what the server holds, so until it lands the teammate keeps
    reading. Once it lands every read of that position is refused, whichever position is stored:
    unlike the consent above, a block refuses no write.
  - **A read already open may keep delivering.** When Firestore re-evaluates a listener's rules is
    not promised. It bills a rule evaluation "any time you update the dependent documents in your
    rules", the block included, so the refusal is expected without the volunteer's next position;
    that is unconfirmed against the emulator, so
    `LiveLocationRulesTest.listen_whenTheOwnerBlocksTheReader_isRefusedAndDeliversNoPosition` asks
    of the listener only that no position arrive, and asserts the denial on a fresh server read.

  **A block is also not a secret from the person blocked.** A refusal tells a block apart from a
  position never shared, which answers with an absent document instead, so a blocked teammate
  reading Firestore directly can infer that they were blocked. No screen of the app shows it to
  them, and the list stays unreadable to everyone but its owner, since `exists()` reads it without
  opening it, but the guarantee is the app's, not the rules'.

  A block takes the position away from the person blocked, the opposite way round from the chat,
  where it is the blocker who stops seeing them, so filtering the blocker's own map is still
  client-side work (#902). The map of a volunteer (#882) draws a refused teammate as one whose
  position is unknown rather than as an error: `LiveLocationRepository.observeLocation` reads one
  position at a time, never serves one from the local cache, and the map does not ask again about
  a person refused until its audience changes. And a block hides nothing from the team's manager
  or the event's organizer, nor a manager's own position from anyone (#888, #889).
- **A notice can exist while its event does.** An event deletion writes the notices (step 2),
  then deletes the rest. Interrupted and never called again, it leaves the notices next to an event
  that is still there, marked `deleting` and closed to writes. The rules cannot tell, and the
  screens that show the notices must not assume the event is gone (#802).
- **An expired notice is deleted only by the app of its user.** The server deletes nothing at
  `endAt`: the app removes the notices it reads past their end, so a user who never opens their
  events again keeps theirs until they delete their account, or until the administrative cleanup
  (#817) sweeps them. The privacy policies say so.
- **A cover can be left without its event.** It is uploaded before its event is created, so an
  organizer who uploads a cover and then gives up creating the event, or whose creation fails, leaves
  a cover that no event marks with `hasCover`. Deleting the account sweeps them (#923), but nothing
  does while the account lives: they stay until it is deleted, or until the administrative cleanup
  (#817) sweeps them, if it ever needs to. The rules cannot limit how many covers a user uploads
  under event ids never created, and since the free tier stores 1 GiB for the whole database, about
  1,500 such covers of 700 KB would fill it, after which every write of the app fails, not just
  covers.
- **Offline:** with Firestore's persistent cache, a query made offline returns cached data, which
  can be empty or stale, rather than failing. Transactions need a connection. A write the app
  reported kept on the phone, or left while it waited (a mission created or completed, a team
  created or edited, a slot closed, a check-in, by hand (#391) or the volunteer's own), can still
  be refused by the rules once it is sent, e.g. when the event closed meanwhile: the rules cannot
  accept it later, so the refusal is reported to `RefusedWrites`, for a message to the user
  (#1058). So is the refusal of a write that never waits, shown at once and rolled back by the
  listener: a block or an unblock, a report, the reports handled and a message removed (#1106).
  Only while the app runs: a write still queued when the process dies goes out at the next
  launch, and a refusal then is not reported.
