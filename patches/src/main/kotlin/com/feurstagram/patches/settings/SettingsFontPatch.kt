package com.feurstagram.patches.settings

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch

/** Bundled in the patch jar, copied to the same path under the APK's assets. */
private const val FONT = "feurstagram/title.ttf"

// Feurstagram's titles use Google Sans Flex, the brand typeface. The extension is
// code only, so the font (a static Latin instance written by design/export.py)
// travels in the patch jar and is written into the APK's assets, where
// Settings opens it with Typeface.createFromAsset. Without it, titles fall back
// to the system font.
internal val settingsFontPatch = resourcePatch {
    execute {
        val bytes = object {}.javaClass.classLoader.getResourceAsStream(FONT)?.use { it.readBytes() }
            ?: throw PatchException("$FONT is missing from the patch bundle")
        val target = get("assets/$FONT")
        target.parentFile.mkdirs()
        target.writeBytes(bytes)
    }
}
