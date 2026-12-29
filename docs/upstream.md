<!-- SPDX-License-Identifier: GPL-3.0-or-later -->
# Upstream iDroid, and what this fork takes from it

This tree is a fork of [tiann/iDroid](https://github.com/tiann/iDroid). It is not merged with it:
the app's package was renamed (`dev.idroid.panel` → `dev.gautier7799.pixdroid`), the camera, the
kernel and the GPU have their own histories here, and the two trees' `AGENTS.md` differ. An
upstream change is therefore **read and ported with its test**, one pull request at a time, and
never applied with `git merge` or `git cherry-pick` as a whole.

## The record

`docs/upstream.lock` is the ledger, and the script reads it:

| Field | What it is |
| --- | --- |
| `repo`, `base` | Upstream and the commit the last review covered |
| `ported` | Upstream pull requests this tree carries, with where the port lives |
| `written_off` | Changes a review read and did not take, with the reason |

A change is only in `written_off` with a reason a later session can check - a missing prerequisite
(the fork has no such file), a device this fork does not port, or "needs the NDK/CI to compile",
never "not worth it".

## Looking at what is new

```sh
scripts/upstream-sync.py --fetch --limit 80          # the report, to read
scripts/upstream-sync.py --json                      # the comparison's files and commits
scripts/upstream-sync.py --mark-reviewed             # once read, move `base` to upstream main
```

The report sorts upstream's changed files by what a port would cost:

- **port**: this tree has the file and it is close to upstream's base (under 400 changed lines) -
  read the upstream pull request and port it with its test.
- **adapt**: this tree has the file but has rewritten it (the camera, `PanelView`,
  `SettingsActivity`, the workflows): take the idea, not the diff.
- **missing**: this tree does not have the file at all - the feature it belongs to comes first
  (visionOS, the bootstrap password, `docs/contracts/`).

`GITHUB_TOKEN` is used when there is one. The `Upstream` workflow runs the same script weekly and
keeps one issue open with its report, so a week's changes are not missed.

## Porting one change

1. Read the upstream pull request and the files it touches; check the ledger: a `written_off`
   entry with a reason may have expired (a prerequisite is here now, CI has an NDK).
2. Port it to the renamed package and to this tree's shape: a change to a file this tree has
   rewritten is a rewrite of the change, not a patch.
3. Bring the upstream test with it, adapted the same way; if the change had no test, write the one
   that fails without it (see `tests/host/test_firmware_metered.py` for a ported one).
4. `python3 -m unittest discover -s tests/host -p 'test_*.py'`, and the Java tests the change
   touches (`Test` workflow lists them in `.github/workflows/test.yml`).
5. Add the pull request to `docs/upstream.lock`'s `ported`, and `--mark-reviewed` once the review
   that read it is done.
