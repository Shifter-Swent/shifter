<!-- Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com> -->
<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" alt="Shifter" width="96" />

<h1>Shifter</h1>

<p>Volunteer recruitment and workforce management for events, on Android.</p>

<a href="https://github.com/Shifter-Swent/shifter/actions/workflows/ci.yml"><img alt="CI" src="https://img.shields.io/github/actions/workflow/status/Shifter-Swent/shifter/ci.yml?branch=main&style=flat-square&label=CI" /></a>
<a href="https://sonarcloud.io/summary/new_code?id=Shifter-Swent_shifter"><img alt="Quality gate" src="https://img.shields.io/sonar/quality_gate/Shifter-Swent_shifter?server=https%3A%2F%2Fsonarcloud.io&style=flat-square&label=quality%20gate" /></a>
<a href="https://sonarcloud.io/summary/overall?id=Shifter-Swent_shifter"><img alt="Coverage" src="https://img.shields.io/sonar/coverage/Shifter-Swent_shifter?server=https%3A%2F%2Fsonarcloud.io&style=flat-square&label=coverage" /></a>
<a href="https://github.com/Shifter-Swent/shifter/releases"><img alt="Release" src="https://img.shields.io/github/v/release/Shifter-Swent/shifter?include_prereleases&style=flat-square&label=release" /></a>

</div>

---

Shifter is an Android app that runs the volunteers of an event, from recruitment to the event day.
Organizers create the event, open its shifts and teams, and accept who applies; Shifter proposes
a schedule they accept in one tap. On the day, volunteers see where to be, are checked in by GPS
when they get there, and their managers follow their team on a live map.

One account, two modes: **Volunteer** or **Organizer**, chosen at the first sign-in and switched in
Settings. An organizer appoints a **manager** for each team, a volunteer who then runs that team.

- **Latest APK**: [Releases](https://github.com/Shifter-Swent/shifter/releases) (each milestone),
  or the *Build APK* workflow of the Actions tab for the current `main`.
- **Design**: [Figma](https://www.figma.com/design/mO0rO29TWFRdEhGfm0NPDT/Shifter-Design)
  (Mockup, Wireframe and Testing boards), in the version delivered for
  [M3](https://www.figma.com/design/mO0rO29TWFRdEhGfm0NPDT/Shifter-Design?version-id=2431524910761803614&node-id=6133-46207&p=f).
- **Architecture, diagrams and conventions**: the [wiki](https://github.com/Shifter-Swent/shifter/wiki), and the short
  version of the parts that are hard to get right on its [Hard parts](https://github.com/Shifter-Swent/shifter/wiki/Hard-parts) page.
- **New here?** See [Your first contribution](#your-first-contribution).
- **Backlog**: the [Scrum Board](https://github.com/orgs/Shifter-Swent/projects/2) (team members).

## What the app does

Only what is on `main`. What is planned is listed apart, in [Planned](#planned).

**Sign-in and modes**
- Google Sign-In, then the privacy policy and the terms of use to accept, then the choice of a
  mode, confirmed before it is saved.
- An introduction to the mode chosen, which opens once by itself and is replayable from Settings.
- Settings: the mode (applied at once, also offline), the theme, sharing one's location, a switch
  per kind of notification, the people one blocked, the privacy policy and terms of use, and
  deleting one's account.
- Light and dark themes: System default, Dark or Light, chosen in Settings and applied at once.

**Organizing an event**
- Create an event step by step: its details and a cover photo, or the default cover of its type;
  its place picked on a map; its dates; its teams; its shifts; then a review and the join code.
  The event, its join code and its teams are created together at the end, or not at all: if that
  fails, the draft is kept to try again. It needs a connection, but the draft can be filled in
  offline, and it survives Android stopping the app.
- Forms show each error in its field and go back to the first one; a date or a time that does not
  fit shows its error as soon as it is picked.
- Invite volunteers with a join code, shown as text and as a QR code in the event's Sharing tab,
  and shared to another app, the QR code as an image.
- Delete the event from its Overview, with everything under it.
- Teams: create, edit and delete them, each with its icon. In People, appoint or remove each
  team's manager, and move a volunteer to another team. Deleting a team keeps its pending
  applications, now without a team, and the organizer is told how many.
- Shifts: open 2-hour slots on a week grid.
- Missions: create and edit them, with their place, time, team and number of spots. The place may
  be an address alone, with no point on the map, and such a mission has no GPS check-in. A manager
  does the same for their own team's missions, and marks them completed.
- Offline, creating a mission, creating or editing a team, closing a slot, assigning people from
  the Overview and marking a mission completed are kept on the phone and sent once back online;
  until then their cards say "Not synced yet", and a pill above the event's tab bar says "Waiting to
  sync", then "Synced". Editing a mission, assigning people from the dialog and saving a generated
  schedule say they need a connection. If the server later refuses a mission, a team, a closed
  slot or a completion kept on the phone, a message says what was not saved. Each write is
  listed in [Offline writes and conflicts](docs/firestore-schema.md#offline-writes-and-conflicts).

**Joining an event**
- Join with the code, typed or scanned with the camera, then apply step by step: the event's
  details, a team, if the event has any, and the shifts one can work.
- My Events: the events one organizes or volunteers in, with the state of each application; change
  one's shifts while the application is pending, or withdraw from the event. An event slides in
  over My Events and is swiped away from its first tab to come back. An event its organizer
  deleted stays there, marked as deleted, until its end or until one removes it.
- The organizer accepts or rejects each application, in a list that updates live, and can undo a
  rejection from its snackbar.

**Scheduling**
- *Generate schedule* proposes who works each mission, from the shifts the volunteers chose; the
  organizer accepts it in one tap, or assigns people by hand.
- The organizer's Overview shows the missions one day at a time, with who is on each and how many
  spots are open.

**Event day** (GPS)
- Volunteers: their Planning, one day at a time, with a card for what they do now and next.
- GPS check-in: from 15 minutes before a mission, a volunteer is checked in when the app has them
  within 50 m of its place, with an accuracy of 30 m or better. Offline, the check-in is kept on the
  phone, as long as its missions were loaded before, and sent once the connection is back; the
  volunteer is told once it is confirmed, or if the server refuses it.
- Managers: their team's card (who is running, arriving, missing), a manual check-in with Undo, and
  the attendance of each mission. If the server refuses a manual check-in after its screen is left,
  a message names the volunteer who was not checked in. A manager is checked in by GPS to their own
  missions too.
- Live map: the missions that concern one's role and the venue, with one's own position, and the
  people shown as dots with their initials, filtered by role. A tap on a mission opens its card,
  swiped between the missions sharing a place; a tap on a person opens theirs, with their teams,
  their role, how far away they are, how old their position is, and a Contact button that opens
  a channel shared with them. While the event runs and the app is open, a volunteer who turned
  sharing on in Settings shares their position with their team's manager, who sees it on the map,
  and an organizer shares theirs with the event's managers. An icon in the top bar says whether
  one's position is being shared.

**Communication**
- A chat per team, a general channel for the whole event and an admin channel for organizers and
  managers, each listed with its last message and how many are unread. Organizers post
  announcements in the general and admin channels, managers in their team's, and the latest one
  stays pinned above the messages. A divider marks where the unread messages start, with a button
  to come back down to them. Offline, a message waits on the phone and is sent once back online;
  an announcement says it needs a connection, and its draft is kept.
- Report a message to the event's organizer, or block its author: a blocked person's messages are
  hidden. The organizer handles each report from People: dismiss it, delete the message, or remove
  its author from the event. A block or an unblock, a report, a dismissed report or a deleted
  message is shown at once, and a message says so if the server later refuses it; removing an
  author needs a connection.
- Android notifications: one's application decided, a mission assigned or changed, an
  announcement; to a manager, a volunteer joining or leaving their team and a missed check-in; to
  the organizer, a new application and a mission starting within 24 h with open spots. Most are
  written by the app of whoever acts, in the recipient's inbox in Firestore; the missed check-in
  and the open spots are computed on the recipient's phone. Tapping one opens its screen.

## Planned

Still open, and tracked on the
[Sprint Dependencies](https://github.com/Shifter-Swent/shifter/wiki/Sprint-Dependencies) page:

- The administrative cleanup behind an account deletion (#817).

## Architecture

Kotlin, Jetpack Compose and Firebase (Auth, Firestore), in **MVVM**. The code is in
`app/src/main/java/com/android/shifter/`, under the package `com.swent.shifter`. The full
picture, with one diagram per epic and a table of the repositories each screen uses, is on the
wiki's [Architecture](https://github.com/Shifter-Swent/shifter/wiki/Architecture) page.

```
ui/<feature>/      Compose screens (stateless) and their ViewModels
       │  depend on repository interfaces only
model/<feature>/   data classes, repository interfaces, their Firebase implementations,
                   pure rules (shifts, schedule proposal, check-in eligibility)
       │
Firebase Auth · Firestore · device GPS · camera · clock
```

- **Firebase only lives in `model/`.** A ViewModel never imports it: it takes repository
  interfaces, so its tests run on fakes. The GPS (`LocationProvider`), the camera (`QrScanner`) and
  the time (`MinuteClock`) are behind interfaces too.
- **One app, two modes.** Sign-in, the repositories and most components are shared. The mode only
  picks which screens `ShifterNavHost` shows: the volunteer's or the organizer's tabs of an event.
- **Rules are the security.** `firestore.rules` checks who may read and write each document (by
  role: organizer, manager, member), and is tested against the emulator. Its schema is in
  [`docs/firestore-schema.md`](docs/firestore-schema.md).
- **Offline**: Firestore keeps a cache on the phone. Screens read it while offline, and a
  repository says when what it gives comes from the cache (`Synced.fromCache`). Which writes are
  kept on the phone, which need a connection, and how two changes of the same data resolve is in
  [Offline writes and conflicts](docs/firestore-schema.md#offline-writes-and-conflicts).

Key components:

| Component | Where | Role |
|---|---|---|
| `MainActivity`, `ShifterNavHost` | root package, `ui/navigation/` | Start, sign-in, the two modes' graphs, and opening the screen of a tapped notification |
| `RepositoryProvider`, `RepositoryProviderFactory` | `model/` | One holder of the repository interfaces, filled with the Firestore ones in the app (or on the emulators in instrumented tests) and with fakes in unit tests |
| Repositories (`EventRepository`, `TeamRepository`, `MissionRepository`, `MembershipRequestRepository`, `ShiftRepository`, `CheckInRepository`, `ChatRepository`, `UserRepository`…) | `model/<feature>/` | Interface plus its implementation, mostly Firestore, one per collection |
| `proposeSchedule` | `model/schedule/` | The schedule proposal, a pure function |
| `AutoCheckInViewModel`, `CheckInEligibility` | `ui/checkin/`, `model/checkin/` | The GPS check-in and its rules |
| `LiveLocationCoordinator`, `LiveLocationPublisher` | `model/location/` | Sharing the volunteer's position while the event runs and the app is open |
| `NotificationEngine` | `model/notification/` | Reads the inbox, runs the timed checks, posts the Android notifications |

## Getting started

**Requirements**: Android Studio (recent), JDK 21 (the code targets Java 17, but the Firebase
emulators need 21, as on the CI), Node.js 20 or newer (for the Firebase emulators), an Android
emulator with Google APIs or a phone (Android 9, API 28, or newer; the CI tests on API 36).

1. Clone the repository. `app/google-services.json` is committed: the app talks to the team's
   Firebase project.
2. Tell Gradle where the Android SDK is. Android Studio writes `sdk.dir` to `local.properties` when
   it opens the project. From the command line, as an agent does, set `ANDROID_HOME` to the SDK, or
   write that line yourself:
   ```properties
   sdk.dir=/path/to/Android/Sdk
   ```
3. Add the Maps key to `local.properties` (never committed; ask for it with an access request, see
   [Your first contribution](#your-first-contribution)):
   ```properties
   MAPS_API_KEY=...
   ```
   Without it the app builds and runs, but the map stays grey.
4. Run the app: `./gradlew installDebug`, or Run in Android Studio.
   Google Sign-In only works with a debug key whose SHA-1 is registered in the Firebase project.
   Ask for yours to be registered with the same access request. The team's shared debug keystore,
   whose SHA-1 is already registered and which signs the CI's APK, is the alternative: it comes
   through the same request, sent in private, and goes to `~/.android/debug.keystore`.

### Tests

```bash
./gradlew check ktfmtCheck                     # unit tests (Robolectric), lint, formatting
./gradlew ktfmtFormat                          # fix the formatting

# Instrumented tests: Compose screens, navigation, repositories and the end-to-end tests
npx firebase-tools@15 emulators:start --only auth,firestore   # in another terminal, as the CI
./gradlew connectedDebugAndroidTest            # with an Android emulator running
```

- Start the Firebase emulators **without** `--project`: they take `shifter-6f86b` from
  `.firebaserc`, as the CI does. Restart them after changing `firestore.rules`.
- Tests never reach the real backend: instrumented tests build their repositories on the emulators.
- The end-to-end tests are in `app/src/androidTest/.../e2e/`.

### Your first contribution

**What works without asking anyone.** You can build the app, run every unit test (`./gradlew check`), and run every instrumented test, end-to-end tests included, on an Android emulator with the Firebase emulators (see "Tests" above). The tests never reach the real backend, and they sign in through the Auth emulator, so they need neither the Maps key nor a registered SHA-1. Without the key the app still runs, with a grey map.

**What needs access.** Running the app against the team's Firebase project needs two things:
- **the Maps key**, for the map;
- **a debug key whose SHA-1 is registered in Firebase**, for Google Sign-In: your own, or the team's shared debug keystore, whose SHA-1 is already registered.

To get them, open an issue from the **Access request** template (`.github/ISSUE_TEMPLATE/access.md`), with your SHA-1 (`./gradlew signingReport`, variant `debug`), or ask for the shared keystore instead. Then:
- add it to the [Scrum board](https://github.com/orgs/Shifter-Swent/projects/2), in the Sprint Backlog;
- say so at the next stand-up: a teammate with access to the Firebase project assigns themself, registers your SHA-1 or sends you the shared keystore, and sends you the key in private, never in the issue;
- they close the issue once Google Sign-In works and the map shows its tiles, as its "Done when" says.

**Your first pull request, from the issue to the merge:**
1. **Pick an issue** of the Sprint Backlog on the [Scrum board](https://github.com/orgs/Shifter-Swent/projects/2). Check that no open pull request or branch already closes it. Assign yourself and move it to In Development.
2. **Read before writing:**
   - [`AGENTS.md`](AGENTS.md);
   - the wiki's [Architecture](https://github.com/Shifter-Swent/shifter/wiki/Architecture) page, for the repositories the feature uses;
   - the [Hard parts](https://github.com/Shifter-Swent/shifter/wiki/Hard-parts) page, if the issue touches offline writes, the check-in, the location, the schedule, a deletion or the notifications.
3. **Branch from `main`** as `<type>/<issue>-<slug>`, and write the tests with the code.
4. **Before pushing:**
   - run `./gradlew ktfmtCheck` and the tests of the classes you touched;
   - review your own diff with `.github/skills/SKILL.md`.
5. **Open the pull request** from the template:
   - check only what you verified;
   - say which AI did what, if any, in "Acknowledgement";
   - end with `Closes #N`.
6. **Get it merged:**
   - ask a teammate for a review, and move the issue to In Review;
   - once the CI and the Sonar quality gate are green and a reviewer approved, merge with a merge commit.

These steps are the path, not every rule. The rules each step must follow are in [Contributing](#contributing) and in `AGENTS.md`: the commit and branch names, staging only your files, the Figma frames of a changed screen, rebasing on `main` before the merge, and updating the wiki's Architecture page after it.

How we work with AI agents along the way is on the wiki's [AI-assisted development](https://github.com/Shifter-Swent/shifter/wiki/AI-assisted-development) page.

### CI

Every pull request runs, in `.github/workflows/ci.yml`: the build and unit tests, the instrumented
tests on four Android emulators with the Firebase emulators (skipped on documentation-only PRs),
then the coverage and the SonarCloud analysis. GitHub only merges with the CI green; the team's
rule (`AGENTS.md`) also requires the Sonar quality gate passed (no new issue, 95 % of the new lines
covered).

## Contributing

The full rules, for people and for AI agents, are in [`AGENTS.md`](AGENTS.md): read it first. In
short:

- **Issues**: one task, titled in the imperative, from the templates of `.github/ISSUE_TEMPLATE/`,
  with its fields on the Scrum Board.
- **Branches**: `<type>/<issue>-<slug>` from `main` (`feature`, `fix`, `refactor`, `test`, `style`,
  `docs`, `chore`; e.g. `fix/325-app-name`), updated with
  `git rebase origin/main`, never by merging `main`.
- **Commits**: `<type>: <Subject>` (`feat`, `fix`, `refactor`, `test`, `style`, `docs`, `chore`),
  imperative, 50 characters at most including the type; a body in two paragraphs, `What:` and
  `Why:`, when the subject is not enough.
- **Pull requests**: one bounded change, titled like its main commit, filled from
  `.github/pull_request_template.md`: what it does, its design choices, what it leaves out,
  screenshots for any UI change (or a short video when it helps), the Definition of Done checked,
  and the AI used, if any. Every new piece of code comes with its tests; a changed screen updates
  its Figma frames.
- **Review**: every PR has an assigned reviewer, who aims to answer within 24 hours, and at least
  one approval stands on the version that is merged. Rebased on `main` with the CI green, merged
  with a merge commit; the branch is then deleted.
- **AI agents** follow `AGENTS.md`: the MVVM boundaries, the strings in `strings_<feature>.xml`,
  colors from the theme, tests through the public API, and a `Co-authored-by` credit in each file
  and commit they write. The workflow around them — what to read before writing, the review
  skill, and who owns the result — is on the wiki's
  [AI-assisted development](https://github.com/Shifter-Swent/shifter/wiki/AI-assisted-development)
  page.
