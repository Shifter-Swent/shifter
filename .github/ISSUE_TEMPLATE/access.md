---
name: Access request
about: Ask for the Maps key and for your SHA-1 to be registered, or for the shared debug keystore, to run the app on the team's Firebase project.
title: "Give access to the Firebase project and the Maps key"
type: Task
---

<!-- Everything else works without access: the unit tests, and the instrumented and end-to-end
     tests on the emulators. See "Your first contribution" in the README.
     Never paste a key or a password here: the key is sent to you in private.

     What happens next: add this issue to the Scrum board, in the Sprint Backlog, and say so at the
     next stand-up. A teammate with access to the Firebase project assigns themself, does what is
     checked below, and closes the issue once "Done when" holds. -->

## Who

<!-- Your GitHub handle. -->

## What I need

- [ ] My debug key's SHA-1 registered in the Firebase project, for Google Sign-In.
- [ ] Or instead: the team's shared debug keystore, whose SHA-1 is already registered, sent to me
      in private, to put at `~/.android/debug.keystore`.
- [ ] The Maps key (`MAPS_API_KEY` in `local.properties`), sent to me in private.

## My SHA-1

<!-- From `./gradlew signingReport`, variant `debug`, line `SHA1`. A SHA-1 is not a secret.
     Leave it empty if you asked for the shared keystore. -->

```
SHA1: 
```

## Done when

- [ ] Google Sign-In works on my phone or emulator with the debug build.
- [ ] The map shows its tiles.
