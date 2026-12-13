"""Warns about issue numbers ("#17") in the Kotlin lines a pull request adds.

They may help while the pull request is open, but are taken out before it
merges: the commit and the issue keep that history (see "Code conventions" in
CONTRIBUTING.md). Each one becomes a warning on its line in the pull request,
and all of them are listed in the run's summary. It never fails the build.

Usage: python3 issue_numbers.py BASE HEAD
Compares HEAD with where it branched off BASE, as the pull request's
"Files changed" does.
"""

import os
import re
import subprocess
import sys

# "#17", "(#17)", "#17," but not "#000000" (a colour) or "&#17;" (an entity).
ISSUE = re.compile(r"(?<![&\w])#\d{1,4}(?![\w;])")
HUNK = re.compile(r"^@@ -\d+(?:,\d+)? \+(\d+)")


def git(*args):
    return subprocess.run(
        ["git", "-c", "core.quotePath=false", *args],
        check=True,
        capture_output=True,
        text=True,
        encoding="utf-8",
    ).stdout


def added_lines(diff):
    """Yields (file, line number, text) for each line the diff adds."""
    path = None
    line = 0
    in_hunk = False
    for row in diff.splitlines():
        if row.startswith("diff --git "):
            path, in_hunk = None, False
        elif not in_hunk and row.startswith("+++ "):
            # Git ends the name with a tab when it has spaces.
            name = row[4:].rstrip("\t")
            path = name[2:] if name.startswith("b/") else None
        elif row.startswith("@@"):
            line = int(HUNK.match(row).group(1))
            in_hunk = True
        elif in_hunk and row.startswith("+") and path:
            yield path, line, row[1:]
            line += 1


def issue_numbers(diff):
    """Yields (file, line number, numbers found) for the added lines that have any."""
    for path, line, text in added_lines(diff):
        found = ISSUE.findall(text)
        if found:
            yield path, line, found


def escape(value):
    """A value for a workflow command's property."""
    for char, code in (("%", "%25"), ("\r", "%0D"), ("\n", "%0A"), (":", "%3A"), (",", "%2C")):
        value = value.replace(char, code)
    return value


def main():
    base, head = sys.argv[1], sys.argv[2]
    start = git("merge-base", base, head).strip()
    diff = git("diff", "-U0", "--no-color", "--no-ext-diff", start, head, "--", "app/src/*.kt")
    found = list(issue_numbers(diff))
    for path, line, numbers in found:
        print(
            f"::warning file={escape(path)},line={line},title=Issue number in the code::"
            f"{', '.join(numbers)}: take it out before merging (CONTRIBUTING.md, Code conventions)"
        )
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if found and summary:
        with open(summary, "a", encoding="utf-8") as out:
            out.write("### Issue numbers in the code\n\nTake them out before merging:\n\n")
            for path, line, numbers in found:
                out.write(f"- `{path}` line {line}: {', '.join(numbers)}\n")
    print(f"Issue numbers in added lines: {len(found)}")


if __name__ == "__main__":
    main()
