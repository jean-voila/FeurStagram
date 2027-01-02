package com.feurstagram.patches.shared

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

/** Helpers shared by the patches that read or write Instagram's bytecode. */

internal val Method.params get() = parameterTypes.map { it.toString() }

internal fun methodRef(reference: Any?) = reference as? MethodReference

/** The method this instruction calls, or null. */
internal fun Instruction.calledMethod() = methodRef((this as? ReferenceInstruction)?.reference)

/** FeurStagram's own classes: a rewrite of every call in the app must leave them alone. */
private const val OWN_CLASSES = "Lcom/feurstagram/"

/**
 * Hand every call in the app to a method that [matches] to [rewrite], with its
 * index, last one first so that indices stay valid whatever is inserted. Classes
 * with no such call are left untouched. Returns how many calls were rewritten.
 */
internal fun BytecodePatchContext.rewriteCalls(
    matches: (MethodReference) -> Boolean,
    rewrite: MutableMethod.(index: Int, call: MethodReference) -> Unit,
): Int {
    var count = 0
    classDefForEach classes@{ classDef ->
        if (classDef.type.startsWith(OWN_CLASSES)) return@classes
        val calls = classDef.methods.any { method ->
            method.implementation?.instructions?.any { it.calledMethod()?.let(matches) == true } == true
        }
        if (!calls) return@classes
        mutableClassDefBy(classDef).methods.filter { it.implementation != null }.forEach { method ->
            method.instructions.withIndex()
                .mapNotNull { (index, insn) -> insn.calledMethod()?.takeIf(matches)?.let { index to it } }
                .reversed()
                .forEach { (index, call) ->
                    method.rewrite(index, call)
                    count++
                }
        }
    }
    return count
}

/** Add a method (public by default) with the given smali body to an extension class. */
internal fun MutableClass.addBridge(
    name: String,
    parameters: List<String>,
    returnType: String,
    registers: Int,
    smali: String,
    accessFlags: Int = AccessFlags.PUBLIC.value,
) {
    methods.add(
        ImmutableMethod(
            type,
            name,
            parameters.map { ImmutableMethodParameter(it, null, null) },
            returnType,
            accessFlags,
            null,
            null,
            MutableMethodImplementation(registers),
        ).toMutable().apply { addInstructions(0, smali.trimIndent()) },
    )
}
