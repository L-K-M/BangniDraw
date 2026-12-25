# 0006 — The iOS app compiles the Android app's own sources

- **Status:** accepted
- **Date:** 2026-12-25

> How to build it and where things live: `ios/README.md`.

## Context

The iPhone and iPad app must look and behave like the Android app, and stay
that way. The desktop shell shows what a separate UI costs: it shares the
engine but re-implements the chrome, and every Android change has to be made
twice.

The Android app is Compose over an engine that already runs on desktop GLES
3.0. Compose Multiplatform runs the same Compose code on iOS, and iOS still
ships OpenGL ES 3.0. What does not exist there is the JVM: Kotlin/Native has
no `java.*`, no Hilt and no Android framework.

Alternatives considered:

| Option | Why not |
| --- | --- |
| Rewrite in Swift with Metal | A second engine and a second UI to keep pixel-identical |
| Move the shared code to `commonMain` behind `expect`/`actual` | The right shape in the long run, but it rewrites the imports of nearly every file in the Android app at once, with no change a user would see |
| A Compose shell of its own, like `:desktop` | The UI drifts, which is the one thing this app must not do |

## Decision

`:ios` compiles the Android sources unchanged. `ios/build.gradle.kts` adds
`app/src/main/java` and the `jvmShared` source sets of the engine modules to
its own source set, and leaves out a short list of files that are Android
through and through (the GL surface, `MotionEvent` input, MediaStore, Hilt
modules, pickers). Each of those has a twin under `ios/src/iosMain`.

The `java.*`, `javax.*`, `android.*` and `androidx.*` names that the shared
files import are supplied by small same-named classes in
`ios/src/iosMain/kotlin/compat`. They implement what the shared code calls and
nothing else.

System services a shared screen needs go through one package, `ui/platform`,
which exists once per platform with identical signatures.
`PlatformSeamContractTest` compares the two.

Strings, brushes, shaders, the icon, the version and the licence notices are
read from the Android app at build time. iOS overrides only wording that would
be wrong on an iPhone.

**Permissions.** The app still has none. Photos and files come from the system
pickers, which hand over only what the user picks. The gallery mirror, which
Android writes through MediaStore without a permission, has no equivalent on
iOS: writing to Photos needs one. iOS therefore keeps the copies as PNG files
in the app's folder in Files. `NSPhotoLibraryAddUsageDescription` is present
because the share sheet's own Save Image action crashes an app without it; iOS
asks only when the user taps that action.

**Distribution.** Local development builds signed with a developer team. No
App Store: Mixbox is non-commercial (ADR 0003). No signing secret enters the
repository or CI, which builds unsigned (ADR 0005).

## Consequences

- An Android UI change is an iOS UI change, with no second edit.
- A shared file may only use what the twins provide. A new `java.*` or
  `android.*` call compiles on Android and fails in the iOS build, which runs
  on macOS only. Run `scripts/build-ios.sh simulator` or dispatch the `ios` CI
  job after touching shared code.
- Deleting the iOS app deletes its paintings and the copies in Files, where
  Android's gallery copies survive an uninstall.
- iOS renders text in the system font, so lines can wrap a word earlier or
  later than Android's Roboto.
- Apple deprecated OpenGL ES in iOS 12 and still ships it. Its removal would
  force a Metal backend, or ANGLE as on macOS, behind `engine.gl.platform`.
- Revisit when the `compat` package outgrows the code it saves, which is the
  point to move the shared files to `commonMain`.
