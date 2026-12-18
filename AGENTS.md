# AGENTS.md

Durable rules for any AI agent working in this repository. Read this before acting.
Writing them down also helps the human team agree on how we build.

## The app

**Shifter** is Kotlin/Android application for volunteer recruitment and workforce management, built with an **MVVM** architecture using Jetpack Compose and Firebase.

- `model/` holds the data and repositories (Firebase Auth, Firestore with its offline cache, local stores in DataStore and SharedPreferences, Location/GPS service, Camera/QR scanner, ...). There is no Room in the project: what has to outlive the process either rides Firestore's own persisted queue and cache, or goes in DataStore (`DataStoreReadMarkerRepository`) or SharedPreferences (`TutorialProgress`, the notification stores, `AndroidAccountLocalData`).
- `ui/` holds the screens and their **ViewModels**.

## Build and test

Run from the repository root, with JDK 21 (the code targets Java 17, but the Firebase emulators need 21, as on the CI).

```bash
./gradlew installDebug                 # build and install the debug app
./gradlew check                        # unit tests (Robolectric) and lint
./gradlew ktfmtCheck                   # formatting; ./gradlew ktfmtFormat fixes it
./gradlew connectedDebugAndroidTest    # Compose, navigation, repository and end-to-end tests
```

**What to run locally, and what to leave to the CI.** Having these commands written down does not mean running the whole suite before every PR. The CI is faster at full verification — it builds, runs the unit tests, shards the instrumented tests over four Android emulators, then does coverage and Sonar — and it is the gate. Locally, prefer the quick, targeted loop:

```bash
./gradlew ktfmtCheck                                   # always: it takes seconds
./gradlew :app:testDebugUnitTest --tests 'com.swent.shifter.ui.mission.AddMissionViewModelTest'
```

Reach for the fuller commands when you actually want them, not out of duty: a whole `./gradlew check` before a cross-cutting change, or a single instrumented class while you are writing it, when a CI round-trip would be the slower loop:

```bash
./gradlew connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.swent.shifter.e2e.RecruitmentEndToEndTest
```

This changes nothing about what a PR must contain: the tests are still written with the code, and the full CI must be green before the merge. It only says where they run.

`connectedDebugAndroidTest` needs **both** an Android emulator running **and** the Firebase emulators, started in another terminal, **without** `--project` so they take `shifter-6f86b` from `.firebaserc`, as the CI does:

```bash
npx firebase-tools@15 emulators:start --only auth,firestore
```

Restart them after changing `firestore.rules`. Tests never reach the real backend. The setup, the Maps key and the signing requirements are in [`README.md`](README.md).

## Architecture rules

- Keep the **MVVM** separation. **ViewModels never import Firebase** or a repository implementation; they depend on repository interfaces. Firebase lives only in the `model/` repositories.
- Production repositories are built only in `RepositoryProviderFactory`; `RepositoryProvider` holds their interfaces, without Firebase. A ViewModel gets them through the `factory(...)` of its companion, so tests can pass fakes.
- A ViewModel exposes read-only state (e.g. a `StateFlow`, not its `MutableStateFlow`) and never holds a `Context`. Several flows are fine when their lifecycles differ, as in `MapViewModel`.
- **Device Sensors:** GPS/Location services and Camera/Barcode APIs must be abstracted behind interfaces to allow headless unit/UI testing.
- **UI Decoupling:** Compose views must be stateless where possible, accept state as values, and emit user interactions via callbacks or events to ViewModels. Business rules never live in a composable.
- A change to the Firestore schema updates `docs/firestore-schema.md`, and `firestore.rules` where the rules depend on it, in the same PR.

## Offline and sync

- Essential data (personal schedule, mission address, role/briefing, volunteer QR code, and offline QR scans) must leverage local persistence.
- Offline check-ins collected by Managers must be stored locally first and queued for automatic sync to Firestore upon reconnection.
- A transaction needs connectivity: a write that must work offline uses `set`, `update` or a `WriteBatch`. Keep a transaction where atomicity matters more than offline support, as in `MembershipRequestRepositoryFirestore`.
- A write that must be idempotent keys its document by a natural id (e.g. `checkIns/{uid}`) and updates fields or uses `arrayUnion`/`arrayRemove`, so a replayed write lands in the same place. Other documents, such as inbox notifications, may use generated ids.
- Show writes that haven't synced as pending, from `metadata.hasPendingWrites()`. Every screen defines what it shows offline: never an endless spinner or an unexplained error.
- "Offline writes and conflicts" in `docs/firestore-schema.md` lists, for each write a user can make, whether it is queued or needs a connection, what happens when two people change the same data, and what the user sees. A change to a write updates its row.

## Robustness and security

- Validate every input in the ViewModel (trim, refuse empty values, cap lengths, check dates and ranges) and show the reason next to the field.
- Handle every repository failure in a way that fits it: an error state, with a retry where one can succeed, or a recovery of its own, such as the automatic retries of `MapViewModel`. Never swallow an exception silently, always rethrow a `CancellationException`, and no `!!` without a comment.
- Disable a button while its action runs, to prevent double submits.
- `firestore.rules` gives each role the least access it needs. A risk the rules cannot close goes into "Known gaps" of `docs/firestore-schema.md`.
- Never commit secrets, and never log personal data or locations.

## User experience

- Use the theme's colors (see "Colors") rather than hardcoded ones, and reuse `ui/components` before writing a new one.
- Every action shows its loading, success or error, and an empty state says what to do next.
- Strings come from resources (see "Strings"), a meaningful icon has a `contentDescription` while a decorative one has `contentDescription = null`, and touch targets are at least 48 dp.

## Loading and errors

- A short wait whose progress is unknown, such as a screen, a sheet, a card or a button loading, shows `ShifterLoadingIndicator` (`ui/components`), never a `CircularProgressIndicator` of its own: 48 dp for a screen, a sheet or a card, `ShifterLoadingIndicatorDefaults.SmallSize` (24 dp) inside a button or for a part of a screen that shows other content around it. `FormPrimaryButton` already shows it while `isLoading`.
- Two rings stay as they are: a determinate one that shows a known progress, such as the setup progress of the Overview, and the pull to refresh of `RefreshableList`.
- An operation that can take longer, such as an action running on a list, shows a `LinearProgressIndicator`, determinate when its progress is known.
- Every indicator has a content description: `ShifterLoadingIndicator` says "Loading" unless given a clearer one, and none only when the text next to it or its button already says what runs.
- One indicator per operation: a screen never shows two for the same wait, and a reload keeps what is already shown rather than replacing it with a spinner.
- An action or a submit that fails for a network or server reason keeps the content and what the user typed, and is said in the Snackbar of the screen's `Scaffold`, never in a Toast or in a text under the form: one at a time, one action at most (Retry, when trying again can help), no icon. The ViewModel keeps it in its UI state as an `ActionFailure`, a new one for each failure, with what Retry needs, until `FailureSnackbar` (`ui/components`) reports it shown, e.g. through `onErrorShown()`; a failure the screen learns from a one-off event is said with `SnackbarHostState.showFailure`. An error that blocks the user or asks for a decision is a dialog instead.
- Validate fields on the first submit that checks them (such as a step's Next) and on every edit after that. Show a text field error in the field with an error icon, and use `semantics { error(...) }` on custom fields so assistive technology announces the message with the input. Put errors for other controls below the control with `FormError`. On a rejected submit, reveal and focus the first invalid field.
- A change shown before the server answered goes back to the previous state when the server refuses it.
- A load that fails shows `ErrorMessage` (`ui/components`) in place of what could not be loaded: the whole screen's content, or only the part that failed, while the bars and the rest of the screen stay usable. The loading indicator stays until the error replaces it.
- `ErrorMessage` offers Retry only where trying again can help: none for an event that no longer exists or a permission refused. Its error color keeps it apart from an empty list, and its message says what happened and how to recover, without blaming the user. The label is the shared `R.string.retry`, the only "Retry" string of the app.

## Code quality

- Keep functions short, under the cognitive complexity limit Sonar applies to them (`kotlin:S3776`). Fix Sonar issues instead of suppressing them; a real false positive follows the policy of #744 (see "Definition of done").
- Reuse an existing helper, component or repository method before writing one. No dead code, debug logs or `TODO` without an issue number.
- KDoc every public class and every non-obvious function: what it does and why.
- New `@Preview` composables go in a `*Previews.kt` file (e.g. `NowCardContainerPreviews.kt`), which Sonar leaves out of the coverage.

## Definition of done

- The feature works and matches its acceptance criteria and user story requirements.
- **All new code comes with tests:**
  - Unit tests for ViewModels and logic helpers (`test/`), including edge cases and failures (repository error, offline). Never test a fake on its own: what the code relies on in a fake is tested through the ViewModels that use it, and a fake has no test file (#347).
  - Compose UI tests for screens and navigation flows (`androidTest/`), using their `TestTags`.
  - Instrumented repository tests running against Firebase/Firestore emulators, including what the security rules allow and refuse. They create and sign in their accounts with `createTestAccount` and `signIn`, and check a refusal with `assertDenied`, from `androidTest/.../firebase/TestAccounts.kt`, instead of their own copy (#311).
  - End-to-end tests (`androidTest/e2e/`): at least one per epic. A PR that completes a main flow extends or adds one.
  - A test checks what a class does through its public API, without widening it. Only when a test really needs direct access is it given `internal` rather than public, and never `internal` instead of `private` just for a test (#645).
  - No `Thread.sleep`: use `MainDispatcherRule`, test dispatchers and `waitUntil`.
- Before you submit: `./gradlew ktfmtCheck` passes (formatting), and the unit tests covering what you changed are green locally. The full `./gradlew check` (all unit tests + lint) is the CI's job — run it yourself only when you want it (see "Build and test").
- The SonarCloud quality gate passes before the merge (#744). On new code: no new issue of any severity (e.g. a function over the complexity limit, `kotlin:S3776`, or an unused parameter), 95% of the lines covered at least, 3% of the lines duplicated at most, and every security hotspot reviewed. A real false positive is marked *Accepted* in Sonar, with the reason in the PR.
- The instrumented tests (`androidTest/`, e.g. the Firestore repository ones) pass. The CI runs them all against the Firebase emulators, so you do not have to run the suite locally; run the class you are writing when you want a faster loop than the CI.
- The CI is green on the version that is merged: it is the gate, and it covers the full unit, instrumented and end-to-end suites, the coverage and the Sonar analysis.
- A PR that adds or changes a screen, or its test tags, updates its frames in the [Figma](https://www.figma.com/design/mO0rO29TWFRdEhGfm0NPDT/Shifter-Design) (Wireframe/Mockup and its Testing boards) before it is merged. If review changes alter the UI or its test tags again, the Figma is updated again before the merge.

## How to work

- Make one **bounded, reviewable** change per PR. If it sprawls across unrelated files, split it.
- New to the project? Start with [Your first contribution](README.md#your-first-contribution) in the README: what works without access, how to ask for it, and a first PR from the issue to the merge.
- When the issue touches offline writes, the GPS check-in, the live location, the schedule proposal, a deletion or the notifications, read its section of the wiki's [Hard parts](https://github.com/Shifter-Swent/shifter/wiki/Hard-parts) page first: it says what makes it hard and where the details are.
- Before planning an issue, read the [Architecture](https://github.com/Shifter-Swent/shifter/wiki/Architecture) page of the wiki: its tables list the repositories each feature's ViewModel uses, including what the current sprint plans. Follow it; if your plan adds or drops a dependency it shows, say so in the issue or the PR instead of diverging silently.
- Once a PR is merged that delivers a planned item, adds a feature nobody planned, or wires a screen in `ShifterNavHost.kt`, update the tables of the Architecture page, and redraw the diagram or ask a teammate to. Then link the wiki commit in a comment on the PR.
- Write the tests with the code. Read the failing tests carefully and iterate until the tests covering your change pass; never weaken a test to make it pass.
- Before opening the PR, review your own diff with `.github/skills/SKILL.md`. It is a skill you load on request: nothing discovers it on its own, so invoke it by name. The whole workflow it sits in is on the wiki's [AI-assisted development](https://github.com/Shifter-Swent/shifter/wiki/AI-assisted-development) page.
- In the "Design choices" of the PR, explain how the change fits the architecture, so the human author can explain every line.
- Stage only the files you changed; never `git add .` or `git add -A` (it can pull in local config like `local.properties`).
- Commit, branch and open PRs as described in "Commits, branches and PRs" below.
- **Acknowledge your contributors** at the top of the file: credit the AI that wrote it with a `Co-authored-by` line. 

## Commits, branches and PRs

Agreed by the team in #334.

- **Commits**: `<type>: <Subject>`, where the type is `feat`, `fix`, `refactor`, `test`, `style`, `docs` or `chore`, and the subject is imperative, capitalized, at most 50 characters including the type (e.g. `fix: Show Shifter as the name of the app`).
  - When the subject is not enough, add a body wrapped at 72 characters, in two paragraphs starting with `What:` and `Why:`.
  - One kind of change per commit: a refactor and a feature go in separate commits.
  - End with a `Co-Authored-By:` trailer when an AI wrote part of the commit.
- **Branches**: `<type>/<issue>-<slug>`, in lowercase with hyphens, where the type is the one of the main change: `feature`, `fix`, `refactor`, `test`, `style`, `docs` or `chore` (e.g. `fix/325-app-name`).
  - Always branch from `main`, and update with `git rebase origin/main`, never by merging `main`. Then push with `git push --force-with-lease`, and never rebase a branch someone else is pushing to without telling them.
  - A PR that depends on another one waits for it to be merged, then branches from the updated `main`.
- **Pull requests**: titled like their main commit, and filled from `.github/pull_request_template.md`.
  - The Definition of Done copies the acceptance criteria of the issue, plus the items of "Definition of done" above. Only check what was actually verified; an unchecked box points to Out of scope or Known limitations.
  - Screenshots or a short video for every UI change.
  - Just before `Closes #N`, an `## Acknowledgement` section says which AI (name and model) did what in the PR, e.g. "Claude (Opus 5) wrote the fix and its tests and drafted this description, all under review. It is credited with a `Co-Authored-By:` trailer on the commits." Write "None." when no AI was used. The M3 grading requires every use of AI to be stated in the PR.
  - End with `Closes #N`, or `Part of #N` when the issue is only partly done.
- **Reviews**: every PR has an assigned reviewer. Before assigning someone, look both at the reviews they already have waiting and at the ones they have already done this sprint, so the load is spread. Aim to answer within 24 hours, without trading the quality of the review for the speed of it. Agreed in the Sprint 8 retrospective.
- **Merging**: "Create a merge commit" only, once the branch is rebased on `main` and the CI is green; the branch is deleted after the merge.
- **Issues**: titled in the imperative, and filled from the templates of `.github/ISSUE_TEMPLATE/` (task, bug, user story, and access request for the Maps key and a SHA-1), with their project fields.

## Naming

- Follow the [Naming conventions](https://github.com/Shifter-Swent/shifter/wiki/Naming-conventions) of the wiki.
- Test functions are named `method_behavior`, or `method_condition_expected` when a condition matters (e.g. `addMission_withValidForm_createsTheMission`). For a screen or a flow, the first part names the action or the situation (e.g. `submit_withEmptyTitle_showsTheError`, `loading_showsTheSpinner`).

## Strings

- Put the strings of a feature in `res/values/strings_<feature>.xml` (e.g. `strings_mission.xml`), in the file of the feature that owns them; create it if needed.
- Keep `strings.xml` for the strings shared by several features (e.g. `app_name`, `content_description_back`).
- A string reused by a step of the same flow stays in the file of the feature that owns it (e.g. `create_event_title`, also used by the team setup of the event creation); move it to `strings.xml` only when unrelated features use it.

## Colors

- Read every color from the theme: `MaterialTheme.colorScheme.x` for Material's roles, `MaterialTheme.shifterColors.x` for ours (`ui/theme/ShifterColors.kt`), so it follows the dark and light themes. Never a hard-coded `Color(0x…)` or `Color.White` in a screen.
- A new color is added to `ShifterColors` with a value for each theme, under the name of its variable in the Figma's "Shifter colors" collection.
- Only what never follows the theme stays a constant: the QR code (`shifter_qrDark` / `shifter_qrLight`), what is drawn over the camera (the viewfinder, its scrim and its hint, in `ui/scan/ScanViewfinder.kt`), which keeps the dark colors, and the people's dots on the map (`ui/map/PersonDot.kt`), drawn in the dark theme's colors as in the Figma.

## Package names

The source directory and the package declaration deliberately differ. Both are already correct everywhere; keep them that way.

- Files live under `app/src/main/java/com/android/shifter/…` (and the matching `test/` and `androidTest/` trees). Put a new file in that tree, never in a new source root.
- The `package` declaration at the top of each file, and every `import`, use `com.swent.shifter.…` — the module's `namespace` and `applicationId` in `app/build.gradle.kts`. So a file in `.../com/android/shifter/ui/mission/` declares `package com.swent.shifter.ui.mission`.
- Do not rename a package or move files between the two, and do not "fix" this mismatch: it is intentional.
