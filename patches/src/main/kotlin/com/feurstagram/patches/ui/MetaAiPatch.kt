package com.feurstagram.patches.ui

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.feurstagram.patches.shared.addBridge
import com.feurstagram.patches.quoicouview.igAdapterApply
import com.feurstagram.patches.quoicouview.igListModelType
import com.feurstagram.patches.quoicouview.isListModel
import com.feurstagram.patches.shared.methodRef
import com.feurstagram.patches.shared.params
import com.feurstagram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.feurstagram.patches.shared.Constants.EXTENSION

private const val META_AI = "Lcom/feurstagram/extension/MetaAi;"
private const val AI_RESPONSE = "Lcom/instagram/model/direct/DirectSearchMetaAIResponse;"
private const val MESSAGE_THREAD = "Lcom/instagram/model/direct/DirectMessageSearchThread;"
private const val SEARCH_CONTROLLER = "Lcom/instagram/ui/widget/search/SearchController;"

// The row definition of Meta AI's answer above the search results counts the
// rows it creates under this name.
internal object MetaAiAnswerDefinitionFingerprint : Fingerprint(
    strings = listOf("MetaAIHCMDefinitionCreationCount"),
)

// The enum of the Messages search's sections, by its constants' names.
private object SearchSectionFingerprint : Fingerprint(
    name = "<clinit>",
    strings = listOf("AI_AGENTS", "META_AI_PROMPTS", "INBOX_RECENT"),
)

@Suppress("unused")
val metaAiPatch = bytecodePatch(
    name = "Meta AI",
    description = "Lets the AI block take Meta AI out of search: its answer above the search " +
        "results, its section in the Messages search, its mention in the Messages search bar and " +
        "the Meta AI button in the search bar.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)

    extendWith(EXTENSION)

    execute {
        // The definition names the class of the rows it draws: its model.
        val definition = classDefBy(MetaAiAnswerDefinitionFingerprint.classDef.type)
        val answerModel = definition.methods.filter {
            it.params.isEmpty() && it.returnType == "Ljava/lang/Class;"
        }.firstNotNullOfOrNull { method ->
            method.implementation?.instructions?.firstNotNullOfOrNull {
                ((it as? ReferenceInstruction)?.reference as? TypeReference)
                    ?.takeIf { _ -> it.opcode == Opcode.CONST_CLASS }?.type
            }
        } ?: throw PatchException("Meta AI answer definition no longer names its model")
        if (!isListModel(answerModel, igListModelType())) {
            throw PatchException("Meta AI answer model is not a list model")
        }

        mutableClassDefBy(META_AI).apply {
            val stub = methods.singleOrNull {
                it.name == "isAnswerRow" && it.params == listOf("Ljava/lang/Object;") && it.returnType == "Z"
            } ?: throw PatchException("Extension has no isAnswerRow(Object) stub")
            methods.remove(stub)
            addBridge(
                "isAnswerRow", listOf("Ljava/lang/Object;"), "Z", registers = 2,
                """
                    instance-of v0, p0, $answerModel
                    return v0
                """,
                stub.accessFlags,
            )

            // A section's header is the list model that holds the section.
            val section = SearchSectionFingerprint.classDef.type
            val headers = mutableListOf<FieldReference>()
            classDefForEach { cls ->
                cls.fields.singleOrNull { it.type == section && !AccessFlags.STATIC.isSet(it.accessFlags) }
                    ?.takeIf { isListModel(cls.type, igListModelType()) }?.let { headers += it }
            }
            val header = headers.singleOrNull()
                ?: throw PatchException("Expected one Messages search header, found ${headers.size}")
            val opened = methods.single { it.name == "sectionOpenedBy" }
            methods.remove(opened)
            addBridge(
                opened.name, opened.params, opened.returnType, registers = 2,
                """
                    instance-of v0, p0, ${header.definingClass}
                    if-eqz v0, :other
                    check-cast p0, ${header.definingClass}
                    iget-object p0, p0, $header
                    if-eqz p0, :other
                    invoke-virtual { p0 }, Ljava/lang/Enum;->name()Ljava/lang/String;
                    move-result-object p0
                    return-object p0
                    :other
                    const/4 p0, 0x0
                    return-object p0
                """,
                opened.accessFlags,
            )
        }

        igAdapterApply().addInstructions(
            0,
            "invoke-static { p1 }, $META_AI->onListUpdate(Ljava/lang/Object;)V",
        )

        // --- Messages search: the "Ask Meta AI" section ---------------------------------
        // The results are sorted into sections by one static method, which tells
        // Meta AI's answer and the message threads apart by type. Its list of
        // results loses Meta AI's answer and prompts on the way in.
        val sorters = mutableListOf<Pair<String, String>>()
        classDefForEach { cls ->
            if (cls.type.startsWith("Lcom/feurstagram/")) return@classDefForEach
            cls.methods.forEach { method ->
                if (!AccessFlags.STATIC.isSet(method.accessFlags) || "Ljava/util/List;" !in method.params) return@forEach
                val types = method.implementation?.instructions?.mapNotNull {
                    ((it as? ReferenceInstruction)?.reference as? TypeReference)
                        ?.takeIf { _ -> it.opcode == Opcode.INSTANCE_OF }?.type
                }?.toSet() ?: return@forEach
                if (AI_RESPONSE in types && MESSAGE_THREAD in types) sorters += cls.type to method.name
            }
        }
        val (sorterClass, sorterName) = sorters.singleOrNull()
            ?: throw PatchException("Expected one Messages search sorter, found ${sorters.size}")
        mutableClassDefBy(sorterClass).methods.single {
            it.name == sorterName && "Ljava/util/List;" in it.params && AccessFlags.STATIC.isSet(it.accessFlags)
        }.apply {
            // Static: p0 is the first parameter, and none of them is wide.
            if (params.any { it == "J" || it == "D" }) throw PatchException("Messages search sorter takes a wide parameter")
            val list = "p" + params.indexOf("Ljava/util/List;")
            addInstructions(
                0,
                """
                    invoke-static/range { $list .. $list }, $META_AI->withoutSearchResults(Ljava/util/List;)Ljava/util/List;
                    move-result-object $list
                """,
            )
        }

        // --- Messages search bar: its hint --------------------------------------------
        // The bar is drawn with Compose under the test tag "search_row". Its state
        // holds either a list of hints, shown in turn and each made a string by a
        // call taking the Resources, or a single hint, a string resource read from
        // the state's int field. Either string is swapped once made.
        var hints = 0
        classDefForEach { cls ->
            if (cls.type.startsWith("Lcom/feurstagram/")) return@classDefForEach
            val tagged = cls.methods.any { method ->
                method.implementation?.instructions?.any {
                    ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == "search_row"
                } == true
            }
            if (!tagged) return@classDefForEach
            mutableClassDefBy(cls.type).methods.forEach { method ->
                if (method.implementation == null) return@forEach
                // States of the bar: parameter types holding a list of hints.
                val states = method.params.filter { type ->
                    type.startsWith("L") && !type.startsWith("Ljava/") && !type.startsWith("Landroid/") &&
                        classDefByOrNull(type)?.fields?.any { it.type == "Ljava/util/List;" } == true
                }.toSet()
                val instructions = method.instructions.toList()
                // A single hint is read where the list of hints is checked first.
                val readsHints = instructions.any {
                    it.opcode == Opcode.IGET_OBJECT &&
                        ((it as ReferenceInstruction).reference as? FieldReference)
                            ?.let { ref -> ref.definingClass in states && ref.type == "Ljava/util/List;" } == true
                }
                val made = instructions.withIndex().filter { (at, it) ->
                    if (it.opcode != Opcode.INVOKE_STATIC) return@filter false
                    val ref = methodRef((it as ReferenceInstruction).reference) ?: return@filter false
                    if (ref.returnType != "Ljava/lang/String;" || ref.parameterTypes.size != 2) return@filter false
                    val first = ref.parameterTypes[0].toString()
                    val second = ref.parameterTypes[1].toString()
                    if (first == "Landroid/content/res/Resources;") return@filter true
                    // A single hint: the int read from the state just before.
                    val read = instructions.getOrNull(at - 1)
                    readsHints && second == "I" && read?.opcode == Opcode.IGET &&
                        ((read as ReferenceInstruction).reference as? FieldReference)
                            ?.definingClass in states &&
                        (read as OneRegisterInstruction).registerA == (it as FiveRegisterInstruction).registerD
                }
                made.reversed().forEach { (at, _) ->
                    val result = instructions.getOrNull(at + 1)
                    if (result?.opcode != Opcode.MOVE_RESULT_OBJECT) throw PatchException("Search bar hint is not kept")
                    val hint = (result as OneRegisterInstruction).registerA
                    method.addInstructions(
                        at + 2,
                        """
                            invoke-static/range { v$hint .. v$hint }, $META_AI->searchBarHint(Ljava/lang/String;)Ljava/lang/String;
                            move-result-object v$hint
                        """,
                    )
                    hints++
                }
            }
        }
        if (hints < 2) throw PatchException("Messages search bar hints not found ($hints)")

        // --- Search bar: its Meta AI button --------------------------------------------
        // The search controller builds its bar, puts the Meta AI button in place of
        // the search glyph, then adds the bar to the screen: the bar goes by the
        // extension first, which gives the button back the glyph's icon.
        var bars = 0
        mutableClassDefBy(SEARCH_CONTROLLER).methods.filter { it.name == "<init>" && it.implementation != null }.forEach { init ->
            val adds = init.instructions.filter {
                it.opcode == Opcode.INVOKE_VIRTUAL && methodRef((it as ReferenceInstruction).reference)?.let { ref ->
                    ref.name == "addView" && ref.definingClass == "Landroid/view/ViewGroup;" &&
                        ref.parameterTypes.map(CharSequence::toString) == listOf("Landroid/view/View;")
                } == true
            }
            adds.reversed().forEach { add ->
                val bar = (add as FiveRegisterInstruction).registerD
                init.addInstructions(
                    add.location.index,
                    "invoke-static/range { v$bar .. v$bar }, $META_AI->plainSearchIcon(Landroid/view/View;)V",
                )
                bars++
            }
        }
        if (bars == 0) throw PatchException("Search controller no longer adds its bar")
    }
}
