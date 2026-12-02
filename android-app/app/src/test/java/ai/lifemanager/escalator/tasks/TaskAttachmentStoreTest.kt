package ai.lifemanager.escalator.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

class TaskAttachmentStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun classifyKindFormatSizeAndExtensionLabelCoverAllCategories() {
        assertEquals(TaskAttachmentKind.IMAGE, TaskAttachmentStore.classifyKind("image/jpeg", "photo.jpg"))
        assertEquals(TaskAttachmentKind.IMAGE, TaskAttachmentStore.classifyKind("application/octet-stream", "shot.PNG"))
        assertEquals(TaskAttachmentKind.VIDEO, TaskAttachmentStore.classifyKind("video/mp4", "clip.mp4"))
        assertEquals(TaskAttachmentKind.VIDEO, TaskAttachmentStore.classifyKind("", "demo.mov"))
        assertEquals(TaskAttachmentKind.AUDIO, TaskAttachmentStore.classifyKind("audio/mpeg", "voice.mp3"))
        assertEquals(TaskAttachmentKind.DOCUMENT, TaskAttachmentStore.classifyKind("application/pdf", "notes.pdf"))
        assertEquals(TaskAttachmentKind.DOCUMENT, TaskAttachmentStore.classifyKind("", "report.docx"))
        assertEquals(TaskAttachmentKind.OTHER, TaskAttachmentStore.classifyKind("application/zip", "archive.zip"))

        assertEquals("512 Б", TaskAttachmentStore.formatFileSizeRu(512L))
        assertEquals("2 КБ", TaskAttachmentStore.formatFileSizeRu(2048L))
        assertEquals("1.5 МБ", TaskAttachmentStore.formatFileSizeRu((1.5 * 1024 * 1024).toLong()))

        assertEquals("PDF", TaskAttachmentStore.extensionLabel("lecture.pdf", "application/pdf"))
        assertEquals("ФАЙЛ", TaskAttachmentStore.extensionLabel("README", ""))
    }

    @Test
    fun saveListResolveAndDeleteIsolatesTasksAndPrunesMissingFiles() {
        val store = TaskAttachmentStore(tempFolder.newFolder("attachments"))
        val taskA = "recurring:anchor-1:2026-11-30"
        val taskB = "task-b/with:chars"

        val savedA = store.saveStream(
            taskId = taskA,
            displayName = "diagram.png",
            mimeType = "image/png",
            input = ByteArrayInputStream(byteArrayOf(1, 2, 3, 4))
        ).getOrThrow()
        val savedB = store.saveStream(
            taskId = taskB,
            displayName = "syllabus.pdf",
            mimeType = "application/pdf",
            input = ByteArrayInputStream("pdf-bytes".toByteArray())
        ).getOrThrow()

        assertTrue(savedA.isVisualMedia)
        assertFalse(savedB.isVisualMedia)
        assertEquals(listOf(savedA), store.listForTask(taskA))
        assertEquals(listOf(savedB), store.listForTask(taskB))

        val resolvedA = store.resolveFile(savedA)
        assertNotNull(resolvedA)
        assertTrue(resolvedA!!.exists())

        // Simulate missing file on disk -> pruned automatically on listForTask.
        assertTrue(resolvedA.delete())
        assertTrue(store.listForTask(taskA).isEmpty())
        assertNull(store.resolveFile(savedA))

        // Explicit delete removes both file and index entry for taskB.
        assertTrue(store.deleteAttachment(taskB, savedB.id))
        assertTrue(store.listForTask(taskB).isEmpty())
        assertFalse(store.deleteAttachment(taskB, savedB.id))
    }

    @Test
    fun saveStreamEnforcesByteLimitAndPerTaskCountCap() {
        val store = TaskAttachmentStore(
            rootDir = tempFolder.newFolder("bounded"),
            maxAttachmentBytes = 10L
        )
        val taskId = "task-limits"

        val tooBig = store.saveStream(
            taskId = taskId,
            displayName = "huge.mp4",
            mimeType = "video/mp4",
            input = ByteArrayInputStream(ByteArray(11) { 7 })
        )
        assertTrue(tooBig.isFailure)
        assertTrue(store.listForTask(taskId).isEmpty())

        val empty = store.saveStream(
            taskId = taskId,
            displayName = "empty.txt",
            mimeType = "text/plain",
            input = ByteArrayInputStream(ByteArray(0))
        )
        assertTrue(empty.isFailure)

        for (i in 1..TaskAttachmentStore.MAX_ATTACHMENTS_PER_TASK) {
            val res = store.saveStream(
                taskId = taskId,
                displayName = "file_$i.txt",
                mimeType = "text/plain",
                input = ByteArrayInputStream(byteArrayOf(i.toByte()))
            )
            assertTrue("Expected attachment #$i to succeed", res.isSuccess)
        }
        val overflow = store.saveStream(
            taskId = taskId,
            displayName = "overflow.txt",
            mimeType = "text/plain",
            input = ByteArrayInputStream(byteArrayOf(99))
        )
        assertTrue(overflow.isFailure)
        assertEquals(TaskAttachmentStore.MAX_ATTACHMENTS_PER_TASK, store.listForTask(taskId).size)
    }

    @Test
    fun resolveFileRejectsPathTraversal() {
        val root = tempFolder.newFolder("sandbox")
        val outside = File(tempFolder.root, "outside.txt").apply { writeText("secret") }
        val store = TaskAttachmentStore(root)
        val malicious = TaskAttachmentItem(
            id = "bad",
            taskId = "t1",
            displayName = "outside.txt",
            mimeType = "text/plain",
            kind = TaskAttachmentKind.DOCUMENT,
            relativePath = "../outside.txt",
            sizeBytes = outside.length(),
            createdAtMs = 1L
        )
        assertNull(store.resolveFile(malicious))
    }
}
