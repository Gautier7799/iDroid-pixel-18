#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later

# Builds the guest audio driver (guest/audio: a CoreAudio server plug-in, arm64e) into
# build/guest-audio/iDroidAudio.driver (iOS SDK) and build/guest-audio-mac/iDroidAudio.driver
# (macOS SDK, Contents/MacOS bundle layout), as they go into the root's /Library/Audio/Plug-Ins/HAL.
set -e
cd "$(dirname "$0")/.."
O=build/guest-audio/iDroidAudio.driver
rm -rf "$O" && mkdir -p "$O"

# The driver's own header. CoreAudio.framework in the iOS SDK carries the HAL's client headers
# (AudioHardware.h and what a client asks a device for), not AudioServerPlugIn.h, which is the
# driver's side of the same interface; the macOS SDK of the same Xcode carries it. The interface
# is one C ABI whichever side declares it (the guest's audiomxd loads this bundle through it), so
# the macOS headers are put on the include path for this translation unit when the iOS SDK has
# none. -framework CoreAudio still links the iOS SDK's, and the deployment target stays iOS's: the
# guest runs the firmware's CoreAudio, which has the plug-in host.
SDK=$(xcrun --sdk iphoneos --show-sdk-path)
MACSDK=$(xcrun --sdk macosx --show-sdk-path)
echo "iOS SDK $(xcrun --sdk iphoneos --show-sdk-version) at $SDK"
for f in "$SDK" "$MACSDK"; do
  d="$f/System/Library/Frameworks/CoreAudio.framework/Headers"
  echo "CoreAudio headers in $d:"
  ls "$d" 2>/dev/null | sed 's/^/  /' || echo "  (none)"
done
INCLUDES=
if [ ! -f "$SDK/System/Library/Frameworks/CoreAudio.framework/Headers/AudioServerPlugIn.h" ]; then
  INC=build/guest-audio/include
  mkdir -p "$INC"
  ln -sfn "$MACSDK/System/Library/Frameworks/CoreAudio.framework/Headers" "$INC/CoreAudio"
  INCLUDES="-isystem $INC"
  echo "AudioServerPlugIn.h is not in the iOS SDK: the macOS SDK's CoreAudio headers are used"
fi

xcrun -sdk iphoneos clang -arch arm64e -miphoneos-version-min=27.0 -O1 -g -Wall -Wno-unused-parameter -bundle \
  $INCLUDES -framework CoreFoundation -framework CoreAudio -lobjc guest/audio/idroid_audio.c -o "$O/iDroidAudio"
rm -rf "$O/iDroidAudio.dSYM"
# dyld loads nothing unsigned; any signature does (ad hoc, in the binary).
codesign -f -s - "$O/iDroidAudio" 2>/dev/null
cp guest/audio/Info.plist "$O/Info.plist"
ls -l "$O"

M=build/guest-audio-mac/iDroidAudio.driver
rm -rf "$M" && mkdir -p "$M/Contents/MacOS"
xcrun -sdk macosx clang -arch arm64e -mmacosx-version-min=15.0 -O1 -g -Wall -Wno-unused-parameter -bundle \
  -framework CoreFoundation -framework CoreAudio guest/audio/idroid_audio.c -o "$M/Contents/MacOS/iDroidAudio"
rm -rf "$M/Contents/MacOS/iDroidAudio.dSYM"
codesign -f -s - "$M/Contents/MacOS/iDroidAudio" 2>/dev/null
cp guest/audio/Info-mac.plist "$M/Contents/Info.plist"
ls -l "$M/Contents/MacOS"
