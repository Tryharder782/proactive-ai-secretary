package ai.lifemanager.escalator.assist

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AttachmentEncoderTest {
    @After
    fun tearDown() {
        AssistOverlayHandoff.clear()
    }

    @Test
    fun validatePdfBytesAcceptsValidHeaderAndRejectsInvalidOrOversized() {
        assertNull(AttachmentEncoder.validatePdfBytes("%PDF-1.7\n%...".toByteArray(Charsets.US_ASCII)))
        assertNotNull(AttachmentEncoder.validatePdfBytes(ByteArray(0)))
        assertNotNull(AttachmentEncoder.validatePdfBytes("HELLO".toByteArray(Charsets.US_ASCII)))
        val oversized = "%PDF-1.4\n".toByteArray(Charsets.US_ASCII) + ByteArray(ComposerAttachment.MAX_PDF_BYTES)
        assertNotNull(AttachmentEncoder.validatePdfBytes(oversized))
    }

    @Test
    fun validateAndNormalizeTextBytesHandlesBomAndCanonicalMimes() {
        val mdInput = "\uFEFF# Заголовок\n- Пункт".toByteArray(Charsets.UTF_8)
        val mdOut = AttachmentEncoder.validateAndNormalizeTextBytes(mdInput, "text/plain", "notes.md")
        assertNotNull(mdOut)
        assertEquals("text/markdown", mdOut!!.second)
        assertEquals("# Заголовок\n- Пункт", mdOut.first.toString(Charsets.UTF_8))

        val csvOut = AttachmentEncoder.validateAndNormalizeTextBytes(
            "a,b\n1,2".toByteArray(Charsets.UTF_8),
            null,
            "data.csv"
        )
        assertEquals("text/csv", csvOut?.second)

        val jsonOut = AttachmentEncoder.validateAndNormalizeTextBytes(
            "{\"ok\":true}".toByteArray(Charsets.UTF_8),
            "application/json",
            "config.json"
        )
        assertEquals("application/json", jsonOut?.second)

        assertNull(AttachmentEncoder.validateAndNormalizeTextBytes(byteArrayOf(0x41, 0x00, 0x42), "text/plain", "a.txt"))
        assertNull(AttachmentEncoder.validateAndNormalizeTextBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte()), "text/plain", "a.txt"))
        assertNull(AttachmentEncoder.validateAndNormalizeTextBytes(ByteArray(ComposerAttachment.MAX_TEXT_BYTES + 1) { 65 }, "text/plain", "big.txt"))
    }

    @Test
    fun extractDocxTextReadsParagraphsFromSyntheticArchiveAndRejectsInvalidZip() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("word/document.xml"))
            zos.write(
                """
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body>
                    <w:p><w:r><w:t>Первый абзац</w:t></w:r></w:p>
                    <w:p><w:r><w:t>Вторая</w:t><w:tab/><w:t>строка</w:t></w:r></w:p>
                  </w:body>
                </w:document>
                """.trimIndent().toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
        }
        val text = AttachmentEncoder.extractDocxText(baos.toByteArray())
        assertEquals("Первый абзац\nВторая\tстрока", text)
        assertNull(AttachmentEncoder.extractDocxText("not a zip".toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun checkCanAddEnforcesCountAndTotalByteCaps() {
        val sample = ComposerAttachment(
            id = "1",
            displayName = "a.pdf",
            mimeType = "application/pdf",
            base64 = "JQ==",
            byteCount = 2_500_000,
            source = ComposerAttachment.Source.DOCUMENT
        )
        assertNull(AttachmentEncoder.checkCanAdd(listOf(sample, sample), 1_000_000))
        assertNotNull(AttachmentEncoder.checkCanAdd(listOf(sample, sample), 1_000_001))
        val fourItems = List(4) { i -> sample.copy(id = "$i", byteCount = 100) }
        assertNotNull(AttachmentEncoder.checkCanAdd(fourItems, 100))
    }

    @Test
    fun handoffStagesAndConsumesOnceWithExpiryAndOverwriteCleanup() {
        val attachment = ComposerAttachment(
            id = "att-1",
            displayName = "plan.pdf",
            mimeType = "application/pdf",
            base64 = "JVBERi0=",
            byteCount = 5,
            source = ComposerAttachment.Source.DOCUMENT
        )
        val firstId = AssistOverlayHandoff.stage(
            AssistOverlayHandoff.Payload(
                pickerAction = AttachmentPickerAction.FILE,
                draftText = "Разбери этот файл",
                availableScreenshot = null,
                availableScreenshotPreview = null,
                attachments = listOf(attachment),
                previousInteractionId = "prev-1",
                lastSubmittedPrompt = null,
                textReply = null,
                textToolBadge = null,
                textToolFailed = false
            ),
            nowMs = 1_000L
        )
        assertNull(AssistOverlayHandoff.consume("wrong-id", nowMs = 2_000L))
        assertNull(AssistOverlayHandoff.consume(firstId, nowMs = 1_000L + AssistOverlayHandoff.TTL_MS + 1L))

        val secondId = AssistOverlayHandoff.stage(
            AssistOverlayHandoff.Payload(
                pickerAction = AttachmentPickerAction.MEDIA,
                draftText = "Черновик",
                availableScreenshot = null,
                availableScreenshotPreview = null,
                attachments = listOf(attachment),
                previousInteractionId = "prev-2",
                lastSubmittedPrompt = null,
                textReply = "Прошлый ответ",
                textToolBadge = null,
                textToolFailed = false
            ),
            nowMs = 5_000L
        )
        val consumed = AssistOverlayHandoff.consume(secondId, nowMs = 6_000L)
        assertNotNull(consumed)
        assertEquals(AttachmentPickerAction.MEDIA, consumed!!.pickerAction)
        assertEquals("Черновик", consumed.draftText)
        assertEquals(1, consumed.attachments.size)
        assertTrue(consumed.textReply == "Прошлый ответ")
        assertNull(AssistOverlayHandoff.consume(secondId, nowMs = 6_001L))
    }
}
