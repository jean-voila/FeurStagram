#!/usr/bin/env python3
"""Exercise the shipped Java link rules with stubbed Android classes; no SDK needed."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "extensions/extension/src/main/java/com/feurstagram/extension/ExternalLinks.java"

STUBS = {
    "android/net/Uri.java": """package android.net;
public class Uri {
    final String text;
    Uri(String text) { this.text = text; }
    public static Uri parse(String text) { return new Uri(text); }
    public String toString() { return text; }
}""",
    "android/content/Intent.java": """package android.content;
public class Intent {
    public static final String ACTION_VIEW = "view", CATEGORY_BROWSABLE = "browsable";
    public static final int FLAG_ACTIVITY_NEW_TASK = 1;
    public final android.net.Uri data;
    public Intent(String action, android.net.Uri data) { this.data = data; }
    public Intent addCategory(String category) { return this; }
    public Intent addFlags(int flags) { return this; }
}""",
    "android/content/Context.java": """package android.content;
public class Context {
    public static String started;
    public static boolean noApp;
    public void startActivity(Intent intent) {
        if (noApp) throw new RuntimeException("no activity found");
        started = intent.data.toString();
    }
}""",
    "com/feurstagram/extension/Config.java": """package com.feurstagram.extension;
class Config {
    static boolean enabled;
    static boolean isExternalLinksEnabled() { return enabled; }
    static android.content.Context getAppContext() { return new android.content.Context(); }
}""",
    "com/feurstagram/extension/Harness.java": """package com.feurstagram.extension;
import android.content.Context;
public class Harness {
    public static void main(String[] args) {
        Config.enabled = args[0].contains("e");
        Context.noApp = args[0].contains("n");
        for (int i = 1; i < args.length; i++) {
            Context.started = null;
            System.out.println(ExternalLinks.open(args[i]) + " " + Context.started);
        }
    }
}""",
}


class ExternalLinksTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        home = os.environ.get("JAVA_HOME")
        path = str(Path(home) / "bin") if home else None
        cls.java, javac = shutil.which("java", path=path), shutil.which("javac", path=path)
        if not cls.java or not javac:
            raise unittest.SkipTest("JDK not found")
        cls.temp = tempfile.TemporaryDirectory()
        cls.build = Path(cls.temp.name)
        files = [str(SOURCE)]
        for name, text in STUBS.items():
            file = cls.build / "src" / name
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_text(text, encoding="utf-8")
            files.append(str(file))
        subprocess.run([javac, "-encoding", "UTF-8", "-d", str(cls.build), *files], check=True)

    @classmethod
    def tearDownClass(cls):
        cls.temp.cleanup()

    def run_links(self, mode, *urls):
        out = subprocess.run([self.java, "-cp", str(self.build), "com.feurstagram.extension.Harness", mode, *urls],
                             check=True, capture_output=True, text=True).stdout
        return out.splitlines()

    def test_opens_the_real_address(self):
        cases = {
            "https://youtu.be/abc?t=5": "https://youtu.be/abc?t=5",
            "HTTPS://Example.com/A": "HTTPS://Example.com/A",
            "https://l.instagram.com/?u=https%3A%2F%2Fyoutu.be%2Fabc%3Ft%3D5%26x%3Da%252Bb&e=AT0": "https://youtu.be/abc?t=5&x=a%2Bb",
            "https://l.facebook.com/l.php?h=AT0&u=https%3A%2F%2Fexample.com%2F": "https://example.com/",
            "https://example.com/?u=https%3A%2F%2Fother.example": "https://example.com/?u=https%3A%2F%2Fother.example",
            "https://notinstagram.com/": "https://notinstagram.com/",
        }
        self.assertEqual(self.run_links("e", *cases), ["true " + target for target in cases.values()])

    def test_keeps_instagram_pages_and_other_schemes_inside(self):
        urls = ["https://help.instagram.com/1", "https://www.instagram.com/challenge/", "https://accountscenter.meta.com/",
                "https://l.instagram.com/?e=AT0", "https://l.instagram.com/?u=https%3A%2F%2Fwww.instagram.com%2Fp%2F1",
                "https://l.instagram.com/?u=intent%3A%2F%2Fx", "https://l.instagram.com/?u=%zz",
                "javascript:alert(1)", "file:///sdcard/x", "example.com"]
        self.assertEqual(self.run_links("e", *urls), ["false null"] * len(urls))

    def test_falls_back_to_the_in_app_browser(self):
        self.assertEqual(self.run_links("-", "https://example.com/"), ["false null"])
        self.assertEqual(self.run_links("en", "https://example.com/"), ["false null"])


if __name__ == "__main__":
    unittest.main()
