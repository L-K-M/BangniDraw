#!/usr/bin/env bash
# Build the 帮你Draw iOS app: the Kotlin framework (:ios), the Xcode project
# (ios/app/project.yml) and the .app around them.
#
# The name and version come from the Android app, so a release bumps both. The
# last line printed is the path of the finished .app.
#
#   scripts/build-ios.sh simulator              # debug, unsigned, for a simulator
#   scripts/build-ios.sh device                 # release, signed, for an iPhone
#   scripts/build-ios.sh device --unsigned      # what CI builds
#   scripts/build-ios.sh simulator --release
#
# A signed build needs DEVELOPMENT_TEAM. IOS_DEVICE limits it to one device's
# identifier; DERIVED_DATA (default: ios/build/xcode) holds Xcode's output.
#
# Usage: scripts/build-ios.sh device|simulator [--debug|--release] [--unsigned]
# Requirements: macOS with Xcode, xcodegen, JDK 17+, python3, and the Android
#   SDK, which Gradle needs to configure the other modules.

set -euo pipefail

SELF="$(cd "$(dirname "$0")" && pwd)/$(basename "$0")"
cd "$(dirname "$SELF")/.."

usage() { awk 'NR==1 && /^#!/ {next} /^#/ {sub(/^# ?/,""); print; next} {exit}' "$SELF"; }

PLATFORM=""
CONFIGURATION=""
SIGNED=1
for arg in "$@"; do
  case "$arg" in
    device|simulator) PLATFORM="$arg" ;;
    --debug) CONFIGURATION=Debug ;;
    --release) CONFIGURATION=Release ;;
    --unsigned) SIGNED=0 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "!! unknown argument: $arg" >&2; usage >&2; exit 2 ;;
  esac
done
[ -n "$PLATFORM" ] || { usage >&2; exit 2; }
command -v xcodegen >/dev/null || { echo "!! xcodegen is missing (brew install xcodegen)" >&2; exit 1; }

if [ "$PLATFORM" = device ]; then
  : "${CONFIGURATION:=Release}"
  TARGET=IosArm64
  SDK=iphoneos
  DESTINATION="generic/platform=iOS"
  [ -z "${IOS_DEVICE:-}" ] || DESTINATION="platform=iOS,id=$IOS_DEVICE"
else
  : "${CONFIGURATION:=Debug}"
  TARGET=IosSimulatorArm64
  SDK=iphonesimulator
  DESTINATION="generic/platform=iOS Simulator"
  SIGNED=0
fi

SIGNING=(CODE_SIGNING_ALLOWED=NO)
if [ "$SIGNED" -eq 1 ]; then
  [ -n "${DEVELOPMENT_TEAM:-}" ] || { echo "!! a signed build needs DEVELOPMENT_TEAM" >&2; exit 1; }
  SIGNING=(
    -allowProvisioningUpdates -allowProvisioningDeviceRegistration
    "DEVELOPMENT_TEAM=$DEVELOPMENT_TEAM" CODE_SIGN_STYLE=Automatic
    "CODE_SIGN_IDENTITY=Apple Development"
  )
elif [ "$PLATFORM" = simulator ]; then
  # Ad hoc: the simulator refuses an app with no signature at all.
  SIGNING=(CODE_SIGN_IDENTITY=- DEVELOPMENT_TEAM=)
fi

read_one() {
  local value
  value="$(sed -nE "$1" "$2" | head -1)"
  [ -n "$value" ] || { echo "!! $3 not found in $2" >&2; exit 1; }
  printf '%s' "$value"
}
NAME="$(read_one 's/.*<string name="app_name"[^>]*>([^<]+)<.*/\1/p' app/src/main/res/values/strings.xml app_name)"
VERSION="$(read_one 's/^ *versionName *= *"([^"-]+).*/\1/p' app/build.gradle.kts versionName)"
BUILD="$(read_one 's/^ *versionCode *= *([0-9]+).*/\1/p' app/build.gradle.kts versionCode)"
DERIVED_DATA="${DERIVED_DATA:-$PWD/ios/build/xcode}"

echo "==> $NAME $VERSION ($BUILD), $CONFIGURATION for the $PLATFORM"
echo "-- Kotlin framework"
# Kotlin/Native optimizes the whole program at once, inside the Gradle JVM;
# gradle.properties' heap is too small for that.
./gradlew -Dorg.gradle.jvmargs="-Xmx6g -Dfile.encoding=UTF-8" \
  ":ios:link${CONFIGURATION}Framework$TARGET" :ios:renderThirdPartyNotices --console=plain -q

KIT="$PWD/ios/build/bin/$(printf '%s' "${TARGET:0:1}" | tr 'I' 'i')${TARGET:1}/$(printf '%s' "$CONFIGURATION" | tr 'DR' 'dr')Framework"
[ -d "$KIT/BangniKit.framework" ] || { echo "!! no framework in $KIT" >&2; exit 1; }

echo "-- Xcode"
xcodegen generate --quiet --spec ios/app/project.yml
# A login-wide xcconfig could redirect the signing team; this build says its own.
env -u XCODE_XCCONFIG_FILE xcodebuild -quiet \
  -project ios/app/BangniDraw.xcodeproj -scheme BangniDraw \
  -configuration "$CONFIGURATION" -destination "$DESTINATION" -derivedDataPath "$DERIVED_DATA" \
  "BANGNI_KIT_DIR=$KIT" "BANGNI_DISPLAY_NAME=$NAME" \
  "MARKETING_VERSION=$VERSION" "CURRENT_PROJECT_VERSION=$BUILD" \
  "${SIGNING[@]}" build >&2

APP="$DERIVED_DATA/Build/Products/$CONFIGURATION-$SDK/BangniDraw.app"
[ -d "$APP" ] || { echo "!! xcodebuild left no app at $APP" >&2; exit 1; }
echo "$APP"
