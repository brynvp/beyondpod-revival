"""Names the device tests that failed, with the reason, in the log and on the summary page of the run.

A rerun has a log and a summary of its own, so the names of an earlier attempt stay readable there.
"""
import os
import sys
import xml.etree.ElementTree as ET
from pathlib import Path


def failures(folder: Path):
    for report in sorted(folder.rglob("TEST-*.xml")):
        for case in ET.parse(report).getroot().iter("testcase"):
            for problem in case.findall("failure") + case.findall("error"):
                yield f"{case.get('classname')}.{case.get('name')}", (problem.text or "").strip()


def main() -> None:
    folder = Path(sys.argv[1])
    found = list(failures(folder))
    lines = [f"### {len(found)} device tests failed"] if found else ["### No test report names a failed test, see the log"]
    for name, trace in found:
        print(f"FAILED {name}\n{trace}\n")
        # The first line has the reason, the lines of this app say where
        where = [line.strip() for line in trace.splitlines()[1:] if "com.wittrplayer" in line][:3]
        lines += [f"**{name}**", "```", *trace.splitlines()[:1], *where, "```"]
    print("\n".join(lines))
    if summary := os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(summary, "a", encoding="utf-8") as page:
            page.write("\n".join(lines) + "\n")


if __name__ == "__main__":
    main()
