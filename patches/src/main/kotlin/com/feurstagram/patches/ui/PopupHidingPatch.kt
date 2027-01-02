package com.feurstagram.patches.ui

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.feurstagram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.feurstagram.patches.shared.Constants.EXTENSION
import com.feurstagram.patches.shared.addBridge
import com.feurstagram.patches.shared.calledMethod
import com.feurstagram.patches.shared.params

private const val POPUPS = "Lcom/feurstagram/extension/Popups;"

// Instagram shows its rounded "IGToast" pill through a single android.widget.Toast
// subclass that overrides show() to log and then call super. That override is the
// choke point every one of those popups goes through, so hooking it catches them
// all with one injection.
//
// The anchor is the shape, not the name: the class is obfuscated to LX/<hex>; and
// renamed on every release, but it is the app's only Toast subclass, and its
// override is necessarily named show() with no parameters.
internal object IgToastShowFingerprint : Fingerprint(
    name = "show",
    parameters = emptyList(),
    returnType = "V",
    custom = { _, classDef -> classDef.superclass == "Landroid/widget/Toast;" },
)

private object ContactsPromptFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/lang/Integer;", "Z", "Z", "Z"),
    strings = listOf("ci_modal_impression"),
)

private object LocationPermissionKitFingerprint : Fingerprint(
    definingClass = "Lcom/instagram/location/impl/LocationPluginImpl;",
    name = "shouldUseDevicePermissionKit",
    returnType = "Z",
)

// Picks, among the promotions the server sent for a page, the ones to show and how:
// over the app, as a sheet, in the feed, as a tooltip. They come in as a list.
private object PromotionDispatchFingerprint : Fingerprint(
    returnType = "V",
    strings = listOf("resolveQuickPromotionResult_start"),
    custom = { method, _ -> method.params.lastOrNull() == "Ljava/util/List;" },
)

// Opens a promotion as a sheet, whose fragment is handed the promotion as JSON.
private object PromotionSheetFingerprint : Fingerprint(
    returnType = "V",
    strings = listOf("Error parsing QuickPromotion for bottomsheet: "),
)

private const val PROMOTION_SURFACE = "Lcom/instagram/quickpromotion/intf/QuickPromotionSurface;"

/**
 * The extension's promotion-to-JSON method, out of the instructions the sheet does it
 * with: a generator made around a StringWriter, the model's writer, close().
 */
private fun MutableMethod.promotionToJson(): Pair<String, String> {
    val code = instructions.toList()
    val start = code.indexOfFirst { it.calledMethod()?.definingClass == "Ljava/io/StringWriter;" }
    if (start < 0) throw PatchException("Promotion is no longer written to JSON")
    val calls = code.drop(start).mapNotNull { insn -> insn.calledMethod()?.let { insn.opcode to it } }
    fun call(what: String, matches: (MethodReference) -> Boolean) =
        calls.firstOrNull { matches(it.second) }?.second ?: throw PatchException("Promotion JSON has no $what")
    val generator = call("generator") { it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/io/Writer;") }
    val factory = code.drop(start).firstNotNullOfOrNull { insn ->
        ((insn as? ReferenceInstruction)?.reference as? FieldReference)
            ?.takeIf { insn.opcode == Opcode.SGET_OBJECT && it.type == generator.definingClass }
    } ?: throw PatchException("Promotion JSON has no generator factory")
    val writer = call("writer") {
        it.returnType == "V" && it.parameterTypes.size == 2 && it.parameterTypes[0].toString() == generator.returnType
    }
    val promotion = writer.parameterTypes[1].toString()
    return promotion to """
        check-cast p0, $promotion
        new-instance v0, Ljava/io/StringWriter;
        invoke-direct { v0 }, Ljava/io/StringWriter;-><init>()V
        sget-object v1, $factory
        invoke-virtual { v1, v0 }, $generator
        move-result-object v1
        invoke-static { v1, p0 }, $writer
        invoke-virtual { v1 }, ${generator.returnType}->close()V
        invoke-virtual { v0 }, Ljava/lang/Object;->toString()Ljava/lang/String;
        move-result-object v0
        return-object v0
    """
}

@Suppress("unused")
val popupHidingPatch = bytecodePatch(
    name = "Popup hiding",
    description = "Drops Instagram's popups (\"Couldn't refresh feed\"), which a blocked surface " +
        "raises on every failed request, and the screens asking again for the contacts or the " +
        "location once denied. Gated on the Instagram popups toggle.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)

    extendWith(EXTENSION)

    execute {
        // Keep location's normal permission request and callbacks; bypass only its extra pre-prompt.
        listOf(
            ContactsPromptFingerprint.method to "android.permission.READ_CONTACTS",
            LocationPermissionKitFingerprint.method to "android.permission.ACCESS_FINE_LOCATION",
        ).forEach { (method, permission) ->
            if ((method.implementation?.registerCount ?: 0) <= method.parameterTypes.size + 1) {
                throw PatchException("Permission prompt has no free register")
            }
            val suppressed = if (method.returnType == "V") "return-void" else "const/4 v0, 0\nreturn v0"
            method.addInstructionsWithLabels(
                0,
                """
                    const-string v0, "$permission"
                    invoke-static { v0 }, $POPUPS->shouldSuppressPermission(Ljava/lang/String;)Z
                    move-result v0
                    if-eqz v0, :show
                    $suppressed
                    :show
                    nop
                """,
            )
        }

        val (promotion, toJson) = PromotionSheetFingerprint.method.promotionToJson()
        val surface = classDefBy(promotion).fields.singleOrNull { it.type == PROMOTION_SURFACE }
            ?: throw PatchException("Promotion no longer names its surface")
        val surfaceId = classDefBy(PROMOTION_SURFACE).fields.singleOrNull {
            it.type == "I" && !AccessFlags.STATIC.isSet(it.accessFlags)
        } ?: throw PatchException("Promotion surface has no single number")
        mutableClassDefBy(POPUPS).apply {
            fun rewrite(name: String, smali: String) {
                val stub = methods.single { it.name == name }
                methods.remove(stub)
                addBridge(name, stub.params, stub.returnType, registers = 3, smali, stub.accessFlags)
            }
            rewrite("promotionJson", toJson)
            rewrite(
                "promotionSurface",
                """
                    check-cast p0, $promotion
                    iget-object v0, p0, $surface
                    const/4 v1, 0x0
                    if-eqz v0, :none
                    iget v1, v0, $surfaceId
                    :none
                    return v1
                """,
            )
        }
        PromotionDispatchFingerprint.method.apply {
            val list = "p${params.size}"
            addInstructions(
                0,
                """
                    invoke-static/range { $list .. $list }, $POPUPS->wantedPromotions(Ljava/util/List;)Ljava/util/List;
                    move-result-object $list
                """,
            )
        }

        IgToastShowFingerprint.method.apply {
            val registerCount = implementation?.registerCount
                ?: throw PatchException("Instagram's toast show() has no implementation")
            // show() takes no arguments, so `this` is the single parameter register
            // (parameters live in the highest registers) and v0 is free at entry.
            if (registerCount < 2) {
                throw PatchException("Instagram's toast show() has no free register")
            }

            addInstructionsWithLabels(
                0,
                """
                    invoke-static { }, $POPUPS->shouldSuppress()Z
                    move-result v0
                    if-eqz v0, :show
                    return-void
                    :show
                    nop
                """,
            )
        }
    }
}
