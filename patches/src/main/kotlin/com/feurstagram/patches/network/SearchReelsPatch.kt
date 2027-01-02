package com.feurstagram.patches.network

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.feurstagram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.feurstagram.patches.shared.Constants.EXTENSION
import com.feurstagram.patches.shared.addBridge
import com.feurstagram.patches.shared.calledMethod
import com.feurstagram.patches.shared.params

private const val SEARCH = "Lcom/feurstagram/extension/SearchResults;"
private const val MEDIA_TYPE = "Lcom/instagram/model/mediatype/MediaType;"
private const val IMMUTABLE_LIST = "Lcom/google/common/collect/ImmutableList;"

// Lays the media of a results page out in rows; the recommendations under the last
// result go through it too, under this name.
private object SearchLayoutFingerprint : Fingerprint(
    returnType = "Ljava/util/List;",
    strings = listOf("end_of_serp_recommendation"),
    custom = { method, _ -> "Lcom/instagram/search/common/analytics/SearchContext;" in method.params },
)

/** Instagram reads a GraphQL field by the hash of its name. */
private fun field(name: String) = name.hashCode()

private fun Method.indexOfLiteral(value: Int) =
    implementation?.instructions?.indexOfFirst { (it as? NarrowLiteralInstruction)?.narrowLiteral == value } ?: -1

/**
 * Search results come over GraphQL by Instagram's native transport, which the
 * response filter never sees, and mix reels with accounts and posts (#238, #141). A
 * hashtag opens the same page (#179). Every reader of a page's media goes through one
 * getter of the response model, a no-argument method returning an ImmutableList:
 * the reels are taken out of what it returns.
 */
@Suppress("unused")
val searchReelsPatch = bytecodePatch(
    name = "Reels in search results",
    description = "Leaves reels out of search and hashtag results, gated on the Reels toggle.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)

    extendWith(EXTENSION)

    execute {
        val calls = SearchLayoutFingerprint.method.instructions.mapNotNull { insn ->
            insn.calledMethod()?.let { insn.opcode to it }
        }
        val list = calls.firstOrNull { (opcode, call) ->
            opcode == Opcode.INVOKE_VIRTUAL && call.returnType == IMMUTABLE_LIST && call.parameterTypes.isEmpty()
        }?.second ?: throw PatchException("Search layout no longer reads a list of media")

        // A result's media, and the helper class that reads it: the one with a static
        // (media)MediaType method. Its first call gives the media's field tree, and
        // the tree's string getter is the one its siblings read the id with.
        val (media, helpers) = calls.filter { (opcode, call) ->
            opcode == Opcode.INVOKE_STATIC && call.parameterTypes.size == 1 && call.parameterTypes[0].startsWith("LX/")
        }.firstNotNullOfOrNull { (_, call) ->
            val type = call.parameterTypes[0].toString()
            val methods = classDefByOrNull(call.definingClass)?.methods?.filter { it.params == listOf(type) }.orEmpty()
            if (methods.any { it.returnType == MEDIA_TYPE }) type to methods else null
        } ?: throw PatchException("Search media is read elsewhere")
        val typeReader = helpers.single { it.returnType == MEDIA_TYPE }
        if (typeReader.indexOfLiteral(field("media_type")) < 0) throw PatchException("Search media is not read by field hash")
        val tree = typeReader.implementation!!.instructions.firstNotNullOfOrNull { it.calledMethod() }
            ?.takeIf { it.parameterTypes.map(CharSequence::toString) == listOf(media) }
            ?: throw PatchException("Search media has no field tree")
        val getter = helpers.filter { it.returnType == "Ljava/lang/String;" }.firstNotNullOfOrNull { method ->
            val at = method.indexOfLiteral(field("id"))
            if (at < 0) null else method.implementation!!.instructions.drop(at).firstNotNullOfOrNull {
                it.calledMethod()?.takeIf { call ->
                    call.definingClass == tree.returnType && call.returnType == "Ljava/lang/String;" &&
                        call.parameterTypes.map(CharSequence::toString) == listOf("I")
                }
            }
        } ?: throw PatchException("Search media strings are read differently")
        val mediaOfResult = calls.firstOrNull { (opcode, call) ->
            opcode == Opcode.INVOKE_VIRTUAL && call.returnType == media && call.parameterTypes.isEmpty()
        }?.second ?: throw PatchException("Search results no longer wrap a media")

        mutableClassDefBy(SEARCH).apply {
            val stub = methods.single { it.name == "productType" }
            methods.remove(stub)
            addBridge(
                stub.name, stub.params, stub.returnType, registers = 2,
                """
                    check-cast p0, ${mediaOfResult.definingClass}
                    invoke-virtual { p0 }, $mediaOfResult
                    move-result-object p0
                    if-eqz p0, :none
                    invoke-static { p0 }, $tree
                    move-result-object p0
                    const v0, ${field("product_type")}
                    invoke-interface { p0, v0 }, $getter
                    move-result-object p0
                    :none
                    return-object p0
                """,
                stub.accessFlags,
            )
        }

        mutableClassDefBy(list.definingClass).methods.single { it.name == list.name && it.params.isEmpty() }.apply {
            instructions.withIndex().filter { it.value.opcode == Opcode.RETURN_OBJECT }
                .map { it.index to (it.value as OneRegisterInstruction).registerA }.reversed()
                .forEach { (index, result) ->
                    addInstructions(
                        index,
                        """
                            invoke-static/range { v$result .. v$result }, $SEARCH->withoutReels(Ljava/util/List;)Ljava/util/List;
                            move-result-object v$result
                            invoke-static/range { v$result .. v$result }, $IMMUTABLE_LIST->copyOf(Ljava/util/Collection;)$IMMUTABLE_LIST
                            move-result-object v$result
                        """,
                    )
                }
        }
    }
}
