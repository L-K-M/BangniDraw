# The iOS app

帮你Draw for iPhone and iPad, iOS 17 or newer. It is the Android app compiled
for iOS: the same screens, engine, brushes and file format
([ADR 0006](../docs/decisions/0006-ios-from-the-android-sources.md)).

## Build

```sh
scripts/build-ios.sh simulator                         # for a simulator
DEVELOPMENT_TEAM=XXXXXXXXXX scripts/build-ios.sh device # signed, for an iPhone
scripts/build-ios.sh --help
```

The last line printed is the path of the `.app`. Install it with:

```sh
xcrun simctl install booted PATH                       # simulator
xcrun devicectl device install app --device ID PATH    # iPhone
```

Requirements: an Apple silicon Mac with Xcode, `xcodegen`, `python3`, JDK 17
and the Android SDK, which Gradle needs to configure the other modules. A
release build needs about 10 GB of free memory and several minutes: Kotlin
optimizes the whole program at once.

## Layout

| Path | What it is |
| --- | --- |
| `build.gradle.kts` | Which Android sources are compiled and which are replaced |
| `src/iosMain/kotlin/compat` | The `java.*`, `android.*` and `androidx.*` classes the shared files use |
| `src/iosMain/kotlin/ch/lkmc` | iOS versions of the files that are left out: GL surface, touch input, pickers, Files copies |
| `src/iosMain/strings` | Wording that differs from Android, in both languages |
| `src/mixbox` | The Mixbox color mixer, on the table and shader code Android ships |
| `src/iosTest` | Tests of the above, and what the shared suites need to run natively |
| `app` | The Xcode project (`project.yml`, for xcodegen) and the Swift shell |
| `config` | Licence notices for the Kotlin/Native runtime |

Kotlin files that stand in for another file end in `.ios.kt`.

## Test

```sh
./gradlew :ios:iosSimulatorArm64Test
```

This runs the engine's and the document stores' own test suites on a
simulator, on the `java.*` replacements the app uses.

## Differences from Android

- Copies of paintings go to the app's folder in Files, not to Photos, and are
  deleted with the app.
- A double-tap on Apple Pencil takes the place of the S Pen button.
- The edge swipe does not go back: strokes may start at the edge.
- Text uses the system font.
