#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
#
# What the app and the guest cost in RAM and zRAM, from a phone connected to adb. Run it before
# and after a change and compare the two files: the guest is a separate process, so its cost
# shows up under Pixdroid's name as well as in the system's totals.
#
#   scripts/memory-report.sh before
#   ...use the phone...
#   scripts/memory-report.sh after
#   diff -u /tmp/pixdroid-memory-before /tmp/pixdroid-memory-after
#
# It only reads: nothing is trimmed, stopped or restarted. To see the trim path without waiting
# for the system to ask, run `adb shell am send-trim-memory dev.gautier7799.pixdroid RUNNING_LOW`
# and then this script again: the session must stay up.

PKG=${PKG:-dev.gautier7799.pixdroid}
LABEL=${1:-snapshot}
OUT=/tmp/pixdroid-memory-$LABEL

adb shell dumpsys meminfo "$PKG" > "$OUT" 2>&1 || {
    echo "no device: connect the phone with adb and allow debugging" >&2
    exit 1
}
{
    echo "== meminfo"
    adb shell cat /proc/meminfo | grep -E 'MemTotal|MemFree|MemAvailable|SwapTotal|SwapFree'
    echo "== zram"
    adb shell cat /sys/block/zram0/mm_stat 2>/dev/null || echo "no zram0"
    echo "== process"
    adb shell dumpsys activity processes | grep -A2 "$PKG" | grep -E 'oom|adj|ProcessRecord' | head -8
} >> "$OUT" 2>&1
echo "$OUT"
grep -E 'TOTAL PSS|TOTAL RSS|MemAvailable|SwapFree' "$OUT" | head -6
