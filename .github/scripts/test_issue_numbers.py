"""Tests for issue_numbers.py. Run: python3 -m unittest discover .github/scripts"""

import unittest

from issue_numbers import escape, issue_numbers

DIFF = """\
diff --git a/app/src/main/java/A.kt b/app/src/main/java/A.kt
--- a/app/src/main/java/A.kt
+++ b/app/src/main/java/A.kt
@@ -3,0 +4,3 @@ class A {
+    // The doorbell's name (#17), or the caller's.
+    val color = "#000000"
+    val entity = "&#17;"
@@ -20 +23,2 @@ class A {
-    // Old line (#5)
+    // Rings the same way (#39, #47).
+    val tag = "#hash"
diff --git a/app/src/test/java/B.kt b/app/src/test/java/B.kt
deleted file mode 100644
--- a/app/src/test/java/B.kt
+++ /dev/null
@@ -1 +0,0 @@
-// Gone (#8)
"""


class IssueNumbersTest(unittest.TestCase):
    def test_finds_the_numbers_on_added_lines_with_their_line(self):
        self.assertEqual(
            list(issue_numbers(DIFF)),
            [
                ("app/src/main/java/A.kt", 4, ["#17"]),
                ("app/src/main/java/A.kt", 23, ["#39", "#47"]),
            ],
        )

    def test_ignores_colours_entities_and_hash_words(self):
        found = [line for _, line, _ in issue_numbers(DIFF)]
        self.assertNotIn(5, found)
        self.assertNotIn(6, found)
        self.assertNotIn(24, found)

    def test_a_name_with_spaces_and_a_line_that_looks_like_a_header(self):
        diff = (
            "diff --git a/app/src/My File.kt b/app/src/My File.kt\n"
            "--- a/app/src/My File.kt\t\n"
            "+++ b/app/src/My File.kt\t\n"
            "@@ -1,0 +2,2 @@\n"
            "+++ raw string text\n"
            "+// Fixed (#12)\n"
        )
        self.assertEqual(list(issue_numbers(diff)), [("app/src/My File.kt", 3, ["#12"])])

    def test_escapes_a_file_name_for_the_warning(self):
        self.assertEqual(escape("a,b:c%d"), "a%2Cb%3Ac%25d")

    def test_a_diff_without_numbers_finds_nothing(self):
        self.assertEqual(list(issue_numbers("+++ b/a.kt\n@@ -1 +1 @@\n+val a = 1\n")), [])


if __name__ == "__main__":
    unittest.main()
