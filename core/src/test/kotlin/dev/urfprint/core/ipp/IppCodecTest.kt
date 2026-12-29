package dev.urfprint.core.ipp

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IppCodecTest {

    @Test
    fun buildsGetPrinterAttributesRequest() {
        val req = IppRequests.getPrinterAttributes(
            "ipp://192.168.1.39/Epson_IPP_Printer", 7, listOf("document-format-supported", "urf-supported"),
        ).build()

        // version 1.1, operation Get-Printer-Attributes, request id 7
        assertEquals(0x01, req[0].toInt() and 0xFF)
        assertEquals(0x01, req[1].toInt() and 0xFF)
        assertEquals(0x00, req[2].toInt() and 0xFF)
        assertEquals(0x0B, req[3].toInt() and 0xFF)
        assertEquals(7, req[7].toInt() and 0xFF)

        val parsed = IppDecoder.parse(req)
        val byName = parsed.attributes.associateBy { it.name }
        assertEquals("utf-8", byName["attributes-charset"]!!.asString())
        assertEquals("en", byName["attributes-natural-language"]!!.asString())
        assertEquals("ipp://192.168.1.39/Epson_IPP_Printer", byName["printer-uri"]!!.asString())
        assertEquals(1, String(req, Charsets.ISO_8859_1).split("requested-attributes").size - 1)
        assertEquals("document-format-supported,urf-supported", parsed.strings("requested-attributes").joinToString(","))
    }

    @Test
    fun buildsPrintJobWithDocumentAndStopsAtEndTag() {
        val doc = byteArrayOf(0x55, 0x4E, 0x49, 0x52, 0x41, 0x53, 0x54, 0x00, 1, 2, 3)
        val msg = IppRequests.printJob(
            "ipp://host/ipp/printer", 42, "test job", "image/urf", media = PwgMedia.parse("iso_a4_210x297mm"),
        ).buildWithDocument(doc)

        val parsed = IppDecoder.parse(msg)   // stops at end-of-attributes, ignores document
        assertEquals(42, parsed.requestId)
        val byName = parsed.attributes.associateBy { it.name }
        assertEquals("image/urf", byName["document-format"]!!.asString())
        assertEquals("test job", byName["job-name"]!!.asString())
        assertEquals("iso_a4_210x297mm", byName["media"]!!.asString())

        // document payload must be present verbatim at the tail
        assertTrue(msg.size > doc.size)
        for (i in doc.indices) {
            assertEquals(doc[i], msg[msg.size - doc.size + i])
        }
    }

    @Test
    fun parsesASyntheticGetPrinterAttributesResponse() {
        val body = ByteArrayOutputStream()
        fun u16(v: Int) { body.write((v ushr 8) and 0xFF); body.write(v and 0xFF) }
        fun attr(tag: Int, name: String, value: ByteArray) {
            body.write(tag); u16(name.length); body.write(name.toByteArray()); u16(value.size); body.write(value)
        }
        fun str(tag: Int, name: String, v: String) = attr(tag, name, v.toByteArray())
        fun i32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

        body.write(0x02); body.write(0x00)      // version 2.0
        u16(0x0000)                              // successful-ok
        body.write(0x00); body.write(0x00); body.write(0x00); body.write(0x07)
        body.write(IppTag.PRINTER_ATTRIBUTES)
        str(IppTag.CHARSET, "attributes-charset", "utf-8")
        str(IppTag.KEYWORD, "document-format-supported", "application/octet-stream")
        str(IppTag.KEYWORD, "", "image/urf")     // 1setOf: further values have no name
        str(IppTag.KEYWORD, "", "image/jpeg")
        attr(IppTag.INTEGER, "printer-up-time", i32(5324))
        body.write(IppTag.END_OF_ATTRIBUTES)

        val resp = IppDecoder.parse(body.toByteArray())
        assertEquals(0x0000, resp.statusCode)
        assertTrue(resp.isSuccess)
        assertEquals("successful-ok", resp.statusName)
        assertEquals(7, resp.requestId)
        assertEquals(
            listOf("application/octet-stream", "image/urf", "image/jpeg"),
            resp.strings("document-format-supported"),
        )
        assertEquals(5324, resp.first("printer-up-time")!!.asInt())
    }

    @Test
    fun mediaOptionsUseACollection() {
        val a4 = PwgMedia.parse("iso_a4_210x297mm")
        val msg = IppRequests.printJob(
            "ipp://h/", 1, "j", "image/urf", a4, MediaOptions("photographic-glossy", borderless = true),
        ).build()
        val attrs = IppDecoder.parse(msg).attributes
        assertTrue(attrs.none { it.name == "media" })
        val col = attrs.dropWhile { it.name != "media-col" }
        assertEquals(
            listOf("media-size", "x-dimension", "y-dimension", "media-type", "media-top-margin", "media-bottom-margin",
                "media-left-margin", "media-right-margin"),
            col.filter { it.valueTag == IppTag.MEMBER_NAME }.map { it.asString() },
        )
        assertEquals(listOf(21000, 29700, 0, 0, 0, 0), col.filter { it.valueTag == IppTag.INTEGER }.map { it.asInt() })
        assertEquals(2, col.count { it.valueTag == IppTag.BEGIN_COLLECTION })
        assertEquals(2, col.count { it.valueTag == IppTag.END_COLLECTION })
    }

    @Test
    fun jobIdFollowsThePrinter() {
        val names = IppDecoder.parse(IppRequests.cancelJob("ipp://h/", 1, 77).build()).attributes.map { it.name }
        assertEquals(names.indexOf("printer-uri") + 1, names.indexOf("job-id"))
        assertTrue("requesting-user-name" in names)
    }

    @Test
    fun mapsErrorStatusName() {
        assertEquals("client-error-document-format-not-supported", IppOperation.statusName(0x040A))
        assertEquals("server-error-not-accepting-jobs", IppOperation.statusName(0x0506))
    }
}
