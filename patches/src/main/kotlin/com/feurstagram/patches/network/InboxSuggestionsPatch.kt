package com.feurstagram.patches.network

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.feurstagram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.feurstagram.patches.shared.Constants.EXTENSION
import com.feurstagram.patches.shared.params

private const val BLOCK_CLASS = "Lcom/feurstagram/extension/Block;"

// Says whether a section the server lists may show under the conversations of the
// inbox, by the section's server name.
private object InboxSectionFingerprint : Fingerprint(
    returnType = "Z",
    strings = listOf("suggested_accounts_to_follow", "people_who_follow_you"),
    custom = { method, _ -> method.params.lastOrNull() == "Ljava/lang/String;" },
)

/**
 * The inbox shows its own "Accounts to follow" section (#159), which does not go
 * through the `/discover/` requests the Suggested accounts block filters.
 */
@Suppress("unused")
val inboxSuggestionsPatch = bytecodePatch(
    name = "Suggested accounts in Messages",
    description = "Drops the inbox's \"Accounts to follow\" section, gated on the Suggested accounts toggle.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)

    extendWith(EXTENSION)

    execute {
        InboxSectionFingerprint.method.apply {
            if (implementation!!.registerCount <= params.size + 1) throw PatchException("Inbox section has no free register")
            val section = "p" + (params.size - 1 + if (AccessFlags.STATIC.isSet(accessFlags)) 0 else 1)
            addInstructionsWithLabels(
                0,
                """
                    invoke-static/range { $section .. $section }, $BLOCK_CLASS->hidesInboxSection(Ljava/lang/String;)Z
                    move-result v0
                    if-eqz v0, :instagram
                    const/4 v0, 0x0
                    return v0
                """,
                ExternalLabel("instagram", getInstruction(0)),
            )
        }
    }
}
