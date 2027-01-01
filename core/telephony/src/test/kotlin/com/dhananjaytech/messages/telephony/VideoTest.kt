package com.dhananjaytech.messages.telephony

import com.dhananjaytech.messages.telephony.mms.VideoCleaner
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The place in a video. The files are made up here: only boxes, no picture. */
class VideoTest {
    private fun text(value: String) = value.toByteArray(Charsets.ISO_8859_1)
    private fun number(value: Int) = ByteBuffer.allocate(4).putInt(value).array()
    private fun box(type: ByteArray, vararg inside: ByteArray): ByteArray {
        val body = inside.fold(ByteArray(0)) { all, part -> all + part }
        return number(body.size + 8) + type + body
    }
    private fun box(type: String, vararg inside: ByteArray) = box(text(type), *inside)
    private fun data(value: String, kind: Int = 1) = box("data", number(kind), number(0), text(value))
    private fun keys(vararg names: String) = box("keys", number(0), number(names.size), *names.map { box("mdta", text(it)) }.toTypedArray())

    private val place = "+18.5204+073.8567/"
    private val start = box("ftyp", text("mp42"), number(0))
    private val film = box("mdat", ByteArray(40) { (it * 7).toByte() })
    private val hdlr = box("hdlr", ByteArray(24))
    private val android = box("\u00A9xyz", byteArrayOf(0, 18, 0x15, 0xC7.toByte()), text(place))
    private val old3gp = box("loci", number(0), byteArrayOf(0x15, 0xC7.toByte()), text("Pune\u0000"), ByteArray(13) { 9 })
    private fun apple(vararg version: ByteArray) = box(
        "meta", *version, hdlr, keys("com.apple.quicktime.make", "com.apple.quicktime.location.ISO6709", "com.apple.quicktime.location.accuracy.horizontal"),
        box("ilst", box(number(1), data("Apple")), box(number(2), data(place)), box(number(3), data("9.87", kind = 23))),
    )

    /** What [clean] makes of it: same length, no place, and nothing else is different. */
    private fun cleaned(file: ByteArray, vararg gone: ByteArray): ByteArray {
        val after = file.clone().also(VideoCleaner::clean)
        assertEquals(file.size, after.size)
        val touched = gone.flatMap { part -> file.positionOf(part).let { it until it + part.size } }.toSet()
        for (i in file.indices) if (i !in touched) assertEquals(file[i], after[i], "byte $i")
        assertFalse("18.52" in String(after, Charsets.ISO_8859_1))
        return after
    }

    private fun ByteArray.positionOf(part: ByteArray): Int = String(this, Charsets.ISO_8859_1).indexOf(String(part, Charsets.ISO_8859_1)).also { assertTrue(it >= 0) }

    @Test fun `Android and 3GP - the box becomes free space`() {
        val file = start + film + box("moov", box("mvhd", ByteArray(20)), box("trak", box("udta", old3gp)), box("udta", box("name", text("Beach")), android, ByteArray(4)))
        val after = cleaned(file, android, old3gp)
        assertContentEquals(android.size.let(::number) + text("free") + ByteArray(android.size - 8), after.copyOfRange(file.positionOf(android), file.positionOf(android) + android.size))
        assertFalse("Pune" in String(after, Charsets.ISO_8859_1))
        assertTrue("Beach" in String(after, Charsets.ISO_8859_1))
    }

    @Test fun `Apple - the value is blank, the list stays in order`() {
        for (meta in listOf(apple(), apple(number(0)))) {
            val after = cleaned(start + box("moov", meta) + film, text(place), text("9.87"))
            assertTrue("Apple" in String(after, Charsets.ISO_8859_1))
        }
        cleaned(start + film + box("moov", box("udta", box("meta", number(0), hdlr, box("ilst", box("\u00A9xyz", data(place)))))), text(place))
    }

    @Test fun `long sizes, and a last box up to the end of the file`() {
        val long = number(1) + text("mdat") + number(0) + number(16 + 5) + ByteArray(5) { 3 }
        val moov = box("moov", box("udta", android))
        cleaned(start + long + moov, android)
        cleaned(start + moov + number(0) + text("mdat") + ByteArray(9) { 5 }, android)
    }

    @Test fun `whatever is not in order stays as it is`() {
        val good = start + box("moov", box("udta", android), apple()) + film
        val broken = listOf(
            good.copyOf(good.size - 1),
            good + byteArrayOf(1, 2, 3),
            start + box("moov", box("udta", android), number(500) + text("trak")),
            start + box("moov", box("udta", android), box("meta", hdlr, box("keys", number(0), number(Int.MAX_VALUE)))),
            start + number(1) + text("moov") + number(-1) + number(-1) + android,
            text("BEGIN:VCARD\nGEO:18.5204;73.8567\nEND:VCARD"), ByteArray(0), ByteArray(3), ByteArray(64),
        )
        for ((i, file) in broken.withIndex()) assertContentEquals(file, file.clone().also(VideoCleaner::clean), "file $i")
    }
}
