package com.feurstagram.patches.display

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.feurstagram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.feurstagram.patches.shared.Constants.EXTENSION
import com.feurstagram.patches.shared.rewriteCalls

private const val WINDOW = "Landroid/view/Window;"
private const val DISPLAY_CLASS = "Lcom/feurstagram/extension/Display;"

/**
 * Instagram switches its window into COLOR_MODE_HDR at runtime (server-gated per
 * account), which lifts the black floor on HDR OLED panels and leaves the dark UI
 * looking washed out. There is no single call site — the switch is invoked from
 * several unrelated (obfuscated) classes — so instead of fingerprinting one, this
 * patch rewrites *every* `Window.setColorMode(int)` call in the app to
 * `Display.setColorMode(Window, int)`, which honours the "Force dark" toggle
 * (drops the mode to COLOR_MODE_DEFAULT when on, passes it through when off).
 *
 * `android.view.Window.setColorMode` is framework API, so the match is by the
 * stable framework method reference — no obfuscated Instagram name is involved and
 * the patch needs no per-version maintenance. If a future Instagram build stops
 * calling it, the patch simply finds nothing and no-ops.
 */
@Suppress("unused")
val setColorModePatch = bytecodePatch(
    name = "Force SDR display",
    description = "Reroutes Instagram's window colour-mode changes so the app can be pinned to " +
        "SDR, keeping the dark UI's blacks deep instead of the washed-out look HDR forces.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)

    extendWith(EXTENSION)

    execute {
        rewriteCalls({ it.definingClass == WINDOW && it.name == "setColorMode" }) { index, _ ->
            val call = getInstruction<FiveRegisterInstruction>(index)
            replaceInstruction(
                index,
                "invoke-static { v${call.registerC}, v${call.registerD} }, " +
                    "$DISPLAY_CLASS->setColorMode($WINDOW I)V",
            )
        }
    }
}
