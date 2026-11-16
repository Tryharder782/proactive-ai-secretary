package ai.lifemanager.escalator.escalation

import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import ai.lifemanager.escalator.net.dto.EscalationLevel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LockInterventionQueueTest {
    private fun stored(
        taskId: String,
        generation: String = UUID.randomUUID().toString(),
        level: EscalationLevel = EscalationLevel.SOFT_PUSH,
        script: String = "Базовый скрипт $taskId",
        completedStage: Int = 0
    ) = StoredAlarm(
        directive = AndroidAlarmDirective(
            taskId = taskId,
            triggerAtEpochMs = 1_000L,
            escalationLevel = level,
            ttsKickScript = script,
            autoOpenLiveMic = false
        ),
        generation = generation,
        audioFileName = "$generation.wav",
        completedStage = completedStage
    )

    private fun candidate(
        taskId: String,
        generation: String?,
        stage: Int = 0,
        level: String = "soft_push",
        script: String = "Скрипт $taskId"
    ) = LockIntervention(
        taskId = taskId,
        generation = generation,
        stage = stage,
        escalationLevel = level,
        ttsKickScript = script,
        autoOpenMic = false,
        playbackKey = generation?.let { "$it:$stage" },
        requiresStoredAlarm = generation != null
    )

    @Test
    fun initialAdmissionRejectsStaleOrMissingGenerationAndAcceptsCurrentAlarm() {
        val alarmA = stored("task-a")
        val staleQueue = LockInterventionQueue()
        assertFalse(staleQueue.admitInitial(candidate("task-a", UUID.randomUUID().toString()), alarmA))
        assertNull(staleQueue.active)

        val missingQueue = LockInterventionQueue()
        assertFalse(missingQueue.admitInitial(candidate("task-a", alarmA.generation), null))
        assertNull(missingQueue.active)

        val validQueue = LockInterventionQueue()
        assertTrue(validQueue.admitInitial(candidate("task-a", alarmA.generation), alarmA))
        assertEquals("task-a", validQueue.active!!.taskId)
        assertEquals(alarmA.generation, validQueue.active!!.generation)
    }

    @Test
    fun concurrentTasksQueueInFifoOrderAndSkipInvalidatedQueuedGenerationsOnAdvance() = runBlocking {
        val alarmA = stored("task-a", level = EscalationLevel.FULLSCREEN_LOCK)
        val alarmB1 = stored("task-b", level = EscalationLevel.VOICE_NAG)
        val alarmB2 = stored("task-b", level = EscalationLevel.FULLSCREEN_LOCK, script = "Обновлённый B")
        val alarmC = stored("task-c", level = EscalationLevel.SOFT_PUSH, completedStage = 1)
        val ledger = mutableMapOf(
            "task-a" to alarmA,
            "task-b" to alarmB1,
            "task-c" to alarmC
        )

        val queue = LockInterventionQueue()
        assertTrue(queue.admitInitial(candidate("task-a", alarmA.generation, level = "fullscreen_lock"), ledger["task-a"]))

        val queuedB = queue.onNewIntent(
            candidate("task-b", alarmB1.generation, level = "voice_nag", script = "Первый B"),
            ledger["task-b"],
            studyActiveOrBusy = false,
            voiceRunning = true
        )
        assertTrue(queuedB is LockInterventionQueue.Decision.Queued)
        assertEquals("task-a", queue.active!!.taskId)

        val queuedC = queue.onNewIntent(
            candidate("task-c", alarmC.generation, stage = 0, level = "soft_push", script = "Первый C"),
            ledger["task-c"],
            studyActiveOrBusy = true,
            voiceRunning = false
        )
        assertTrue(queuedC is LockInterventionQueue.Decision.Queued)
        assertEquals(listOf("task-b", "task-c"), queue.queued.map { it.taskId })

        // Reschedule task-b in ledger without delivering alarmB2 intent -> queued alarmB1 becomes stale.
        ledger["task-b"] = alarmB2
        val skipped = mutableListOf<String>()
        val next = queue.advanceToNextValid(
            lookupStored = { ledger[it] },
            onStaleSkipped = { skipped.add("${it.taskId}:${it.generation}") }
        )
        assertEquals(listOf("task-b:${alarmB1.generation}"), skipped)
        assertEquals("task-c", next!!.taskId)
        // Because alarmC had completedStage = 1 in ledger, stage 0 candidate upgrades to stage 1 voice_nag.
        assertEquals(1, next.stage)
        assertEquals("voice_nag", next.escalationLevel)
        assertTrue(next.ttsKickScript.startsWith("Прошло 10 минут."))

        // If alarmB2 now fires while task-c is active, it queues cleanly.
        val requeuedB2 = queue.onNewIntent(
            candidate("task-b", alarmB2.generation, level = "fullscreen_lock", script = "Обновлённый B"),
            ledger["task-b"],
            studyActiveOrBusy = false,
            voiceRunning = false
        )
        assertTrue(requeuedB2 is LockInterventionQueue.Decision.Queued)
        val afterC = queue.advanceToNextValid(lookupStored = { ledger[it] })
        assertEquals("task-b", afterC!!.taskId)
        assertEquals(alarmB2.generation, afterC.generation)
        assertNull(queue.advanceToNextValid(lookupStored = { ledger[it] }))
    }

    @Test
    fun sameTaskDuplicateStageIsIgnoredAndRescheduleDuringSprintIsQueuedInsteadOfInterrupting() = runBlocking {
        val alarmA1 = stored("task-a", level = EscalationLevel.SOFT_PUSH, completedStage = 0)
        val queue = LockInterventionQueue()
        assertTrue(queue.admitInitial(candidate("task-a", alarmA1.generation, stage = 0), alarmA1))

        // Duplicate tap on same stage 0 is ignored.
        assertEquals(
            LockInterventionQueue.Decision.Ignored,
            queue.onNewIntent(candidate("task-a", alarmA1.generation, stage = 0), alarmA1, studyActiveOrBusy = false, voiceRunning = false)
        )

        // Stage 1 upgrade while voice is running updates metadata only without restarting voice.
        val alarmA1Stage1 = alarmA1.copy(completedStage = 1)
        val upgraded = queue.onNewIntent(
            candidate("task-a", alarmA1.generation, stage = 1, level = "voice_nag"),
            alarmA1Stage1,
            studyActiveOrBusy = false,
            voiceRunning = true
        )
        assertTrue(upgraded is LockInterventionQueue.Decision.UpdatedMetadataOnly)
        assertEquals("voice_nag", queue.active!!.escalationLevel)

        // Newer generation while study sprint is active queues instead of wiping study state.
        val alarmA2 = stored("task-a", level = EscalationLevel.FULLSCREEN_LOCK)
        val duringSprint = queue.onNewIntent(
            candidate("task-a", alarmA2.generation, stage = 0, level = "fullscreen_lock"),
            alarmA2,
            studyActiveOrBusy = true,
            voiceRunning = false
        )
        assertTrue(duringSprint is LockInterventionQueue.Decision.Queued)
        assertEquals(alarmA1.generation, queue.active!!.generation)
        assertEquals(alarmA2.generation, queue.queued.single().generation)

        val advanced = queue.advanceToNextValid(lookupStored = { alarmA2 })
        assertEquals(alarmA2.generation, advanced!!.generation)
    }

    @Test
    fun finishGenerationIsolatesPlaybackCancellationByAlarmGeneration() {
        val genA = UUID.randomUUID().toString()
        val genB = UUID.randomUUID().toString()
        try {
            EscalationPlayback.begin("$genA:0")
            EscalationPlayback.begin("$genA:1")
            EscalationPlayback.begin("$genB:0")
            EscalationPlayback.finishGeneration(genA)
            assertEquals(setOf("$genB:0"), EscalationPlayback.active.value)
        } finally {
            EscalationPlayback.finishGeneration(genA)
            EscalationPlayback.finishGeneration(genB)
        }
    }

    @Test
    fun interventionDistinguishesSoftReminderFromHardExamLockAndPreservesCategory() {
        val softLife = LockIntervention(
            taskId = "task-soft",
            escalationLevel = "soft_push",
            taskCategory = "life"
        )
        assertFalse(softLife.isHardLock)
        assertFalse(softLife.isStudyExam)

        val defaultTest = LockIntervention(taskId = "task-default")
        assertTrue(defaultTest.isHardLock)
        assertTrue(defaultTest.isStudyExam)

        val gen = UUID.randomUUID().toString()
        val alarm = StoredAlarm(
            directive = AndroidAlarmDirective(
                taskId = "task-soft",
                triggerAtEpochMs = 1_000L,
                escalationLevel = EscalationLevel.SOFT_PUSH,
                ttsKickScript = "Пора размяться",
                autoOpenLiveMic = false,
                category = "life"
            ),
            generation = gen,
            completedStage = 1
        )
        val synced = softLife.copy(generation = gen).syncWith(alarm)
        assertEquals("voice_nag", synced.escalationLevel)
        assertFalse(synced.isHardLock)
        assertFalse(synced.isStudyExam)
    }

    @Test
    fun interventionSupportsStartThenCheckInLifecycleFlags() {
        val sustainedTask = LockIntervention(
            taskId = "task-hw",
            escalationLevel = "fullscreen_lock",
            taskCategory = "study_routine",
            durationMin = 60,
            hasDeadline = true,
            taskStatus = "pending"
        )
        assertTrue(sustainedTask.requiresStartBeforeComplete)
        assertFalse(sustainedTask.isCheckIn)
        assertEquals(30, sustainedTask.checkInIntervalMin)

        val quickTask = LockIntervention(
            taskId = "task-quick",
            escalationLevel = "soft_push",
            taskCategory = "life",
            durationMin = 10,
            hasDeadline = false,
            taskStatus = "pending"
        )
        assertFalse(quickTask.requiresStartBeforeComplete)
        assertEquals(15, quickTask.checkInIntervalMin)

        val gen = UUID.randomUUID().toString()
        val checkInAlarm = StoredAlarm(
            directive = AndroidAlarmDirective(
                taskId = "task-hw",
                triggerAtEpochMs = 2_000L,
                escalationLevel = EscalationLevel.FULLSCREEN_LOCK,
                ttsKickScript = "Проверка выполнения: удалось закончить?",
                autoOpenLiveMic = true,
                category = "study_routine",
                durationMin = 60,
                hasDeadline = true,
                taskStatus = "in_progress"
            ),
            generation = gen
        )
        val syncedCheckIn = sustainedTask.copy(generation = gen).syncWith(checkInAlarm)
        assertTrue(syncedCheckIn.isCheckIn)
        assertFalse(syncedCheckIn.requiresStartBeforeComplete)
        assertTrue(syncedCheckIn.hasDeadline)
    }
}
