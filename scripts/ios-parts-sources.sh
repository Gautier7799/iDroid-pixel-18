#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# The sources the Mac's parts are built from: path, mode and content of every file the ios job
# compiles, as git lists them for one commit. Two commits with the same digest build the same
# parts, so an archive of one is an archive of the other; anything else is another archive.
#
# guest/sms is left out: no script of the ios job compiles it. gpu/sources.lock and gpu/patches
# are in, because they decide what the Metal bundles are made of.
set -eu
commit="${1:?a commit to list}"
git ls-tree -r "$commit" -- guest \
  .github/actions/ios-parts/action.yml site/idroid-logo.svg \
  scripts/build-camera.sh scripts/build-airplay.sh scripts/build-audio.sh scripts/build-gamepad.sh \
  scripts/build-installer.sh scripts/build-dns.sh scripts/build-location.sh \
  scripts/build-telephony.sh scripts/build-cellular.sh scripts/test-ftvc.sh \
  tests/host/FtvcEncoderTest.m tests/host/ftvctimingtest.c \
  scripts/build-gpu.sh gpu/env.sh gpu/sources.lock gpu/patches/reims-vgpu gpu/bundle \
  | awk -F'\t' '$2 !~ /^guest\/sms\//' \
  | sha256sum | cut -d' ' -f1
