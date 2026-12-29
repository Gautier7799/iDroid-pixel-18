#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""What upstream iDroid changed since the commit this fork last reviewed, and what of it this
tree could take as it stands.

The fork renamed the app's package (`dev.idroid.panel` -> `dev.gautier7799.pixdroid`) and went its
own way in the camera, the kernel and the GPU, so an upstream change is not applied by merging:
each one is read and ported with its test. This says which ones are worth reading first - a change
whose files this tree has, and has not drifted far from upstream's base, is a port; one whose files
are missing needs the feature they belong to first.

`docs/upstream.lock` names the upstream commit the last review covered. Reading upstream is not
porting it: `--mark-reviewed` is run by hand once the changes have been ported or written off, and
`safe` names those a previous review wrote off (with why) so they are not reported again.

usage: scripts/upstream-sync.py [--base SHA] [--head REF] [--repo OWNER/NAME] [--limit N]
                               [--json] [--fetch] [--mark-reviewed]
       GITHUB_TOKEN (or GH_TOKEN) is used when there is one: the API answers faster and further.
"""

import argparse
import json
import os
import sys
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LOCK = ROOT / "docs/upstream.lock"
API = "https://api.github.com"
RAW = "https://raw.githubusercontent.com"

# The fork's rename: upstream's app sources live under the package this tree renamed.
RENAMED = ("app/src/dev/idroid/panel/", "app/src/dev/gautier7799/pixdroid/")

# A port is a reading of files this tree has, so drift decides how much of it is new: past this
# many changed lines the change is about code that no longer looks like ours.
PORTABLE_DRIFT = 400


def local_path(path):
    """Where an upstream path is in this tree, or None when the fork has no such file."""
    old, new = RENAMED
    if path.startswith(old):
        return new + path[len(old):]
    return path


def token():
    return os.environ.get("GITHUB_TOKEN") or os.environ.get("GH_TOKEN") or ""


def get(url, raw=False):
    headers = {"Accept": "application/vnd.github+json", "User-Agent": "pixdroid-upstream-sync"}
    if token():
        headers["Authorization"] = "Bearer " + token()
    request = urllib.request.Request(url, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=60) as answer:
            body = answer.read()
    except urllib.error.HTTPError as e:
        raise SystemExit(f"{url}: {e.code} {e.reason}")
    if raw:
        return body.decode("utf-8", "replace")
    return json.loads(body)


def compare(repo, base, head, limit):
    """Upstream's commits and changed files between two commits."""
    url = f"{API}/repos/{repo}/compare/{base}...{head}"
    answer = get(url)
    files = []
    for f in answer.get("files", [])[:limit] if limit else answer.get("files", []):
        files.append({
            "path": f["filename"],
            "status": f["status"],
            "additions": f["additions"],
            "deletions": f["deletions"],
        })
    commits = [{"sha": c["sha"], "message": c["commit"]["message"].splitlines()[0]}
               for c in answer.get("commits", [])]
    return {"ahead_by": answer.get("ahead_by", len(commits)), "files": files, "commits": commits}


def drift(repo, base, item):
    """How far the local file is from upstream's version at the base: a port of the change is a
    reading of that file, and a file this tree has its own way needs adapting first."""
    path = local_path(item["path"])
    if path is None:
        return None
    local = ROOT / path
    if not local.is_file():
        return {"path": path, "missing": True, "lines": None}
    try:
        theirs = get(f"{RAW}/{repo}/{base}/{item['path']}", raw=True)
    except SystemExit:
        return {"path": path, "missing": False, "lines": None}
    ours = local.read_text(encoding="utf-8", errors="replace")
    import difflib
    changed = sum(1 for line in difflib.unified_diff(theirs.splitlines(), ours.splitlines(), n=0)
                  if line[:1] in "+-" and not line.startswith(("+++", "---")))
    return {"path": path, "missing": False, "lines": changed}


def verdict(item, local):
    """port: read it and port it; adapt: the file is ours now; missing: its feature is not here."""
    if local is None or local.get("missing"):
        return "missing"
    lines = local.get("lines")
    if lines is None or lines <= PORTABLE_DRIFT:
        return "port"
    return "adapt"


def report(repo, base, head, answer, locals_):
    rows = []
    for item in answer["files"]:
        kind = verdict(item, locals_.get(item["path"]))
        rows.append((kind, item, locals_.get(item["path"])))
    order = {"port": 0, "adapt": 1, "missing": 2}
    rows.sort(key=lambda r: (order[r[0]], -(r[1]["additions"] + r[1]["deletions"])))
    out = [f"# Upstream {repo}: {answer['ahead_by']} commit(s) since `{base[:10]}`",
           ""]
    titles = {"port": "## Files this tree has, close to upstream's: port these",
              "adapt": "## Files this tree has rewritten: adapt, do not copy",
              "missing": "## Files this tree does not have: their feature comes first"}
    for kind in ("port", "adapt", "missing"):
        group = [r for r in rows if r[0] == kind]
        if not group:
            continue
        out.append(titles[kind])
        out.append("")
        for _, item, local in group:
            drift_text = ("absent here" if local is None or local.get("missing")
                          else f"local differs by {local['lines']} lines" if local.get("lines") is not None
                          else "diff not measured")
            out.append(f"- `{item['path']}` (+{item['additions']} -{item['deletions']}, {drift_text})")
        out.append("")
    if answer["commits"]:
        out.append("## Commits")
        out.append("")
        for c in answer["commits"][:200]:
            out.append(f"- {c['sha'][:10]} {c['message']}")
        out.append("")
    return "\n".join(out)


def main(argv=None):
    lock = json.loads(LOCK.read_text(encoding="utf-8")) if LOCK.is_file() else {}
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", default=lock.get("repo", "tiann/iDroid"))
    parser.add_argument("--base", default=lock.get("base"))
    parser.add_argument("--head", default="main")
    parser.add_argument("--limit", type=int, default=60, help="files to look at (0: all)")
    parser.add_argument("--json", action="store_true", help="the comparison, not the report")
    parser.add_argument("--fetch", action="store_true", help="fetch upstream first (git)")
    parser.add_argument("--mark-reviewed", action="store_true",
                        help="write --head's commit into docs/upstream.lock once reviewed")
    args = parser.parse_args(argv)
    if not args.base:
        raise SystemExit("no base: pass --base, or write docs/upstream.lock")
    if args.fetch:
        import subprocess
        subprocess.run(["git", "-C", str(ROOT), "fetch", "--depth=1", "upstream", args.head],
                       check=False)
    answer = compare(args.repo, args.base, args.head, args.limit)
    if args.mark_reviewed:
        head = get(f"{API}/repos/{args.repo}/commits/{args.head}")["sha"]
        lock.update({"repo": args.repo, "base": head, "reviewed": head[:10],
                     "ported": lock.get("ported", []), "written_off": lock.get("written_off", [])})
        LOCK.write_text(json.dumps(lock, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        print(f"reviewed: {args.repo} {head[:10]}")
        return 0
    if args.json:
        print(json.dumps(answer, indent=2, ensure_ascii=False))
        return 0
    locals_ = {item["path"]: drift(args.repo, args.base, item) for item in answer["files"]}
    print(report(args.repo, args.base, args.head, answer, locals_))
    return 0


if __name__ == "__main__":
    sys.exit(main())
