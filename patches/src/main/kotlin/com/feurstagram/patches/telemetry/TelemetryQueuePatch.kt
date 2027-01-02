package com.feurstagram.patches.telemetry

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.feurstagram.patches.shared.Constants.COMPATIBILITY_INSTAGRAM
import com.feurstagram.patches.shared.Constants.EXTENSION
import com.feurstagram.patches.shared.addBridge
import com.feurstagram.patches.shared.params
import com.feurstagram.patches.shared.rewriteCalls

private const val TELEMETRY = "Lcom/feurstagram/extension/Telemetry;"

// The Java face of Instagram's native event queue. JNI binds its methods by name,
// so the class and its methods are never obfuscated.
private const val EVENT_QUEUE = "Lcom/facebook/falco/fabric/FFSingletonJNILogger;"

/** The methods that put an event, or a batch of them, in the queue. */
private fun Method.queuesEvents() = name.startsWith("log") || name == "nativeEnqueueEvent"

/** The call that names the queue's folder, before anything opens it. */
private const val SET_FOLDER = "setBaseFilePath"

private fun bridgeName(native: String) = "feurstagram" + native.replaceFirstChar { it.uppercase() }

/**
 * Cancelling the analytics uploads leaves every event in Instagram's queue on disk,
 * which then grows without end and is read again and again (issues #204 and #234).
 * Each native method that queues events gets a twin that first asks
 * `Telemetry.dropsEvents()`, and every call in the app goes to the twin. The call
 * that sets the queue's folder is handled the same way, to empty what is left there.
 */
@Suppress("unused")
val telemetryQueuePatch = bytecodePatch(
    name = "Analytics queue",
    description = "With Block telemetry on, drops Instagram's analytics events before they are " +
        "written to disk, instead of letting them pile up waiting for an upload.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_INSTAGRAM)

    extendWith(EXTENSION)

    execute {
        val queue = mutableClassDefBy(EVENT_QUEUE)
        val natives = queue.methods.filter {
            AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" &&
                (it.queuesEvents() || it.name == SET_FOLDER)
        }.toList()
        if (natives.none { it.queuesEvents() }) throw PatchException("The event queue has no log method")
        if (natives.none { it.name == SET_FOLDER }) throw PatchException("The event queue's folder is set elsewhere")

        natives.forEach { native ->
            val width = native.params.sumOf { (if (it == "J" || it == "D") 2 else 1).toInt() }
            val original = "invoke-static/range { p0 .. p${width - 1} }, $EVENT_QUEUE->${native.name}" +
                "(${native.params.joinToString("")})V"
            queue.addBridge(
                bridgeName(native.name), native.params, "V", width + 1,
                if (native.name == SET_FOLDER) {
                    """
                        invoke-static/range { p0 .. p0 }, $TELEMETRY->onQueueFolder(Ljava/lang/String;)V
                        $original
                        return-void
                    """
                } else {
                    """
                        invoke-static { }, $TELEMETRY->dropsEvents()Z
                        move-result v0
                        if-nez v0, :dropped
                        $original
                        :dropped
                        return-void
                    """
                },
                AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
            )
        }

        val names = natives.map { it.name }.toSet()
        val rewritten = mutableSetOf<String>()
        rewriteCalls({ it.definingClass == EVENT_QUEUE && it.name in names }) rewrite@{ index, call ->
            if (definingClass == EVENT_QUEUE) return@rewrite // the twins themselves
            val insn = getInstruction(index)
            val registers = when (insn.opcode) {
                Opcode.INVOKE_STATIC -> (insn as FiveRegisterInstruction).let {
                    listOf(it.registerC, it.registerD, it.registerE, it.registerF, it.registerG)
                        .take(it.registerCount).joinToString { register -> "v$register" }
                }
                Opcode.INVOKE_STATIC_RANGE -> (insn as RegisterRangeInstruction).let {
                    "v${it.startRegister} .. v${it.startRegister + it.registerCount - 1}"
                }
                else -> throw PatchException("Unexpected call to ${call.name}: ${insn.opcode}")
            }
            replaceInstruction(
                index,
                "${insn.opcode.name} { $registers }, $EVENT_QUEUE->${bridgeName(call.name)}" +
                    "(${call.parameterTypes.joinToString("")})V",
            )
            rewritten += call.name
        }
        if (SET_FOLDER !in rewritten || rewritten.size < 2) throw PatchException("The event queue is no longer used")
    }
}
