<div align="center">

<img src="media-sources/icon.png" alt="帮你Draw" width="200">

# 帮你Draw

**Helps you draw.** A simple, fast sketching and painting app for Android
phones and tablets, made for the S Pen.

[![CI](https://github.com/L-K-M/BangniDraw/actions/workflows/ci.yml/badge.svg)](https://github.com/L-K-M/BangniDraw/actions/workflows/ci.yml)

Latest release: v<!-- version -->1.4.2<!-- /version --> · [Download](https://github.com/L-K-M/BangniDraw/releases/latest)

</div>

帮你Draw (Bāngnǐ Draw) is a layered raster drawing app that gets out of the
way: tap **+** and you are drawing, with pencils, pens, brushes that mix
color like real paint, erasers on the other end of the pen, smudge, fill,
layers, two-finger zoom-and-rotate, undo that survives closing the app, and
every painting kept up to date in your gallery. It runs from a phone (quick
sketches) to a large Samsung tablet (real paintings) and reshapes its UI
between them.

> [!IMPORTANT]
> **LLM disclosure:** this app is developed almost entirely by LLM agents,
> including its reviews. See [AGENTS.md](AGENTS.md) for the operational
> conventions and [PLAN.md](PLAN.md) for the design.

> [!NOTE]
> **Status:** v1. Automated gates pass; real-device acceptance remains
> unverified.

## Building

```sh
./gradlew assembleDebug        # or: scripts/build.sh --debug
scripts/build.sh --install     # desktop .app -> /Applications (macOS)
scripts/install.sh             # build + install + launch the APK on a device
```

Requirements: JDK 17, Android SDK (set `sdk.dir` in `local.properties` —
see `local.properties.example`). Both build types are signed with the
checked-in debug keystore so any clone produces installable,
upgrade-compatible APKs (a deliberate sideload-only decision — see
`docs/decisions/0005-zero-secret-signing.md`).

Paintings and undo history stay in app storage. Uninstalling removes them;
gallery copies remain.

## Releasing

`scripts/release.sh X.Y.Z --push` — never hand-edit `versionCode`, never
create a `v*` tag by hand. CI publishes the APK to GitHub Releases.

## iPhone and iPad

The same repo builds an iOS app from the Android sources
([`ios/README.md`](ios/README.md)):

```sh
scripts/build-ios.sh simulator
DEVELOPMENT_TEAM=XXXXXXXXXX scripts/build-ios.sh device   # signed
```

There is no download: Mixbox's non-commercial license rules out the App Store,
so you build and sign it yourself. Copies of your paintings go to the app's
folder in Files. Deleting the app deletes them too, unlike Android's gallery
copies.

## Desktop (macOS, Linux)

The same repo builds a desktop app (`DESKTOP.md` is the design study):

```sh
./gradlew :desktop:run              # needs a display
./gradlew :desktop:test
```

[Releases](https://github.com/L-K-M/BangniDraw/releases) have a `.deb` for
Ubuntu and Debian, an `.rpm` for Fedora and openSUSE, a Flatpak and a macOS DMG:

```sh
sudo apt install ./bangnidraw-desktop-v<version>-linux-amd64.deb
sudo dnf install ./bangnidraw-<version>-1.x86_64.rpm                          # Fedora
sudo zypper install --allow-unsigned-rpm ./bangnidraw-<version>-1.x86_64.rpm  # openSUSE
flatpak install ./bangnidraw-linux-amd64.flatpak
```

Linux uses the system GLES (Mesa or the vendor driver's `libEGL`/
`libGLESv2`); nothing extra to install. macOS has no native GLES — normal
Gradle run and packaging tasks fetch the pinned Electron distribution,
verify it, and bundle its ANGLE Metal libraries and license files. The source
tree contains no native binaries; source and license provenance is recorded
in [`third-party/angle/`](third-party/angle/README.md).

The GitHub DMG is an unsigned developer preview. On first launch,
Control-click the app and choose **Open**. Production distribution still
requires Developer ID signing and notarization (DESKTOP.md Phase 4).

For ANGLE development, an explicit directory overrides the automatically
staged runtime:

```sh
JAVA_TOOL_OPTIONS=-Dbangnidraw.angle.dir=/absolute/path/to/angle \
  ./gradlew :desktop:run
```

Startup logs the GL version and renderer. Missing ANGLE or ES 3.0 opens an
instruction window; it no longer leaves a menu-only process.

The desktop shell is v1-minimal: canvas, brush picker, color, undo/redo,
Save PNG (to `~/Pictures/BangniDraw`), mouse input with synthetic
pressure. Pens with real pressure are Phase 3 (per-OS native input shims,
see DESKTOP.md). The app and native About menu use the canonical 帮你Draw
name and project icon. **Mixbox attribution carries over**: pigment mixing
is Mixbox © Secret Weapons, CC BY-NC 4.0 — non-commercial; the About button
states this when included, and `-Pbangnidraw.mixbox=false` strips it.

## License

帮你Draw's own code is released under the [Unlicense](LICENSE). The builds
bundle third-party code that keeps its own licenses: the Android app bundles
AndroidX, Jetpack Compose, Hilt and Kotlin libraries; the desktop packages
bundle an OpenJDK runtime (GPL-2.0 with the Classpath Exception), Compose
Multiplatform with Skiko and Skia, LWJGL with GLFW, Kotlin libraries and, on
macOS, ANGLE from Electron. Their notices ship inside each artifact:

- Android: About and licenses > Open-source licenses
- Linux packages: `/opt/bangnidraw/lib/app/resources/Third-Party-Notices.txt`
  (Flatpak: `/app/lib/app/resources/`), with the package's copyright file
  in `/opt/bangnidraw/share/doc/copyright`
- macOS: `帮你Draw.app/Contents/app/resources/Third-Party-Notices.txt`, next
  to ANGLE's `LICENSES.chromium.html` and Electron's `Electron-LICENSE.txt`

The desktop notices name the exact OpenJDK build and the URL of its source;
the runtime's own license texts are in its `legal/` directory.

Natural color mixing is [Mixbox](https://github.com/scrtwpns/mixbox)
© 2022 Secret Weapons, licensed **CC BY-NC 4.0 — non-commercial use only**
(`third-party/mixbox/`). Because Mixbox ships inside the app, 帮你Draw as
distributed is non-commercial; the reasoning and the way out are recorded in
`docs/decisions/0003-mixbox-non-commercial.md`. Build without it with
`-Pbangnidraw.mixbox=false`.

The Unlicense covers 帮你Draw's own code only. `third-party/mixbox/LICENSE`
is Mixbox's license text, not this project's, and the Mixbox shader files in
`engine-gl/src/mixbox/assets/mixbox/` keep that license.
