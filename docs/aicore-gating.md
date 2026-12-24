# Gemini Nano on the phone: what has to be measured before it goes in

The model runs in AICore (`com.google.android.aicore`), not in this app, and it cannot be
evicted from there by us. So "free the model" is not a lever we have; the only questions worth
answering are what a request costs, whether the memory is given back, and whether the phone
still behaves like a phone.

`scripts/measure-aicore-memory.sh` takes the readings through adb, and its `report` refuses the
feature on the numbers. Nothing here is decided by a promise:

| Requirement | Where it is checked |
|---|---|
| Baseline of app and system before anything runs | `start`, taken with the app open and no request made |
| Model load, request, and after the session | `sample load`, `sample request` (once per prompt), `sample after` |
| No load at app start, request only on demand | the first row is `start` with AICore at 0 kB: a model loaded at launch shows up there |
| Sessions and resources released after use | `after` against `start`: more than `MAX_GROWTH_MB` (64) kept fails the report |
| Memory pressure and OOM | `MemAvailable` in every row; an OOM during the run leaves the app dead and the next row at 0 kB |
| No AI while a call is up or the phone is under pressure | the caller must not sample `request` while `TelephonyManager` reports a call; the report has no request rows then, and fails on "no request was sampled" |
| Several requests in a row do not accumulate | `report` fails when the growth across requests is over 8 MB |
| High use means no merge | `report` prints `PASS` only under all three limits, and exits non-zero otherwise |

    scripts/measure-aicore-memory.sh start
    scripts/measure-aicore-memory.sh sample load
    for i in 1 2 3 4 5; do scripts/measure-aicore-memory.sh sample request; done
    scripts/measure-aicore-memory.sh sample after
    scripts/measure-aicore-memory.sh report

`tests/host/test_aicore_memory.py` runs the script against a stand-in adb and proves the
verdict: a request that is given back passes, requests that accumulate fail, a session that is
not released fails, a run with no request fails, and an app over its cap fails.

Until a phone is attached and `report` prints PASS, no AICore code is added to the app.
