#!/usr/bin/env python3
"""Exercise the share-link cleaner against the URL shapes Instagram hands out."""
import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

HARNESS = r'''
package com.feurstagram.extension;

public class LinksHarness {
    static void check(String input, String expected) {
        String actual = Links.clean(input);
        if (!expected.equals(actual)) {
            throw new AssertionError("input=" + input + "\nexpected=" + expected + "\nactual=" + actual);
        }
    }

    public static void main(String[] args) {
        check("https://www.instagram.com/p/C1nNxSbsAzk/?igsh=ZDNl",
              "https://www.instagram.com/p/C1nNxSbsAzk/");
        check("https://www.instagram.com/reel/C04bQYMRoQj/?igsh=ZDNl",
              "https://www.instagram.com/reel/C04bQYMRoQj/");
        check("https://www.instagram.com/p/C1/?igsh=z&img_index=2",
              "https://www.instagram.com/p/C1/?img_index=2");
        check("https://www.instagram.com/p/C1/?img_index=2&igsh=z&comment_id=42",
              "https://www.instagram.com/p/C1/?img_index=2&comment_id=42");
        check("https://www.instagram.com/jean_voila/?igsh=z",
              "https://www.instagram.com/jean_voila/");
        check("https://www.instagram.com/stories/u/123/?igsh=z&utm_source=copy",
              "https://www.instagram.com/stories/u/123/");
        check("https://www.instagram.com/p/C1/?fbclid=x#comments",
              "https://www.instagram.com/p/C1/#comments");
        check("https://example.com/page?utm_source=x&id=7&fbclid=y",
              "https://example.com/page?id=7");
        check("https://example.com/page?id=7", "https://example.com/page?id=7");
        check("https://example.com/page?igsh=z", "https://example.com/page");
        check("https://example.com/page#frag?igsh=z", "https://example.com/page#frag?igsh=z");
        check("not a url", "not a url");
        check("https://www.instagram.com/p/C1/", "https://www.instagram.com/p/C1/");
        System.out.println("share links OK");
    }
}
'''


class LinksTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        build = Path(cls.tmp.name)
        src = ROOT / "extensions/extension/src/main/java/com/feurstagram/extension"
        shutil.copy(src / "Links.java", build / "Links.java")
        (build / "Config.java").write_text(
            "package com.feurstagram.extension; class Config {"
            "static boolean isShareTrackingStripped() { return true; } }")
        (build / "LinksHarness.java").write_text(HARNESS)
        home = Path(os.environ.get("JAVA_HOME", "/Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home"))
        cls.java = str(home / "bin/java") if (home / "bin/java").exists() else shutil.which("java")
        javac = str(home / "bin/javac") if (home / "bin/javac").exists() else shutil.which("javac")
        subprocess.run([javac, "-d", str(build), *map(str, build.glob("*.java"))], check=True)

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def test_share_link_cleaning(self):
        subprocess.run([self.java, "-cp", self.tmp.name, "com.feurstagram.extension.LinksHarness"],
                       check=True)


if __name__ == "__main__":
    unittest.main()
