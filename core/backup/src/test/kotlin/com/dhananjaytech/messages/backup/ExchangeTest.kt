package com.dhananjaytech.messages.backup

import com.dhananjaytech.messages.backup.exchange.CsvExport
import com.dhananjaytech.messages.backup.exchange.CsvImport
import com.dhananjaytech.messages.backup.exchange.SettingsFile
import com.dhananjaytech.messages.backup.exchange.ThemeFile
import com.dhananjaytech.messages.backup.exchange.XmlExport
import com.dhananjaytech.messages.backup.exchange.csvField
import com.dhananjaytech.messages.backup.exchange.importFeed
import com.dhananjaytech.messages.backup.store.MessageKey
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import com.dhananjaytech.messages.model.settings.FontChoice
import com.dhananjaytech.messages.model.settings.LookPreset
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.MotionSettings
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.time.ZoneId
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExchangeTest {
    @get:Rule val temp = TemporaryFolder()

    private suspend fun import(bytes: ByteArray) = Collected().also { importFeed(temp.root.resolve("parts")) { bytes.inputStream() }.read(it) }
    private suspend fun import(xml: String) = import(xml.toByteArray())
    private fun smses(content: String) = "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>\n<!--File Created By SMS Backup & Restore v10-->\n<?xml-stylesheet type=\"text/xsl\" href=\"sms.xsl\"?>\n<smses count=\"1\" backup_set=\"x\">\n$content\n</smses>"

    @Test fun `reads a file as SMS Backup and Restore writes it`() = runBlocking {
        val data = picture(10_001)
        val read = import(
            smses(
                """<sms protocol="0" address="VM-TESTBK-S" date="1700000000123" type="1" subject="null" body="Rs.500 &amp; more &#55357;&#56832; नमस्ते&#10;line 2 &lt;b&gt;" toa="null" sc_toa="null" service_center="+919000000000" read="0" status="-1" locked="1" date_sent="1700000000000" sub_id="2" readable_date="14 Nov 2023" contact_name="(Unknown)" />
                <sms address="+919000012345" date="1700000001000" type="3" body="a draft" read="1" />
                <sms address="+919000012345" date="1700000002000" type="2" body="raw emoji 🙏🏽 and 'quotes'" read="1"></sms>
                <mms date="1710000000000" ct_t="application/vnd.wap.multipart.related" msg_box="1" address="+919000012345~+919000054321" sub="null" read="1" m_id="abc" m_type="132" tr_id="proto:xyz" date_sent="1709999999" text_only="0">
                  <parts>
                    <part seq="-1" ct="application/smil" name="null" chset="null" cd="null" fn="null" cid="&lt;smil&gt;" cl="smil.xml" text="&lt;smil/&gt;" />
                    <part seq="0" ct="image/jpeg" name="a.jpg" chset="null" cid="&lt;a&gt;" cl="a.jpg" text="null" data="${Base64.getMimeEncoder().encodeToString(data)}" />
                    <part seq="1" ct="text/plain" chset="106" text="See this &#55357;&#56842;" />
                  </parts>
                  <addrs><addr address="+919000012345" type="137" charset="106" /><addr address="insert-address-token" type="151" charset="106" /></addrs>
                </mms>
                <mms date="1710000000000" msg_box="1" m_type="134" address="x"><parts/><addrs/></mms>""",
            ),
        )
        assertEquals(listOf("Rs.500 & more 😀 नमस्ते\nline 2 <b>", "raw emoji 🙏🏽 and 'quotes'"), read.sms.map { it.body })
        val first = read.sms[0]
        assertEquals(listOf("VM-TESTBK-S", 1_700_000_000_123, false, true, "+919000000000", null, 2), listOf(first.address, first.date, first.read, first.locked, first.serviceCenter, first.subject, first.subId))
        val (mms, files) = read.mms.single()
        assertEquals(listOf("+919000012345", "+919000054321"), mms.recipients)
        assertEquals(listOf("<smil/>", null, "See this 😊"), mms.parts.map { it.text })
        assertEquals(1_709_999_999_000, mms.dateSent)
        assertEquals("imported-xyz", mms.transactionId)
        assertContentEquals(data, files.single())
        assertEquals(2, read.skipped) // the draft and the delivery report
        assertTrue(temp.root.resolve("parts").listFiles()!!.isEmpty())
    }

    @Test fun `our XML export comes back the same, also zipped`() = runBlocking {
        val phone = FakePhone().apply {
            INDIAN.forEachIndexed { i, text -> store.add(sms(i, text)) }
            store.add(sms(20, "tab\tcr\r\nend"))
            store.add(mms(1, "फोटो 😀"), picture(70_000))
        }
        val xml = ByteArrayOutputStream().also { XmlExport(phone.store, pictures = true).write(it) }.toByteArray()
        val zipped = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { it.putNextEntry(ZipEntry("sms-20261220.xml")); it.write(xml); it.closeEntry() } }.toByteArray()
        for (file in listOf(xml, zipped, byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + xml)) {
            val read = import(file)
            assertEquals(phone.store.sms.values.map { it.copy(protocol = null) }, read.sms.map { it.copy(protocol = null) })
            assertEquals(phone.store.mms.values.single().addresses, read.mms.single().first.addresses)
            assertEquals("फोटो 😀", read.mms.single().first.parts[0].text)
            assertContentEquals(picture(70_000), read.mms.single().second.single())
        }
        // A normal XML parser agrees that it is correct XML.
        javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.inputStream())
        assertEquals(phone.store.sms.size, import(phone.write()).sms.size) // our own backup is accepted too
    }

    @Test fun `entities cannot grow, read files or go online`() = runBlocking {
        val row = """<sms address="1" date="1" type="1" body="%s" />"""
        val attacks = listOf(
            "<?xml version=\"1.0\"?><!DOCTYPE smses [<!ENTITY a \"ha\"><!ENTITY b \"&a;&a;&a;&a;\">]><smses>${row.format("&b;")}</smses>",
            "<!DOCTYPE smses [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><smses>${row.format("&x;")}</smses>",
            "<!DOCTYPE smses SYSTEM \"http://127.0.0.1/x.dtd\"><smses></smses>",
            smses(row.format("&x;")), smses(row.format("&#9999999999;")), smses(row.format("&" + "a".repeat(1000))),
        )
        for (attack in attacks) assertEquals(BackupProblem.BAD_FILE, problemOf { import(attack) }, attack.take(60))
    }

    @Test fun `broken XML files are refused`() = runBlocking {
        val good = smses("<sms address=\"1\" date=\"1\" type=\"1\" body=\"x\" />\n<mms date=\"1\" msg_box=\"1\"><parts><part ct=\"image/png\" data=\"AAAA\" /></parts></mms>")
        for (cut in 1 until good.length) assertNotNull(problemOf { import(good.take(cut)) }, "cut at $cut")
        for (bad in listOf("<html><body/></html>", "<calls count=\"1\"></calls>", smses("<sms address=\"1\"></mms>"), "<a>".repeat(5_000), smses("<mms date=\"1\" msg_box=\"1\"><parts><part data=\"%%%\"/></parts></mms>"))) {
            assertEquals(BackupProblem.BAD_FILE, problemOf { import(bad) }, bad.take(40))
        }
        assertTrue(temp.root.resolve("parts").listFiles().orEmpty().isEmpty())
    }

    @Test fun `half an emoji stays exactly, a forbidden character becomes harmless`() = runBlocking {
        assertEquals("a\uD83Db\uFFFD", import(smses("<sms address=\"1\" date=\"1\" type=\"1\" body=\"a&#55357;b&#0;\" />")).sms.single().body)
    }

    @Test fun `a CSV cell can never start a formula`() {
        for (text in listOf("=HYPERLINK(\"http://x\")", "+1+1", "-2+3", "@SUM(A1)", "\t=1", "\r=1", "\n=1", "＝1", "'=1")) {
            assertTrue(csvField(text).removePrefix("\"").startsWith("'"), text)
        }
        assertEquals("Hello", csvField("Hello"))
        assertEquals("\"a,\"\"b\"\"\"", csvField("a,\"b\""))
    }

    @Test fun `our CSV export comes back the same`() = runBlocking {
        val phone = FakePhone().apply {
            (INDIAN + listOf("=1+1", "'quoted'", "'=x", "", "a,b\r\nc", "\"")).forEachIndexed { i, text -> store.add(sms(i, text, type = 1 + i % 2)) }
            store.add(mms(1), picture(10))
        }
        val csv = ByteArrayOutputStream().also { CsvExport(phone.store, ZoneId.of("Asia/Kolkata")).write(it) }.toByteArray()
        assertTrue(String(csv).contains("2023-11-15T03:43:20+05:30,received"))
        val read = import(csv)
        assertEquals(phone.store.sms.values.map { listOf(it.address, it.body, it.date, it.type) }, read.sms.map { listOf(it.address, it.body, it.date, it.type) })
        assertEquals(1, read.skipped)
        assertEquals(BackupProblem.BAD_FILE, problemOf { CsvImport { "name,phone\r\nx,1\r\n".byteInputStream() }.read(Collected()) })
        assertEquals(BackupProblem.BAD_FILE, problemOf { import(csv.copyOf(csv.size - 12)) })
    }

    @Test fun `a theme file holds the look and nothing private`() {
        val look = LookSettings(accent = 0xFF112233.toInt(), font = FontChoice.MONO, chatWallpaper = ChatWallpaper.Photo("content://photos/my-family.jpg"))
        val file = ThemeFile.encode(look)
        assertFalse(file.contains("family"))
        assertEquals(look.copy(chatWallpaper = ChatWallpaper.None, preset = LookPreset.CUSTOM), ThemeFile.decode(file))
    }

    @Test fun `a prepared theme file cannot break the app`() {
        val wild = ThemeFile.encode(LookSettings(textScale = 500f, previewLines = 99, glass = -3f, motion = MotionSettings(speed = 0f)))
        assertEquals(listOf(2f, 3, 0f, 0.25f), ThemeFile.decode(wild)!!.run { listOf(textScale, previewLines, glass, motion.speed) })
        for (bad in listOf("", "[]", "{}", "{\"format\":5}", "{\"format\":\"messages-theme\",\"version\":2,\"look\":{}}", "{\"format\":\"messages-theme\",\"version\":1}", "x".repeat(70_000), "[".repeat(60_000))) {
            assertNull(ThemeFile.decode(bad), bad.take(40))
        }
    }

    @Test fun `a settings file is told apart from other files`() {
        assertEquals(mapOf("rules" to "[]"), SettingsFile.decode(SettingsFile.encode(mapOf("rules" to "[]"))))
        assertNull(SettingsFile.decode(ThemeFile.encode(LookSettings())))
        assertNull(SettingsFile.decode("hello"))
    }

    @Test fun `characters that a file format cannot carry do not double a message`() = runBlocking {
        val texts = listOf("Pay\u000CNow", "bell\u0007", "a\uD83Db", "x\uFFFEy")
        val phone = FakePhone().apply { texts.forEachIndexed { i, text -> store.add(sms(i, text)) } }
        val keys = phone.store.sms.values.map(MessageKey::of)
        val xml = ByteArrayOutputStream().also { XmlExport(phone.store, pictures = true).write(it) }.toByteArray()
        assertEquals(keys, import(xml).sms.map(MessageKey::of))
        assertEquals("a\uD83Db", import(xml).sms[2].body)
        val csv = ByteArrayOutputStream().also { CsvExport(phone.store, ZoneId.of("UTC")).write(it) }.toByteArray()
        assertEquals(keys, import(csv).sms.map(MessageKey::of))
    }

    @Test fun `one tag, one MMS and one CSV row cannot fill the memory`() = runBlocking {
        val megabyte = "x".repeat(1024 * 1024)
        val tag = (1..5).joinToString(" ") { "a$it=\"$megabyte\"" }
        val parts = (1..5).joinToString("") { "<part ct=\"text/plain\" text=\"$megabyte\" />" }
        val files = listOf(
            smses("<sms address=\"1\" date=\"1\" type=\"1\" body=\"x\" $tag />"),
            smses("<mms date=\"1\" msg_box=\"1\"><parts>$parts</parts></mms>"),
            "address,text,timestamp,direction,b\n1,$megabyte$megabyte,1,received,$megabyte$megabyte$megabyte\n",
        )
        for (file in files) assertEquals(BackupProblem.BAD_FILE, problemOf { import(file) }, file.take(20))
        val many = (1..10).joinToString("\n") { "<sms address=\"1\" date=\"$it\" type=\"1\" body=\"$megabyte\" />" }
        assertEquals(10, import(smses(many)).sms.size) // each row for itself is fine
    }
}
