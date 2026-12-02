package ai.lifemanager.escalator.escalation

import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.live.LiveLifetime
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AlarmCoordinatorTest {
    @get:Rule val temp = TemporaryFolder()

    private fun alarm(task: String = "task-1", level: EscalationLevel = EscalationLevel.SOFT_PUSH,
                      at: Long = 1000L, generation: String = UUID.randomUUID().toString()) = StoredAlarm(
        AndroidAlarmDirective(task, at, level, "Пора", autoOpenLiveMic = false), generation
    )

    @Test
    fun softPushPersistsAndArmsBothExactDeadlinesBeforeFirstDelivery() = runBlocking {
        val store = MemoryStore()
        val platform = FakePlatform()
        val coordinator = AlarmCoordinator(store, platform) { 0L }
        val record = alarm()
        coordinator.schedule(record)
        assertEquals(record, store.data.first().alarms[record.taskId])
        assertEquals(listOf(1000L, 601000L), platform.armed.map { it.third })
        assertEquals(listOf(EscalationLevel.SOFT_PUSH, EscalationLevel.VOICE_NAG), platform.armed.map { it.second.level })
    }

    @Test
    fun aGenericAlarmCannotDiscardPersistedTimerIdentity() = runBlocking {
        val store = MemoryStore()
        val platform = FakePlatform()
        val coordinator = AlarmCoordinator(store, platform) { 0L }
        val base = alarm()
        val timer = base.copy(directive = base.directive.copy(timerSeconds = 30))
        coordinator.schedule(timer)
        try { coordinator.schedule(alarm()); fail("Timer identity was discarded") }
        catch (_: IllegalArgumentException) { }
        assertEquals(timer, store.data.first().alarms[timer.taskId])
        assertTrue(platform.cancelled.isEmpty())
    }

    @Test
    fun otherLevelsHaveOnlyOneAlarmAndFullscreenIsPreserved() = runBlocking {
        for (level in listOf(EscalationLevel.VOICE_NAG, EscalationLevel.FULLSCREEN_LOCK)) {
            val platform = FakePlatform()
            AlarmCoordinator(MemoryStore(), platform) { 0 }.schedule(alarm(level = level))
            assertEquals(1, platform.armed.size)
            assertEquals(level, platform.armed.single().second.level)
        }
    }

    @Test
    fun voiceNagForStudyExamOrDeadlineEscalatesToFullscreenLock() = runBlocking {
        for (directive in listOf(
            AndroidAlarmDirective("exam-1", 1000L, EscalationLevel.VOICE_NAG, "Пора готовиться", category = "study_exam"),
            AndroidAlarmDirective("dl-1", 1000L, EscalationLevel.VOICE_NAG, "Дедлайн", hasDeadline = true, category = "study_routine")
        )) {
            val platform = FakePlatform()
            AlarmCoordinator(MemoryStore(), platform) { 0L }.schedule(StoredAlarm(directive, UUID.randomUUID().toString()))
            assertEquals(listOf(1000L, 601000L), platform.armed.map { it.third })
            assertEquals(listOf(EscalationLevel.VOICE_NAG, EscalationLevel.FULLSCREEN_LOCK), platform.armed.map { it.second.level })
        }
    }

    @Test
    fun countdownHasOneRecoverableRingingStageAndNeverEscalatesToStudy() = runBlocking {
        val store = MemoryStore()
        val platform = FakePlatform()
        var time = 0L
        val coordinator = AlarmCoordinator(store, platform) { time }
        val base = alarm()
        val timer = base.copy(directive = base.directive.copy(timerSeconds = 30))
        coordinator.schedule(timer)
        assertEquals(1, timer.stages().size)
        time = 1000L
        platform.failPresent = true
        try { coordinator.deliver(timer.taskId, timer.generation, 0); fail("Failure hidden") } catch (_: SecurityException) { }
        assertEquals(0, store.data.first().alarms[timer.taskId]!!.completedStage)
        platform.failPresent = false
        coordinator.restore()
        assertEquals(listOf(0, 0), platform.armed.map { it.second.index })
        assertTrue(coordinator.deliver(timer.taskId, timer.generation, 0))
        time = 900000L
        assertFalse(coordinator.deliver(timer.taskId, timer.generation, 1))
        assertTrue(coordinator.cancel(timer.taskId, timer.generation))
        coordinator.restore()
        assertFalse(coordinator.deliver(timer.taskId, timer.generation, 0))
    }

    @Test
    fun restartRestoresOnlyUndeliveredStagesFromAnActualDataStoreFile() = runBlocking {
        val file = temp.newFile("alarms.json").also { it.delete() }
        val firstJob = SupervisorJob()
        val first = DataStoreFactory.create(AlarmLedgerSerializer, scope = CoroutineScope(Dispatchers.IO + firstJob), produceFile = { file })
        val record = alarm()
        val original = AlarmCoordinator(first, FakePlatform()) { 1000L }
        original.schedule(record)
        assertTrue(original.deliver(record.taskId, record.generation, 0))
        firstJob.cancelAndJoin()

        val secondJob = SupervisorJob()
        try {
            val reopened = DataStoreFactory.create(AlarmLedgerSerializer, scope = CoroutineScope(Dispatchers.IO + secondJob), produceFile = { file })
            val platform = FakePlatform()
            AlarmCoordinator(reopened, platform) { 2000L }.restore()
            assertEquals(record.generation, reopened.data.first().alarms[record.taskId]!!.generation)
            assertEquals(listOf(1), platform.armed.map { it.second.index })
            assertEquals(601000L, platform.armed.single().third)
        } finally { secondJob.cancelAndJoin() }
    }

    @Test
    fun overdueRecoveryCoalescesToStrongestStageAndRejectsLateSoftPush() = runBlocking {
        val record = alarm()
        val store = MemoryStore(AlarmLedger(mapOf(record.taskId to record)))
        val platform = FakePlatform()
        val coordinator = AlarmCoordinator(store, platform) { 700000L }
        coordinator.restore()
        assertEquals(listOf(1), platform.armed.map { it.second.index })
        assertEquals(701000L, platform.armed.single().third)
        assertFalse(coordinator.deliver(record.taskId, record.generation, 0))
        assertTrue(coordinator.deliver(record.taskId, record.generation, 1))
        assertEquals(EscalationLevel.VOICE_NAG, platform.presented.single().second.level)
    }

    @Test
    fun duplicateUnknownAndPrematureDeliveriesHaveNoEffects() = runBlocking {
        var time = 0L
        val record = alarm()
        val platform = FakePlatform()
        val coordinator = AlarmCoordinator(MemoryStore(), platform) { time }
        coordinator.schedule(record)
        assertFalse(coordinator.deliver("missing", record.generation, 0))
        assertFalse(coordinator.deliver(record.taskId, UUID.randomUUID().toString(), 0))
        assertFalse(coordinator.deliver(record.taskId, record.generation, 2))
        assertFalse(coordinator.deliver(record.taskId, record.generation, 0))
        time = 1000
        assertTrue(coordinator.deliver(record.taskId, record.generation, 0))
        assertFalse(coordinator.deliver(record.taskId, record.generation, 0))
        assertEquals(1, platform.presented.size)
    }

    @Test
    fun reschedulingAndStaleAcknowledgementsCannotRemoveNewGeneration() = runBlocking {
        val store = MemoryStore()
        val platform = FakePlatform()
        val coordinator = AlarmCoordinator(store, platform) { 1000L }
        val old = alarm()
        val newer = alarm(at = 1000000L)
        coordinator.schedule(old)
        coordinator.schedule(newer)
        assertFalse(coordinator.deliver(old.taskId, old.generation, 0))
        assertFalse(coordinator.cancel(old.taskId, old.generation))
        assertEquals(newer, coordinator.current(newer.taskId))
        assertEquals(listOf(old), platform.cancelled)
        assertEquals(listOf(old), platform.dismissed)
    }

    @Test
    fun differentTasksWithCollidingJavaHashCodesKeepIndependentRecords() = runBlocking {
        assertEquals("Aa".hashCode(), "BB".hashCode())
        val store = MemoryStore()
        val platform = FakePlatform()
        val coordinator = AlarmCoordinator(store, platform) { 0 }
        coordinator.schedule(alarm("Aa"))
        coordinator.schedule(alarm("BB"))
        assertEquals(setOf("Aa", "BB"), store.data.first().alarms.keys)
        assertEquals(4, platform.armed.size)
    }

    @Test
    fun registrationFailureRetainsCommittedIntentForRetry() = runBlocking {
        val store = MemoryStore()
        val platform = FakePlatform().apply { failArm = true }
        val coordinator = AlarmCoordinator(store, platform) { 0 }
        val record = alarm()
        try { coordinator.schedule(record); fail("Registration must fail") } catch (_: SecurityException) { }
        assertEquals(record, coordinator.current(record.taskId))
        platform.failArm = false
        coordinator.restore()
        assertEquals(2, platform.armed.size)
    }

    @Test
    fun persistenceFailureDoesNotRegisterAnyAlarmOrReplacePreviousIntent() = runBlocking {
        val previous = alarm()
        val store = MemoryStore(AlarmLedger(mapOf(previous.taskId to previous))).apply { failWrite = true }
        val platform = FakePlatform()
        val coordinator = AlarmCoordinator(store, platform) { 0 }
        try { coordinator.schedule(alarm()); fail("Write must fail") } catch (_: IOException) { }
        assertTrue(platform.armed.isEmpty())
        assertTrue(platform.cancelled.isEmpty())
        assertEquals(previous, coordinator.current(previous.taskId))
    }

    @Test
    fun presentationFailureLeavesStagePendingAndTerminalDeliveryDoesNotRearm() = runBlocking {
        val record = alarm(level = EscalationLevel.FULLSCREEN_LOCK)
        val platform = FakePlatform().apply { failPresent = true }
        val coordinator = AlarmCoordinator(MemoryStore(), platform) { 1000 }
        coordinator.schedule(record)
        try { coordinator.deliver(record.taskId, record.generation, 0); fail("Notification must fail") } catch (_: SecurityException) { }
        assertEquals(-1, coordinator.current(record.taskId)!!.completedStage)
        platform.failPresent = false
        assertTrue(coordinator.deliver(record.taskId, record.generation, 0))
        platform.armed.clear()
        coordinator.restore()
        assertTrue(platform.armed.isEmpty())
    }

    @Test
    fun cancelledIntentStaysCancelledEvenIfPlatformCancellationFails() = runBlocking {
        val record = alarm()
        val platform = FakePlatform()
        val coordinator = AlarmCoordinator(MemoryStore(), platform) { 1000 }
        coordinator.schedule(record)
        platform.failCancel = true
        try { coordinator.cancel(record.taskId, record.generation); fail("Platform cancellation must fail") } catch (_: SecurityException) { }
        assertNull(coordinator.current(record.taskId))
        assertFalse(coordinator.deliver(record.taskId, record.generation, 0))
        assertEquals(listOf(record), platform.dismissed)
    }

    @Test
    fun concurrentDeliveryCannotOverwriteReschedule() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val platform = FakePlatform().apply { beforePresent = { entered.countDown(); check(release.await(3, TimeUnit.SECONDS)) } }
        val coordinator = AlarmCoordinator(MemoryStore(), platform) { 1000 }
        val old = alarm()
        val newer = alarm(at = 1000000)
        coordinator.schedule(old)
        val delivery = async(Dispatchers.Default) { coordinator.deliver(old.taskId, old.generation, 0) }
        assertTrue(entered.await(3, TimeUnit.SECONDS))
        val attempted = CompletableDeferred<Unit>()
        val replacement = async(Dispatchers.Default) { attempted.complete(Unit); coordinator.schedule(newer) }
        attempted.await()
        release.countDown()
        assertTrue(delivery.await())
        replacement.await()
        assertEquals(newer, coordinator.current(old.taskId))
        assertFalse(coordinator.deliver(old.taskId, old.generation, 0))
    }

    @Test
    fun corruptStateIsNotSilentlyReplacedAndAudioPathsAreRestricted() = runBlocking {
        try { AlarmLedgerSerializer.readFrom(ByteArrayInputStream("broken".toByteArray())); fail("Must reject corruption") }
        catch (_: CorruptionException) { }
        val record = alarm()
        try { record.copy(audioFileName = "../escape.wav"); fail("Must reject paths") } catch (_: IllegalArgumentException) { }
        try { record.copy(directive = record.directive.copy(ttsAudioBase64 = "secret-audio")); fail("Audio must live outside ledger") }
        catch (_: IllegalArgumentException) { }
        val output = ByteArrayOutputStream()
        AlarmLedgerSerializer.writeTo(AlarmLedger(mapOf(record.taskId to record)), output)
        assertEquals(AlarmLedger(mapOf(record.taskId to record)), AlarmLedgerSerializer.readFrom(ByteArrayInputStream(output.toByteArray())))
    }

    @Test
    fun closedLiveOwnerCannotCommitQueuedReplacementOrCancellation() = runBlocking {
        for (cancel in listOf(false, true)) {
            val old = alarm()
            val store = MemoryStore(AlarmLedger(mapOf(old.taskId to old)))
            val platform = FakePlatform()
            val coordinator = AlarmCoordinator(store, platform)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            store.beforeTransform = { entered.complete(Unit); release.await() }
            val owner = LiveLifetime()
            val mutation = async(Dispatchers.Default) {
                // Keep the caller alive to exercise the commit guard independently of coroutine cancellation.
                if (cancel) coordinator.cancel(old.taskId, old.generation, owner::checkActive)
                else coordinator.schedule(alarm(), owner::checkActive)
            }
            entered.await()
            owner.close(); release.complete(Unit)
            try { mutation.await(); fail("A closed owner committed") } catch (_: kotlinx.coroutines.CancellationException) { }
            assertEquals(old, coordinator.current(old.taskId))
            assertTrue(platform.armed.isEmpty())
            assertTrue(platform.cancelled.isEmpty())
        }
    }

    @Test
    fun alreadyAdmittedCommitIsPreservedInsteadOfRollingBackANewReminder() = runBlocking {
        val old = alarm()
        val newer = alarm(at = 1000000)
        val store = MemoryStore(AlarmLedger(mapOf(old.taskId to old)))
        val platform = FakePlatform()
        val coordinator = AlarmCoordinator(store, platform)
        val admitted = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        store.afterTransform = { admitted.complete(Unit); release.await() }
        val owner = LiveLifetime()
        val mutation = async(Dispatchers.Default) { coordinator.schedule(newer, owner::checkActive) }
        admitted.await()
        owner.close(); release.complete(Unit)
        mutation.await()
        assertEquals(newer, coordinator.current(old.taskId))
        assertEquals(listOf(old), platform.cancelled)
        assertEquals(newer, platform.armed.single().first)
    }

    @Test
    fun closingLiveLifetimeCancelsSuspendedOwnerWorkAndRejectsFurtherAdmission() = runBlocking {
        val lifetime = LiveLifetime()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var delivered = false
        val callback = async {
            lifetime.run { entered.complete(Unit); release.await(); delivered = true }
        }
        entered.await()
        lifetime.close(); release.complete(Unit)
        try { callback.await(); fail("Closed callback completed") } catch (_: kotlinx.coroutines.CancellationException) { }
        assertFalse(delivered)
        assertNull(lifetime.ifActive { delivered = true })
    }

    @Test fun timerStopIsDurableRetryableAndBlocksLateRearming() = runBlocking {
        val store = MemoryStore()
        val platform = FakePlatform()
        val coordinator = AlarmCoordinator(store, platform)
        val timer = alarm().let { it.copy(directive = it.directive.copy(timerSeconds = 30)) }
        val other = alarm("other").let { it.copy(directive = it.directive.copy(timerSeconds = 30)) }
        coordinator.schedule(timer); coordinator.schedule(other)
        assertFalse(coordinator.stopTimer(timer.taskId, UUID.randomUUID().toString()))
        assertFalse(coordinator.stopTimer(timer.taskId, timer.generation, onlyRinging = true))
        platform.failCancel = true
        try { coordinator.stopTimer(timer.taskId, timer.generation); fail("Cleanup should fail") }
        catch (_: SecurityException) { }
        assertNull(coordinator.current(timer.taskId))
        assertTrue(coordinator.pendingTimerStops().getValue(timer.taskId).cleanupPending)
        assertEquals(other, coordinator.current(other.taskId))
        try { coordinator.schedule(timer); fail("Stopped timer resurrected") } catch (_: IllegalArgumentException) { }
        platform.failCancel = false
        coordinator.restore()
        assertFalse(coordinator.pendingTimerStops().getValue(timer.taskId).cleanupPending)
        assertTrue(coordinator.pendingTimerStops().getValue(timer.taskId).serverPending)
        coordinator.acknowledgeTimerStop(timer.taskId)
        assertTrue(coordinator.pendingTimerStops().isEmpty())
        assertTrue(store.data.first().stoppedTimers.containsKey(timer.taskId))
    }

    @Test fun timerCancelCannotDeleteStudyAndAbsentServerStopFencesLateCreate() = runBlocking {
        val coordinator = AlarmCoordinator(MemoryStore(), FakePlatform())
        val study = alarm(level = EscalationLevel.FULLSCREEN_LOCK)
        coordinator.schedule(study)
        assertFalse(coordinator.stopTimer(study.taskId, serverConfirmed = true))
        assertEquals(study, coordinator.current(study.taskId))
        assertTrue(coordinator.stopTimer("absent", serverConfirmed = true))
        val timer = alarm("absent").let { it.copy(directive = it.directive.copy(timerSeconds = 30)) }
        try { coordinator.schedule(timer); fail("Late create was admitted") } catch (_: IllegalArgumentException) { }
        assertTrue(coordinator.pendingTimerStops().isEmpty())
    }

    @Test fun cancelAllClearsStoredAlarmsAndContinuesEvenIfOneCancelFails() = runBlocking {
        val store = MemoryStore()
        val platform = FakePlatform()
        val coordinator = AlarmCoordinator(store, platform) { 0L }
        val first = alarm(task = "foreign-a", at = 5000L)
        val second = alarm(task = "foreign-b", at = 9000L)
        coordinator.schedule(first)
        coordinator.schedule(second)
        assertEquals(2, coordinator.listAlarms().size)

        platform.failCancel = true
        val cancelled = coordinator.cancelAll()
        assertEquals(2, cancelled)
        assertTrue(coordinator.listAlarms().isEmpty())
        assertTrue(store.data.first().stoppedTimers.isEmpty())
        assertEquals(setOf("foreign-a", "foreign-b"), platform.dismissed.map { it.taskId }.toSet())
    }

    private class MemoryStore(initial: AlarmLedger = AlarmLedger()) : DataStore<AlarmLedger> {
        private val state = MutableStateFlow(initial)
        var failWrite = false
        var beforeTransform: suspend () -> Unit = {}
        var afterTransform: suspend () -> Unit = {}
        override val data: Flow<AlarmLedger> = state
        override suspend fun updateData(transform: suspend (t: AlarmLedger) -> AlarmLedger): AlarmLedger {
            if (failWrite) throw IOException("Simulated disk failure")
            beforeTransform()
            return transform(state.value).also { afterTransform(); state.value = it }
        }
    }

    private class FakePlatform : AlarmPlatform {
        val armed = mutableListOf<Triple<StoredAlarm, StoredAlarm.Stage, Long>>()
        val presented = mutableListOf<Pair<StoredAlarm, StoredAlarm.Stage>>()
        val cancelled = mutableListOf<StoredAlarm>()
        val dismissed = mutableListOf<StoredAlarm>()
        var failArm = false
        var failPresent = false
        var failCancel = false
        var beforePresent: () -> Unit = {}
        override fun arm(alarm: StoredAlarm, stage: StoredAlarm.Stage, atEpochMs: Long) {
            if (failArm) throw SecurityException("Exact alarms denied")
            armed.add(Triple(alarm, stage, atEpochMs))
        }
        override fun cancel(alarm: StoredAlarm) { if (failCancel) throw SecurityException("Cancel denied"); cancelled.add(alarm) }
        override fun present(alarm: StoredAlarm, stage: StoredAlarm.Stage) {
            beforePresent()
            if (failPresent) throw SecurityException("Notifications denied")
            presented.add(alarm to stage)
        }
        override fun dismiss(alarm: StoredAlarm) { dismissed.add(alarm) }
    }
}
