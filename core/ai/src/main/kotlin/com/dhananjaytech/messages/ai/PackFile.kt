package com.dhananjaytech.messages.ai

import com.dhananjaytech.messages.intel.ModelDirection
import com.dhananjaytech.messages.intel.ModelMoney
import com.dhananjaytech.messages.intel.ModelReading
import com.dhananjaytech.messages.intel.ModelRole
import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Everything of a model pack but the model itself. The build makes `pack.bin` from the pack (`ModelPack.kt` in build-logic). */
internal class PackFile(
    val version: String,
    val modelBytes: Int,
    val modelSha256: ByteArray,
    val limits: Limits,
    val pieces: Pieces,
) {
    /** Temperatures and limits of labels.json. Each array of a head has "alone" and "over_rules" for its labels in turn; [veto] has one number for each state of the money. For the last ten see [ModelReading]. */
    class Limits(
        val kindTemperature: Float, val moneyTemperature: Float, val directionTemperature: Float, val roleTemperature: Float,
        val kind: FloatArray, val money: FloatArray, val direction: FloatArray, val roles: FloatArray, val veto: FloatArray,
        val scamAlone: Float = 0.97f, val payAlone: Float = 0.95f, val unscam: Float = 2f, val payBare: Float = 2f,
        val scamPhone: Float = scamAlone, val scamNew: Float = scamAlone, val scamKnown: Float = 2f, val payWay: Float = payAlone, val payProof: Float = 2f, val payDoubt: Float = 0f,
    )

    companion object {
        private const val MAGIC = 0x30314d53
        /** The version of `ml/v10/CONTRACT.md` that this code follows. */
        private const val CONTRACT = 3

        /** Only the version, from the beginning of the file. Throws as [read] does. */
        fun version(file: InputStream): String {
            fun next(size: Int): ByteBuffer { val part = ByteArray(size); DataInputStream(file).readFully(part); return ByteBuffer.wrap(part).order(ByteOrder.LITTLE_ENDIAN) }
            val head = next(12)
            require(head.getInt() == MAGIC && head.getInt() == CONTRACT) { "The pack is for another version of the app" }
            next(32)
            return String(next(next(4).getInt().also { require(it in 1..200) }).array())
        }

        /** Reads from the position of [file]. Throws when it is not a pack for this version of the app. */
        fun read(file: ByteBuffer): PackFile {
            val from = file.order(ByteOrder.LITTLE_ENDIAN)
            require(from.getInt() == MAGIC && from.getInt() == CONTRACT) { "The pack is for another version of the app" }
            val modelBytes = from.getInt()
            val sha = ByteArray(32).also(from::get)
            val version = from.getInt().let { size -> String(ByteArray((size + 3) / 4 * 4).also(from::get), 0, size) }
            val temperature = from.floats(4)
            val limits = Limits(
                temperature[0], temperature[1], temperature[2], temperature[3],
                kind = from.floats(2 * Reading.KINDS.size), money = from.floats(2 * ModelMoney.entries.size),
                direction = from.floats(2 * ModelDirection.entries.size), roles = from.floats(2 * ModelRole.entries.size),
                veto = from.floats(ModelMoney.entries.size),
                scamAlone = from.getFloat(), payAlone = from.getFloat(), unscam = from.getFloat(), payBare = from.getFloat(),
                scamPhone = from.getFloat(), scamNew = from.getFloat(), scamKnown = from.getFloat(), payWay = from.getFloat(), payProof = from.getFloat(), payDoubt = from.getFloat(),
            )
            val pieceCount = from.getInt()
            val single = from.table()
            val bytes = from.ints(256)
            val ranks = from.table()
            return PackFile(version, modelBytes, sha, limits, Pieces(pieceCount, single, bytes, ranks, results = from.ints(from.getInt())))
        }

        private fun ByteBuffer.floats(count: Int) = FloatArray(count) { getFloat() }
        /** One copy of the whole block, so 24,000 pieces do not cost 24,000 steps. */
        private fun ByteBuffer.ints(count: Int) = IntArray(count).also { asIntBuffer().get(it); position(position() + 4 * count) }
        private fun ByteBuffer.table(): Table { val size = getInt(); return Table(ints(size), ints(size)) }
    }
}
