package com.feurstagram.patches.privacy

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.feurstagram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.feurstagram.patches.shared.Constants.EXTENSION

private const val LINKS = "Lcom/feurstagram/extension/Links;"

// Instagram parses the permalink it hands to the share sheet in the generated
// JSON parser of the response schema. The parser's error text names the schema,
// a stable string, and the URL lands in a String field just before it.
internal object PermalinkShareUrlFingerprint : Fingerprint(
    name = "unsafeParseFromJson",
    strings = listOf("PermalinkResponseImpl"),
    custom = { method, _ -> method.lastStringWriteBefore("PermalinkResponseImpl") != null },
)

// Profile links come from their own third-party-sharing schema, also parsed by
// a generated unsafeParseFromJson, with the same URL-into-a-String-field shape.
internal object ProfileShareUrlFingerprint : Fingerprint(
    name = "unsafeParseFromJson",
    strings = listOf("ProfileThirdPartySharingUrlResponseImpl"),
    custom = { method, _ ->
        method.lastStringWriteBefore("ProfileThirdPartySharingUrlResponseImpl") != null
    },
)

// Audio share links are read from "audio_to_share_url" and stored the same way.
internal object AudioShareUrlFingerprint : Fingerprint(
    name = "unsafeParseFromJson",
    strings = listOf("audio_to_share_url"),
    custom = { method, _ -> method.firstStringWriteAfter("audio_to_share_url") != null },
)

// The live and location link schemas expose their URL as their only String getter.
internal object LiveShareUrlFingerprint : Fingerprint(
    definingClass = "Lcom/instagram/api/schemas/LiveThirdPartySharingUrlResponseImpl;",
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    custom = { method, _ -> method.firstReturnObject() != null },
)

internal object LocationShareUrlFingerprint : Fingerprint(
    definingClass = "Lcom/instagram/api/schemas/LocationThirdPartySharingUrlResponseImpl;",
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    custom = { method, _ -> method.firstReturnObject() != null },
)

// Present up to Instagram 456; newer builds fetch story links through their
// GraphQL story-item callbacks instead.
internal object StoryShareUrlFingerprint : Fingerprint(
    definingClass = "Lcom/instagram/api/schemas/StoryItemThirdPartySharingUrlResponseImpl;",
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    custom = { method, _ -> method.firstReturnObject() != null },
)

/** Where a URL lands in a method: the instruction index and its source register. */
private data class StringUse(val index: Int, val register: Int)

/** The last String field write before [marker], or null. */
private fun Method.lastStringWriteBefore(marker: String): StringUse? {
    val code = implementation?.instructions?.toList() ?: return null
    val end = code.stringIndex(marker)
    if (end < 0) return null
    for (index in (end - 1) downTo 0) {
        code[index].stringWriteRegister()?.let { return StringUse(index, it) }
    }
    return null
}

/** The first String field write after [marker], or null. */
private fun Method.firstStringWriteAfter(marker: String): StringUse? {
    val code = implementation?.instructions?.toList() ?: return null
    val start = code.stringIndex(marker)
    if (start < 0) return null
    for (index in (start + 1) until code.size) {
        code[index].stringWriteRegister()?.let { return StringUse(index, it) }
    }
    return null
}

private fun Method.firstReturnObject(): StringUse? {
    val code = implementation?.instructions?.toList() ?: return null
    val index = code.indexOfFirst { it.opcode == Opcode.RETURN_OBJECT }
    if (index < 0) return null
    return StringUse(index, (code[index] as OneRegisterInstruction).registerA)
}

private fun List<Instruction>.stringIndex(marker: String): Int = indexOfFirst { instruction ->
    val reference = (instruction as? ReferenceInstruction)?.reference
    reference is StringReference && reference.string == marker
}

private fun Instruction.stringWriteRegister(): Int? {
    if (opcode != Opcode.IPUT_OBJECT) return null
    val field = (this as? ReferenceInstruction)?.reference as? FieldReference ?: return null
    if (field.type != "Ljava/lang/String;") return null
    return (this as TwoRegisterInstruction).registerA
}

/** Route the String in [register] through [Links.sanitize] just before it is used. */
private fun MutableMethod.sanitizeAt(use: StringUse) {
    addInstructions(
        use.index,
        """
            invoke-static/range { v${use.register} .. v${use.register} }, $LINKS->sanitize(Ljava/lang/String;)Ljava/lang/String;
            move-result-object v${use.register}
        """.trimIndent(),
    )
}

@Suppress("unused")
val stripShareLinkTrackingPatch = bytecodePatch(
    name = "Strip link tracking",
    description = "Lets the Privacy option remove Instagram's tracking parameters from links " +
        "shared out of the app: posts, Reels, profiles, audio, live and location links.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)

    extendWith(EXTENSION)

    execute {
        val parsers = listOf(
            Triple("permalink", PermalinkShareUrlFingerprint, "PermalinkResponseImpl"),
            Triple("profile", ProfileShareUrlFingerprint, "ProfileThirdPartySharingUrlResponseImpl"),
            Triple("audio", AudioShareUrlFingerprint, "audio_to_share_url"),
        )
        parsers.forEach { (label, fingerprint, marker) ->
            val method = fingerprint.methodOrNull ?: return@forEach
            val write = if (label == "audio") {
                method.firstStringWriteAfter(marker)
            } else {
                method.lastStringWriteBefore(marker)
            } ?: throw PatchException("$label share URL schema changed")
            method.sanitizeAt(write)
        }

        // The exact schema classes have been renamed over time. Hook whichever
        // ones this build has; the settings option simply does less on a build
        // without one of them.
        listOf(
            "live" to LiveShareUrlFingerprint,
            "location" to LocationShareUrlFingerprint,
            "story" to StoryShareUrlFingerprint,
        ).forEach { (label, fingerprint) ->
            val method = fingerprint.methodOrNull ?: return@forEach
            val returned = method.firstReturnObject()
                ?: throw PatchException("$label share URL getter changed")
            method.sanitizeAt(returned)
        }
    }
}
