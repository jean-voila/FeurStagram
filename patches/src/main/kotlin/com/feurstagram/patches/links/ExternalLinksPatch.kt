package com.feurstagram.patches.links

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.feurstagram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.feurstagram.patches.shared.Constants.EXTENSION

private const val EXTERNAL_LINKS = "Lcom/feurstagram/extension/ExternalLinks;"

// The launcher every tapped link goes through (DMs, stories, bios, posts):
// static BrowserResult launch(Fragment, BrowserLauncher, int requestCode). It was
// located with the tracking strings Piko's OpenLinksExternallyPatch relies on.
internal object BrowserLaunchFingerprint : Fingerprint(
    strings = listOf("BrowserLauncher", "Tracking.ARG_CLICK_SOURCE", "TrackingInfo.ARG_MODULE_NAME"),
    custom = { method, classDef ->
        AccessFlags.STATIC.isSet(method.accessFlags) &&
            method.parameterTypes.map { it.toString() } ==
            listOf("Landroidx/fragment/app/Fragment;", classDef.type, "I")
    },
)

/** The first field of [type] that [opcode] touches after the string [anchor]. */
private fun Method.fieldAfter(anchor: String, opcode: Opcode, type: String): FieldReference =
    implementation!!.instructions
        .dropWhile { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string != anchor }
        .filter { it.opcode == opcode }
        .map { (it as ReferenceInstruction).reference as FieldReference }
        .firstOrNull { it.type == type }
        ?: throw PatchException("No $type field after \"$anchor\"")

@Suppress("unused")
val externalLinksPatch = bytecodePatch(
    name = "External links",
    description = "Optionally opens links in the app registered for them or the default browser " +
        "instead of Instagram's in-app browser. Off by default.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)

    extendWith(EXTENSION)

    execute {
        BrowserLaunchFingerprint.method.apply {
            val url = fieldAfter("Tracking.ARG_CLICK_SOURCE", Opcode.IGET_OBJECT, "Ljava/lang/String;")
            if (url.definingClass != definingClass) throw PatchException("Browser launcher changed shape")
            // Instagram's own answer for a link it handed to the external browser.
            val opened = classDefBy(returnType).methods.single { it.name == "<clinit>" }
                .fieldAfter("EXTERNAL_BROWSER", Opcode.SPUT_OBJECT, returnType)
            if (implementation!!.registerCount <= parameterTypes.size) {
                throw PatchException("Browser launcher has no free register")
            }

            // A request code means the caller waits for the browser's result (a checkout),
            // which only the in-app browser returns.
            addInstructionsWithLabels(
                0,
                """
                    if-nez p2, :instagram
                    move-object/from16 v0, p1
                    iget-object v0, v0, $url
                    invoke-static { v0 }, $EXTERNAL_LINKS->open(Ljava/lang/String;)Z
                    move-result v0
                    if-eqz v0, :instagram
                    sget-object v0, $opened
                    return-object v0
                """,
                ExternalLabel("instagram", getInstruction(0)),
            )
        }
    }
}
