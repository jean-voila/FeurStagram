package com.feurstagram.patches.shared

import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/**
 * The field of Instagram's media model that its JSON writer stores under [name].
 *
 * The model is obfuscated since Instagram 458, but its writer still reads each field
 * just before writing it under its server name, so the names lead to the fields.
 * Instagram 460 split the writer into several static (generator, model, int)V
 * methods of one class: whichever holds the name is used.
 */
internal fun BytecodePatchContext.mediaFieldWrittenAs(name: String, type: String): FieldReference {
    val fields = mutableSetOf<Pair<String, String>>()
    var found: FieldReference? = null
    classDefForEach { classDef ->
        classDef.methods.forEach writers@{ method ->
            val params = method.params
            if (method.returnType != "V" || params.size != 3 || params[2] != "I") return@writers
            val code = method.implementation?.instructions?.toList() ?: return@writers
            fun string(at: Int) = ((code[at] as? ReferenceInstruction)?.reference as? StringReference)?.string
            code.indices.filter { string(it) == name }.forEach { at ->
                (at - 1 downTo maxOf(0, at - 4)).firstNotNullOfOrNull { i ->
                    ((code[i] as? ReferenceInstruction)?.reference as? FieldReference)?.takeIf {
                        code[i].opcode == Opcode.IGET_OBJECT && it.definingClass == params[1] && it.type == type
                    }
                }?.let {
                    found = it
                    fields += it.definingClass to it.name
                }
            }
        }
    }
    if (fields.size != 1) throw PatchException("Expected one media field \"$name\", found ${fields.size}")
    return found!!
}
