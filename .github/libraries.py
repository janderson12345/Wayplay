"""Turns Gradle's list of libraries (stdin) into what GitHub's dependency graph takes (stdout). Used by CI."""
import datetime
import json
import os
import re
import sys

# "|    +--- group:name:1.0 -> 1.2 (*)": the version after the arrow is the one used.
LINE = re.compile(r"^[|\\+ -]*--- ([\w.-]+):([\w.-]+)(?::([\w.-]+))?(?: -> ([\w.-]+))?(?: \((?:\*|c)\))?$")

found = {}
for line in sys.stdin:
    m = LINE.match(line.rstrip())
    if not m:
        continue
    group, name, asked, used = m.groups()
    version = used or asked
    if version:
        direct = not line.startswith((" ", "|"))
        key = f"{group}:{name}"
        before = found.get(key, {}).get("relationship")
        found[key] = {
            "package_url": f"pkg:maven/{group}/{name}@{version}",
            "relationship": "direct" if direct or before == "direct" else "indirect",
            "scope": "runtime",
        }
if not found:
    sys.exit("No libraries found: has Gradle's output changed?")

env = os.environ
json.dump({
    "version": 0,
    "sha": env["GITHUB_SHA"],
    "ref": env["GITHUB_REF"],
    "job": {"id": env["GITHUB_RUN_ID"], "correlator": "ci-libraries"},
    "detector": {"name": "youtube-player-libraries", "version": "1", "url": f"https://github.com/{env['GITHUB_REPOSITORY']}"},
    "scanned": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    "manifests": {"app": {"name": "app", "file": {"source_location": "app/build.gradle.kts"}, "resolved": found}},
}, sys.stdout)
