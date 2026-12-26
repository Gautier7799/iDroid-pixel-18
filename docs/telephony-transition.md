# The telephony path, and the one upstream chose

Two paths exist in this tree. One is ours, from the work that became upstream's rejected
#4457. The other is the merged #4115. They answer different questions and only one of them is
what upstream ships.

## Ours: a daemon that answers CoreTelephony

```
CellStatusMonitor (TelephonyManager, SubscriptionManager)
  -> TelephonyLink (LocalSocket, IDTL_DOMAIN_STATUS)
     -> idroid-telephonyd
        -> ct_xpc_service.m  listens on com.apple.commcenter.coretelephony.xpc (NSXPC)
        -> ct_status_xpc.m   listens on com.apple.commcenter.xpc (libxpc)
```

It answers SpringBoard's own questions, so the status bar, Control Center and Settings that ask
`CoreTelephony` get live values. That means answering a private NSXPC surface of the firmware -
about 1,750 lines of it - and any firmware change can make it answer nothing.

## Upstream #4115: an override of the status bar

```
CellularLink -> ikernel sysctl net.idroid.cellular -> idroid-cellular
  -> STStatusBarOverridesStatusDomainPublisher (entitlement com.apple.systemstatus.publisher.domains)
```

Nothing is answered: the daemon publishes overrides into iOS's own `SystemStatus` domain, an
interface meant to be written. `CellularMapping.java` (45 lines) turns Android's network types
into iOS's numbers; the payload is 132 bytes of two SIMs.

tiann, closing #4457 on 2026-12-23: "the guest side ended up different from both pull requests:
a small daemon publishes iOS's own status bar overrides, so no CoreTelephony service has to be
answered. What this pull request had beyond that, the mobile data state and roaming, is not in
#4115."

## What this tree does now

Nothing from the upstream path is here: no `guest/cellular`, no `kernel/cellular.cpp`, and no
`CellularLink`; `git grep net.idroid.cellular` finds nothing. What is here is our path, now
started from the activity (`MainActivity` starts `TelephonyLink` and `CellStatusMonitor` with
`TelephonyStatusLink`, and stops all three in `onStop`).

So both paths are not yet a choice between two implementations of one thing: ours exists and is
tested only for what can be tested here; upstream's would be new code built on a Mac.

## Moving to the upstream path

Landed from upstream, kernel side and guest side: `kernel/cellular.{h,cpp}` (the 128-byte report,
'IDCL'), the `'IDCL'` record in `kernel/hostlink.cpp`, `net.idroid.cellular` (OID 0x1ff8) in
`kernel/bsd_sysctl.cpp` with `cellular::init()` before the first fork in `kernel/main.cpp`,
`guest/cellular/{idroid-cellular.m,entitlements.plist}`, and `scripts/build-cellular.sh`.
`tests/host/test_cellular_contract.py` holds those five files to one layout.

Still to come, and the reason each waits: `CellularLink` (the app's sender, 226 lines of Java
that cannot be compiled in this container), the `dev.idroid.cellular` launchd job (a job that
names a program the app has not shipped yet is a daemon launchd restarts forever), and the
packaging of `build/guest-cellular/idroid-cellular` into the APK.

The rest of the list is what the whole path needs: `kernel/cellular.{h,cpp}` and its sysctl, `hostlink` framing,
`guest/cellular/{idroid-cellular.m,entitlements.plist}`, `scripts/build-cellular.sh`,
`fwprep`'s launchd job and stamp bump, `CellularLink` beside `CellStatusMonitor`, and the APK
job's part check. Every one of those is built on macOS or in the guest, so none of it can be
verified in this container - it has to land behind a build that runs.

## Removing `ct_xpc_service.m` and `ct_status_xpc.m`

Not before both of these hold:

1. `idroid-telephonyd`'s job no longer lists `com.apple.commcenter.coretelephony.xpc` or
   `com.apple.commcenter.xpc` (`tools/fwprep/launchd.go`, `telephonyJob`), and nothing else in
   the tree names them: `git grep -n 'com\.apple\.commcenter'`.
2. The upstream path has been seen on a phone: the status bar shows the SIM, the carrier, the
   signal and the network type, and Control Center's cellular data button follows Android.

`tests/host/test_telephony_bridges.py` fails the day a listener exists that launchd does not
register, or two daemons claim one service - that is the shape either removal, or a third path,
would take.
