package ai.lifemanager.escalator

import ai.lifemanager.escalator.voice.DictationState
import ai.lifemanager.escalator.voice.ProactivePowerButtonSession
import ai.lifemanager.escalator.voice.QuickAssistOverlayActivity
import ai.lifemanager.escalator.voice.VoiceCaptureHost
import ai.lifemanager.escalator.voice.VoiceDictationCallbacks
import ai.lifemanager.escalator.voice.VoiceDictationClient
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class VoiceSessionLifecycleTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun foregroundCapabilityPrecedesCaptureAndFollowsVisibleWindowOwnership() {
        val events = mutableListOf<String>()
        var session: ProactivePowerButtonSession? = null
        val capture = object : VoiceCaptureHost {
            override fun acquireCapture(owner: Any) { events.add("promote") }
            override fun releaseCapture(owner: Any) { events.add("demote") }
        }
        try {
            ActivityScenario.launch<QuickAssistOverlayActivity>(Intent(Intent.ACTION_ASSIST).setPackage(context.packageName)).use { scenario ->
                scenario.onActivity { host ->
                    session = ProactivePowerButtonSession(host, captureHost = capture) {
                        object : VoiceDictationClient {
                            override fun startListening() { events.add("start") }
                            override fun stopListening() = Unit
                            override fun cancel() = Unit
                            override fun close() { events.add("close") }
                        }
                    }
                    session!!.onCreate(); host.setContentView(session!!.onCreateContentView())
                    session!!.onShow(null, 0); session!!.onShow(null, 0)
                    assertEquals(listOf("promote", "start"), events)
                    session!!.onHide(); session!!.onHide()
                    assertEquals(listOf("promote", "start", "close", "demote"), events)
                    session!!.onShow(null, 0); session!!.onDestroy()
                    assertEquals(listOf("promote", "start", "close", "demote", "promote", "start", "close", "demote"), events)
                }
            }
        } finally { instrumentation.runOnMainSync { session?.onDestroy(); session?.window?.dismiss() } }
    }

    @Test fun deniedForegroundPromotionNeverCreatesAVoiceConnection() {
        val created = AtomicInteger()
        var session: ProactivePowerButtonSession? = null
        val capture = object : VoiceCaptureHost {
            override fun acquireCapture(owner: Any) { throw SecurityException("Test denial") }
            override fun releaseCapture(owner: Any) { fail("Unowned capture must not be released") }
        }
        try {
            ActivityScenario.launch<QuickAssistOverlayActivity>(Intent(Intent.ACTION_ASSIST).setPackage(context.packageName)).use { scenario ->
                scenario.onActivity { host ->
                    session = ProactivePowerButtonSession(host, captureHost = capture) {
                        created.incrementAndGet()
                        object : VoiceDictationClient {
                            override fun startListening() {}
                            override fun stopListening() {}
                            override fun cancel() {}
                            override fun close() {}
                        }
                    }
                    session!!.onCreate(); host.setContentView(session!!.onCreateContentView()); session!!.onShow(null, 0)
                    assertEquals(0, created.get())
                }
                waitUntil { textVisible(instrumentation.uiAutomation.rootInActiveWindow, "Android не разрешил включить микрофон") }
            }
        } finally { instrumentation.runOnMainSync { session?.onDestroy(); session?.window?.dismiss() } }
    }

    @Test fun dictationToggleStopsAndRestartsCleanlyWithinOverlay() = runBlocking {
        var session: ProactivePowerButtonSession? = null
        val callbacks = AtomicReference<VoiceDictationCallbacks>()
        val startCount = AtomicInteger()
        val stopCount = AtomicInteger()
        try {
            ActivityScenario.launch<QuickAssistOverlayActivity>(Intent(Intent.ACTION_ASSIST).setPackage(context.packageName)).use { scenario ->
                scenario.onActivity { host ->
                    session = ProactivePowerButtonSession(host) { received ->
                        callbacks.set(received)
                        object : VoiceDictationClient {
                            override fun startListening() {
                                startCount.incrementAndGet()
                                received.onState(DictationState(DictationState.Phase.LISTENING))
                            }
                            override fun stopListening() {
                                stopCount.incrementAndGet()
                                received.onState(DictationState(DictationState.Phase.IDLE))
                            }
                            override fun cancel() {}
                            override fun close() {}
                        }
                    }
                    session!!.onCreate(); host.setContentView(session!!.onCreateContentView()); session!!.onShow(null, 0)
                }
                waitUntil { callbacks.get() != null && startCount.get() == 1 }
                waitUntil { textVisible(instrumentation.uiAutomation.rootInActiveWindow, "Слушаю…") }
                waitUntil { clickContentDescription(instrumentation.uiAutomation.rootInActiveWindow, "Завершить и отправить голос") }
                assertEquals(1, stopCount.get())
                waitUntil { textVisible(instrumentation.uiAutomation.rootInActiveWindow, "Ассистент") }
                waitUntil { clickContentDescription(instrumentation.uiAutomation.rootInActiveWindow, "Голосовой ввод") }
                waitUntil { startCount.get() == 2 && textVisible(instrumentation.uiAutomation.rootInActiveWindow, "Слушаю…") }
            }
        } finally { instrumentation.runOnMainSync { session?.onDestroy(); session?.window?.dismiss() } }
    }

    @Test fun recognizedPartialTextRemainsVisibleWhileListeningAndClearsWhenSessionCloses() = runBlocking {
        var session: ProactivePowerButtonSession? = null
        val callbacks = AtomicReference<VoiceDictationCallbacks>()
        try {
            ActivityScenario.launch<QuickAssistOverlayActivity>(Intent(Intent.ACTION_ASSIST).setPackage(context.packageName)).use { scenario ->
                scenario.onActivity { host ->
                    session = ProactivePowerButtonSession(host) { received ->
                        callbacks.set(received)
                        object : VoiceDictationClient {
                            override fun startListening() {}
                            override fun stopListening() {}
                            override fun cancel() {}
                            override fun close() {}
                        }
                    }
                    session!!.onCreate()
                    host.setContentView(session!!.onCreateContentView())
                    session!!.onShow(null, 0)
                }
                waitUntil { callbacks.get() != null }
                callbacks.get().onState(
                    DictationState(DictationState.Phase.LISTENING, partialText = "Поставь таймер Тест на 30 секунд")
                )
                waitUntil { textVisible(instrumentation.uiAutomation.rootInActiveWindow, "Поставь таймер Тест на 30 секунд") }
                instrumentation.waitForIdleSync()
                scenario.onActivity { session!!.onHide(); session!!.onShow(null, 0) }
                waitUntil { !textVisible(instrumentation.uiAutomation.rootInActiveWindow, "Поставь таймер Тест на 30 секунд") }
            }
        } finally { instrumentation.runOnMainSync { session?.onDestroy(); session?.window?.dismiss() } }
    }

    @Test
    fun overlayRendersAndShowHideCyclesOwnLifecycleAndVoiceResources() {
        val started = AtomicInteger()
        val closed = AtomicInteger()
        var session: ProactivePowerButtonSession? = null
        try {
            ActivityScenario.launch<QuickAssistOverlayActivity>(Intent(Intent.ACTION_ASSIST).setPackage(context.packageName)).use { scenario ->
                lateinit var view: ComposeView
                val events = mutableListOf<Lifecycle.Event>()
                scenario.onActivity { host ->
                    session = ProactivePowerButtonSession(host) { _ ->
                        object : VoiceDictationClient {
                            override fun startListening() { started.incrementAndGet() }
                            override fun stopListening() = Unit
                            override fun cancel() = Unit
                            override fun close() { closed.incrementAndGet() }
                        }
                    }
                    session!!.onCreate()
                    view = session!!.onCreateContentView() as ComposeView
                    val owner = view.findViewTreeLifecycleOwner()!!
                    val savedStateOwner = view.findViewTreeSavedStateRegistryOwner()!!
                    assertNotSame(host, owner)
                    assertSame(owner, savedStateOwner)
                    assertEquals(Lifecycle.State.CREATED, owner.lifecycle.currentState)
                    val decor = session!!.window.window!!.decorView
                    assertSame(owner, decor.findViewTreeLifecycleOwner())
                    assertSame(savedStateOwner, decor.findViewTreeSavedStateRegistryOwner())
                    owner.lifecycle.addObserver(LifecycleEventObserver { _, event -> events.add(event) })
                    // Attach the real session content to a test host without changing the OS assistant.
                    host.setContentView(view)
                    session!!.onShow(null, 0)
                    session!!.onShow(null, 0)
                    assertEquals(1, started.get())
                    assertEquals(Lifecycle.State.RESUMED, owner.lifecycle.currentState)
                }
                waitUntil { textVisible(instrumentation.uiAutomation.rootInActiveWindow, "Ассистент") }
                scenario.onActivity {
                    assertTrue(view.hasComposition)
                    session!!.onHide()
                    session!!.onHide()
                    assertEquals(1, closed.get())
                    assertEquals(Lifecycle.State.CREATED, view.findViewTreeLifecycleOwner()!!.lifecycle.currentState)
                    assertTrue("Hiding must retain the composition for the next show", view.hasComposition)
                    session!!.onShow(null, 0)
                    assertEquals(2, started.get())
                    session!!.onDestroy() // The OS can destroy a visible session without onHide.
                    assertEquals(2, closed.get())
                    assertFalse(view.hasComposition)
                    assertEquals(Lifecycle.State.DESTROYED, view.findViewTreeLifecycleOwner()!!.lifecycle.currentState)
                    session!!.onShow(null, 0)
                    session!!.onHide()
                    session!!.onDestroy()
                    assertEquals(2, started.get())
                    assertEquals(2, closed.get())
                    assertEquals(listOf(
                        Lifecycle.Event.ON_CREATE, Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME,
                        Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP,
                        Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME,
                        Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY
                    ), events)
                }
            }
        } finally {
            instrumentation.runOnMainSync { session?.onDestroy(); session?.window?.dismiss() }
        }
    }

    @Test
    fun saveableCompositionSurvivesHideAndDisposesWithSessionAndItsCoroutines() {
        val entered = AtomicInteger()
        val disposed = AtomicInteger()
        val cancelled = AtomicInteger()
        var session: ProactivePowerButtonSession? = null
        try {
            ActivityScenario.launch<QuickAssistOverlayActivity>(Intent(Intent.ACTION_ASSIST).setPackage(context.packageName)).use { scenario ->
                lateinit var view: ComposeView
                scenario.onActivity { host ->
                    session = silentSession(host)
                    session!!.onCreate()
                    view = session!!.onCreateContentView() as ComposeView
                    view.setContent {
                        val count = rememberSaveable { mutableIntStateOf(7) }
                        DisposableEffect(Unit) {
                            entered.incrementAndGet()
                            onDispose { disposed.incrementAndGet() }
                        }
                        Text("Сохранённое состояние: ${count.intValue}")
                    }
                    host.setContentView(view)
                    session!!.onShow(null, 0)
                    view.findViewTreeLifecycleOwner()!!.lifecycleScope.launch {
                        try { awaitCancellation() } finally { cancelled.incrementAndGet() }
                    }
                }
                waitUntil { entered.get() == 1 }
                scenario.onActivity {
                    session!!.onHide()
                    assertEquals(0, disposed.get())
                    assertEquals(0, cancelled.get())
                    session!!.onShow(null, 0)
                    assertEquals(1, entered.get())
                    session!!.onDestroy()
                    assertFalse(view.hasComposition)
                }
                waitUntil { disposed.get() == 1 && cancelled.get() == 1 }
                scenario.onActivity { session!!.onDestroy() }
                assertEquals(1, disposed.get())
            }
        } finally {
            instrumentation.runOnMainSync { session?.onDestroy(); session?.window?.dismiss() }
        }
    }

    @Test
    fun newSessionsHaveIndependentOwnersAndUnshownSessionsCanBeDestroyed() {
        instrumentation.runOnMainSync {
            val first = silentSession(context)
            val second = silentSession(context)
            try {
                first.onCreate()
                second.onCreate()
                val firstView = first.onCreateContentView()
                val secondView = second.onCreateContentView()
                val firstOwner = firstView.findViewTreeLifecycleOwner()!!
                val secondOwner = secondView.findViewTreeLifecycleOwner()!!
                assertNotSame(firstOwner, secondOwner)
                assertNotSame(firstView.findViewTreeSavedStateRegistryOwner(), secondView.findViewTreeSavedStateRegistryOwner())
                first.onDestroy()
                assertEquals(Lifecycle.State.DESTROYED, firstOwner.lifecycle.currentState)
                assertEquals(Lifecycle.State.CREATED, secondOwner.lifecycle.currentState)
            } finally {
                first.onDestroy()
                second.onDestroy()
                first.window.dismiss()
                second.window.dismiss()
            }
        }
    }

    private fun silentSession(sessionContext: android.content.Context) = ProactivePowerButtonSession(sessionContext) { _ ->
        object : VoiceDictationClient {
            override fun startListening() = Unit
            override fun stopListening() = Unit
            override fun cancel() = Unit
            override fun close() = Unit
        }
    }

    private fun clickContentDescription(node: AccessibilityNodeInfo?, desc: String): Boolean {
        if (node == null) return false
        if (node.contentDescription?.toString() == desc) {
            var target: AccessibilityNodeInfo? = node
            while (target != null && !target.isClickable) target = target.parent
            return target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
        return (0 until node.childCount).any { clickContentDescription(node.getChild(it), desc) }
    }

    private fun textVisible(node: AccessibilityNodeInfo?, text: String): Boolean {
        if (node == null) return false
        if (node.text?.contains(text) == true) return true
        return (0 until node.childCount).any { textVisible(node.getChild(it), text) }
    }

    private fun clickText(node: AccessibilityNodeInfo?, text: String): Boolean {
        if (node == null) return false
        if (node.text?.contains(text) == true) {
            var target: AccessibilityNodeInfo? = node
            while (target != null && !target.isClickable) target = target.parent
            return target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
        return (0 until node.childCount).any { clickText(node.getChild(it), text) }
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10000
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        fail("Session composition did not reach the expected state")
    }
}
