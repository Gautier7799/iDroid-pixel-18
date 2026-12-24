#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later

# What Gemini Nano costs the phone, measured before it is allowed into the app.
#
# The model lives in AICore and cannot be evicted by us, so the honest question is what a
# request costs and whether it is given back. One row per call: the app's PSS, AICore's PSS
# and the phone's MemAvailable. The report refuses the feature when the rows grow.
#
#   scripts/measure-aicore-memory.sh start          # before the app has asked anything
#   scripts/measure-aicore-memory.sh sample load    # while the model loads
#   scripts/measure-aicore-memory.sh sample request # after each prompt, run it N times
#   scripts/measure-aicore-memory.sh sample after   # once the session is closed
#   scripts/measure-aicore-memory.sh report         # PASS or FAIL, with the numbers
set -eu
cd "$(dirname "$0")/.."

PKG=${PKG:-dev.gautier7799.pixdroid}
AICORE=${AICORE:-com.google.android.aicore}
OUT=${OUT:-build/aicore-memory.csv}
MAX_GROWTH_MB=${MAX_GROWTH_MB:-64}
MAX_APP_MB=${MAX_APP_MB:-200}

pss() {  # PSS of a package in kB, 0 when it is not running
  adb shell dumpsys meminfo "$1" 2>/dev/null \
    | awk '/TOTAL PSS:/ {print $3; found=1; exit} /^ *TOTAL/ {print $2; found=1; exit} END {if (!found) print 0}'
}

available() {  # MemAvailable in kB
  adb shell cat /proc/meminfo 2>/dev/null | awk '/^MemAvailable:/ {print $2; exit}'
}

row() {
  printf '%s,%s,%s,%s,%s\n' "$(date +%s)" "$1" "$(pss "$PKG")" "$(pss "$AICORE")" "$(available)"
}

case ${1:-} in
start)
  mkdir -p "$(dirname "$OUT")"
  echo "time,stage,app_kb,aicore_kb,mem_available_kb" > "$OUT"
  row start >> "$OUT"
  echo "start: $(tail -1 "$OUT")"
  ;;
sample)
  stage=${2:?load|request|after}
  row "$stage" >> "$OUT"
  echo "$stage: $(tail -1 "$OUT")"
  ;;
report)
  awk -F, -v growth="$MAX_GROWTH_MB" -v cap="$MAX_APP_MB" '
    NR == 1 { next }
    $2 == "start"   { start = $3 + $4 }
    $2 == "load"    { load = $3 + $4 }
    $2 == "request" { n++; last = $3 + $4; if (n == 1) first = last; if ($3 > app_max) app_max = $3 }
    $2 == "after"   { after = $3 + $4 }
    END {
      if (n == 0) { print "FAIL: no request was sampled"; exit 1 }
      total = after - start
      slope = last - first
      printf "requests=%d start=%.1fMB load=%.1fMB after=%dth=%.1fMB\n", n, start/1024, load/1024, n, after/1024
      printf "kept after the session=%.1fMB, growth across requests=%.1fMB, app peak=%.1fMB\n",
             total/1024, slope/1024, app_max/1024
      if (app_max > cap * 1024) { printf "FAIL: the app peaked at %.1fMB, above %sMB\n", app_max/1024, cap; exit 1 }
      if (total > growth * 1024) { printf "FAIL: %.1fMB kept after the session, above %sMB\n", total/1024, growth; exit 1 }
      if (slope > 8 * 1024)      { printf "FAIL: %.1fMB growth over %d requests: it accumulates\n", slope/1024, n; exit 1 }
      print "PASS"
    }' "$OUT"
  ;;
*)
  echo "usage: $0 start | sample load|request|after | report" >&2
  exit 2
  ;;
esac
