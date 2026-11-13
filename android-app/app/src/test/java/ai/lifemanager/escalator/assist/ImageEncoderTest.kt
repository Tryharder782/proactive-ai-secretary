package ai.lifemanager.escalator.assist

import ai.lifemanager.escalator.live.ClockTimerRequestStatus
import ai.lifemanager.escalator.live.LiveToolAction
import ai.lifemanager.escalator.net.BackendJson
import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.net.dto.TimerCancellation
import ai.lifemanager.escalator.net.dto.TriggerSource
import ai.lifemanager.escalator.net.dto.VoiceTurnRequest
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageEncoderTest {
    @Test
    fun scaledDimensionsPreserveAspectWithinMaxDimension() {
        assertEquals(1080 to 1440, ImageEncoder.scaledDimensions(1080, 1440, 1600))
        assertEquals(800 to 1600, ImageEncoder.scaledDimensions(1600, 3200, 1600))
        assertEquals(1600 to 900, ImageEncoder.scaledDimensions(3200, 1800, 1600))
    }

    @Test
    fun sampleSizeHalvesUntilWithinTargetBounds() {
        assertEquals(1, ImageEncoder.computeSampleSize(1200, 900, 1600))
        assertEquals(2, ImageEncoder.computeSampleSize(4000, 3000, 1600))
        assertEquals(4, ImageEncoder.computeSampleSize(8000, 6000, 1600))
    }

    @Test
    fun validateEncodedBytesEnforcesNonEmptyAllowedMimeAndMaxSize() {
        val ok = ByteArray(1024) { 1 }
        val tooLarge = ByteArray(AttachedImagePayload.MAX_BYTES + 1) { 1 }
        assertTrue(ImageEncoder.validateEncodedBytes(ok, "image/png"))
        assertTrue(ImageEncoder.validateEncodedBytes(ok, "image/jpeg"))
        assertTrue(ImageEncoder.validateEncodedBytes(ok, "image/webp"))
        assertFalse(ImageEncoder.validateEncodedBytes(ByteArray(0), "image/png"))
        assertFalse(ImageEncoder.validateEncodedBytes(ok, "image/gif"))
        assertFalse(ImageEncoder.validateEncodedBytes(tooLarge, "image/jpeg"))
    }

    @Test
    fun liveActionFormatterFormatsTimerClockAndRejectionBadges() {
        val taskId = "00000000-0000-0000-0000-000000000001"
        val timerDirective = AndroidAlarmDirective(
            taskId = taskId,
            triggerAtEpochMs = 1_800_000_000_000L,
            escalationLevel = EscalationLevel.SOFT_PUSH,
            ttsKickScript = "Готово",
            autoOpenLiveMic = false,
            timerSeconds = 120
        )
        assertEquals(
            "Таймер сохранён на телефоне: Чай",
            LiveActionFormatter.formatBadge(
                LiveToolAction.TaskCreated(
                    taskId = taskId,
                    title = "Чай",
                    directive = timerDirective,
                    timerSeconds = 120,
                    clockStatus = ClockTimerRequestStatus.NOT_REQUESTED
                )
            )
        )
        assertEquals(
            "Напоминание сохранено; в Часы отправлен запрос. Запуск таймера не подтверждён: Чай",
            LiveActionFormatter.formatBadge(
                LiveToolAction.TaskCreated(
                    taskId = taskId,
                    title = "Чай",
                    directive = null,
                    timerSeconds = 120,
                    clockStatus = ClockTimerRequestStatus.REQUEST_SENT
                )
            )
        )
        assertEquals(
            "Таймер остановлен на этом телефоне",
            LiveActionFormatter.formatBadge(
                LiveToolAction.TimerCancelled(TimerCancellation(taskId = taskId, endReason = "cancelled"))
            )
        )
        assertEquals("Ошибка", LiveActionFormatter.formatBadge(LiveToolAction.Rejected("Ошибка")))
    }

    @Test
    fun newTriggerSourcesSerializeToExpectedBackendNames() {
        val textReq = BackendJson.format.encodeToString(VoiceTurnRequest("Привет", TriggerSource.TEXT_INPUT))
        val assistReq = BackendJson.format.encodeToString(VoiceTurnRequest("Привет", TriggerSource.ASSIST_OVERLAY))
        assertTrue(textReq.contains("\"text_input\""))
        assertTrue(assistReq.contains("\"assist_overlay\""))
    }
}
