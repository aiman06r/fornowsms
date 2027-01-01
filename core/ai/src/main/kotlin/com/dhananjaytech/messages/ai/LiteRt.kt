package com.dhananjaytech.messages.ai

import android.content.res.AssetManager
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.TensorBuffer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The model in LiteRT, on one thread of the processor: part 3 of `ml/v10/CONTRACT.md`. Messages are read side by side
 * by several engines, not one message by several threads: the model is too small for that.
 *
 * `CompiledModel` is the interface that Google recommends, and the only one in Kotlin that can use XNNPACK's weight cache
 * ([weights]). From a [model] file the memory is mapped; from the assets LiteRT copies the whole model into memory.
 */
internal class LiteRt(assets: AssetManager, name: String, model: File?, weights: File?) : Engine {
    private val compiled = CompiledModel.Options(Accelerator.CPU)
        .apply { cpuOptions = CompiledModel.CpuOptions(numThreads = 1, xnnPackWeightCachePath = weights?.path) }
        .let { if (model != null) CompiledModel.create(model.path, it) else CompiledModel.create(assets, name, it) }

    /** One of the three lengths, with buffers that every message uses again. */
    private inner class Signature(private val length: Int) : AutoCloseable {
        private val name = "len$length"
        private val ids = memory(length)
        private val inputs = mapOf("ids" to compiled.createInputBuffer("ids", name))
        private val outputs = listOf("kind", "money", "direction", "roles").associateWith { compiled.createOutputBuffer(it, name) }
        private val roles = memory(length * Scores.CLASSES)
        private val answers = memory(Reading.KINDS.size)

        fun run(text: Encoded, out: Scores) {
            ids.asIntBuffer().put(text.ids, 0, length)
            inputs.getValue("ids").write(ids)
            compiled.run(inputs, outputs, name)
            read("kind", answers, out.kind, out.kind.size)
            read("money", answers, out.money, out.money.size)
            read("direction", answers, out.direction, out.direction.size)
            read("roles", roles, out.roles, text.size * Scores.CLASSES)
        }

        private fun read(output: String, memory: ByteBuffer, to: FloatArray, count: Int) {
            memory.limit(4 * count)
            outputs.getValue(output).read(memory)
            memory.asFloatBuffer().get(to, 0, count)
        }

        override fun close() = (inputs.values + outputs.values).forEach(TensorBuffer::close)
    }

    private val signatures = HashMap<Int, Signature>()

    override fun run(text: Encoded, out: Scores) = signatures.getOrPut(text.length) { Signature(text.length) }.run(text, out)

    override fun close() {
        signatures.values.forEach { it.close() }
        compiled.close()
    }

    private companion object { fun memory(numbers: Int): ByteBuffer = ByteBuffer.allocateDirect(4 * numbers).order(ByteOrder.nativeOrder()) }
}
