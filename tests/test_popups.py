#!/usr/bin/env python3
"""Exercise the shipped Java promotion rules with stubbed Android classes; no SDK needed."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "extensions/extension/src/main/java/com/feurstagram/extension/Popups.java"

STUBS = {
    "android/content/pm/PackageManager.java": """package android.content.pm;
public class PackageManager { public static final int PERMISSION_GRANTED = 0; }""",
    "android/content/Context.java": """package android.content;
public class Context {
    public static String granted = "";
    public int checkSelfPermission(String name) { return granted.contains(name.substring(19)) ? 0 : -1; }
}""",
    "android/util/Log.java": """package android.util;
public class Log { public static int i(String tag, String text) { return 0; } }""",
    "com/feurstagram/extension/DebugBridge.java": """package com.feurstagram.extension;
class DebugBridge { static boolean isNetworkTraceEnabled() { return true; } }""",
    "com/feurstagram/extension/Failures.java": """package com.feurstagram.extension;
class Failures { static void report(String where, Throwable cause) { throw new AssertionError(where, cause); } }""",
    "com/feurstagram/extension/Config.java": """package com.feurstagram.extension;
class Config {
    static boolean popups, ai;
    static boolean arePopupsHidden() { return popups; }
    static boolean isAiBlocked() { return ai; }
    static android.content.Context getAppContext() { return new android.content.Context(); }
}""",
    "com/feurstagram/extension/Harness.java": """package com.feurstagram.extension;
import java.util.*;
public class Harness {
    public static void main(String[] args) {
        Config.popups = args[0].contains("p");
        Config.ai = args[0].contains("a");
        android.content.Context.granted = args[1];
        List<String> sent = Arrays.asList(args).subList(2, args.length);
        for (Object kept : Popups.wantedPromotions(sent)) System.out.println(kept);
    }
}""",
}

# "surface json", as the two methods the patch writes would read them.
CONTACTS_SETUP = '11483 {"title":"Contacts"}'
CONTACTS_SHEET = '11383 {"url":"instagram://contact_import"}'
LOCATION_CARD = '4715 {"url":"instagram://location_services"}'
MUSE_CARD = '4715 {"title":"Découvrez Muse, votre nouvel agent IA"}'
META_AI_TIP = '5858 {"text":"Ask Meta AI"}'
OTHERS = ['5734 {"title":"Confirm your email"}', '4715 {"title":"Music at the museum"}', '5858 {"text":"Share your location sticker"}']


class PopupsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        home = os.environ.get("JAVA_HOME")
        path = str(Path(home) / "bin") if home else None
        cls.java, javac = shutil.which("java", path=path), shutil.which("javac", path=path)
        if not cls.java or not javac:
            raise unittest.SkipTest("JDK not found")
        cls.temp = tempfile.TemporaryDirectory()
        cls.build = Path(cls.temp.name)
        source = SOURCE.read_text(encoding="utf-8")
        for stub, body in (('return "";', 'return ((String) promotion).split(" ", 2)[1];'),
                           ("return 0;", 'return Integer.parseInt(((String) promotion).split(" ", 2)[0]);')):
            assert source.count(stub) == 1, stub
            source = source.replace(stub, body)
        files = []
        for name, text in {**STUBS, "com/feurstagram/extension/Popups.java": source}.items():
            file = cls.build / "src" / name
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_text(text, encoding="utf-8")
            files.append(str(file))
        subprocess.run([javac, "-encoding", "UTF-8", "-d", str(cls.build), *files], check=True)

    @classmethod
    def tearDownClass(cls):
        cls.temp.cleanup()

    def kept(self, toggles, granted, *promotions):
        out = subprocess.run([self.java, "-Dstdout.encoding=UTF-8", "-Dsun.jnu.encoding=UTF-8", "-cp", str(self.build),
                              "com.feurstagram.extension.Harness", toggles, granted, *promotions],
                             check=True, capture_output=True, encoding="utf-8",
                             env={**os.environ, "LC_ALL": "en_US.UTF-8"}).stdout
        return out.splitlines()

    def test_permission_pages_go_while_denied(self):
        asked = [CONTACTS_SETUP, CONTACTS_SHEET, LOCATION_CARD]
        self.assertEqual(self.kept("p", "", *asked, *OTHERS), OTHERS)
        self.assertEqual(self.kept("-", "", *asked, *OTHERS), asked + OTHERS)

    def test_a_granted_permission_is_not_a_nag(self):
        self.assertEqual(self.kept("p", "READ_CONTACTS", CONTACTS_SHEET, LOCATION_CARD), [CONTACTS_SHEET])
        self.assertEqual(self.kept("p", "ACCESS_COARSE_LOCATION", CONTACTS_SHEET, LOCATION_CARD), [LOCATION_CARD])
        both = "READ_CONTACTS ACCESS_COARSE_LOCATION"
        self.assertEqual(self.kept("p", both, CONTACTS_SETUP), [CONTACTS_SETUP])

    def test_ai_cards_follow_the_ai_block(self):
        self.assertEqual(self.kept("a", "", MUSE_CARD, META_AI_TIP, *OTHERS), OTHERS)
        self.assertEqual(self.kept("p", "", MUSE_CARD, META_AI_TIP), [MUSE_CARD, META_AI_TIP])


if __name__ == "__main__":
    unittest.main()
