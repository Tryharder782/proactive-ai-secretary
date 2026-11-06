package ai.lifemanager.escalator

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ai.lifemanager.escalator.mcp.ProactiveMcpAppFunctionService
import ai.lifemanager.escalator.voice.ProactiveRecognitionService
import ai.lifemanager.escalator.voice.ProactiveVoiceSessionService
import ai.lifemanager.escalator.voice.QuickAssistOverlayActivity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.xmlpull.v1.XmlPullParser

@RunWith(AndroidJUnit4::class)
class ComponentWiringTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun everyDeclaredComponentHasTheCorrectAndroidBaseClass() {
        val flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
            PackageManager.GET_RECEIVERS or PackageManager.MATCH_DISABLED_COMPONENTS
        val info = context.packageManager.getPackageInfo(context.packageName, flags)
        val loader = context.classLoader
        val applicationClass = info.applicationInfo!!.className ?: Application::class.java.name
        assertTrue(Application::class.java.isAssignableFrom(loader.loadClass(applicationClass)))
        info.activities.orEmpty().forEach { assertTrue(it.name, Activity::class.java.isAssignableFrom(loader.loadClass(it.name))) }
        info.services.orEmpty().forEach { assertTrue(it.name, Service::class.java.isAssignableFrom(loader.loadClass(it.name))) }
        info.receivers.orEmpty().forEach { assertTrue(it.name, BroadcastReceiver::class.java.isAssignableFrom(loader.loadClass(it.name))) }
        val appFunctions = info.services.orEmpty().single { it.name == ProactiveMcpAppFunctionService::class.java.name }
        assertTrue(appFunctions.exported)
        assertTrue(appFunctions.enabled)
        assertEquals("android.permission.BIND_APP_FUNCTION_SERVICE", appFunctions.permission)
        assertTrue(Service::class.java.isAssignableFrom(ProactiveMcpAppFunctionService::class.java))
        assertFalse(info.services.orEmpty().any { it.name == "androidx.appfunctions.service.ExtensionAppFunctionService" })
    }

    @Test
    fun voiceMetadataResolvesProtectedFrameworkComponents() {
        val services = context.packageManager.queryIntentServices(
            Intent(VoiceInteractionService.SERVICE_INTERFACE).setPackage(context.packageName), PackageManager.GET_META_DATA
        )
        assertEquals(1, services.size)
        val voiceService = services.single().serviceInfo
        assertEquals(Manifest.permission.BIND_VOICE_INTERACTION, voiceService.permission)
        voiceService.loadXmlMetaData(context.packageManager, "android.voice_interaction").use { xml ->
            assertNotNull(xml)
            while (xml.eventType != XmlPullParser.START_TAG) xml.next()
            assertEquals("voice-interaction-service", xml.name)
            val namespace = "http://schemas.android.com/apk/res/android"
            val session = xml.getAttributeValue(namespace, "sessionService")
            val recognition = xml.getAttributeValue(namespace, "recognitionService")
            val settings = xml.getAttributeValue(namespace, "settingsActivity")
            assertEquals(ProactiveVoiceSessionService::class.java.name, session)
            assertEquals(ProactiveRecognitionService::class.java.name, recognition)
            assertEquals(MainActivity::class.java.name, settings)
            assertTrue(RecognitionService::class.java.isAssignableFrom(context.classLoader.loadClass(recognition)))
            val sessionInfo = context.packageManager.getServiceInfo(ComponentName(context.packageName, session), 0)
            assertTrue(sessionInfo.exported)
            assertEquals(Manifest.permission.BIND_VOICE_INTERACTION, sessionInfo.permission)
            val recognizerInfo = context.packageManager.getServiceInfo(
                ComponentName(context.packageName, recognition), PackageManager.GET_META_DATA
            )
            assertTrue(recognizerInfo.exported)
            assertEquals("android.permission.BIND_SPEECH_RECOGNITION", recognizerInfo.permission)
            recognizerInfo.loadXmlMetaData(context.packageManager, "android.speech").use { recognizerXml ->
                assertNotNull(recognizerXml)
                while (recognizerXml.eventType != XmlPullParser.START_TAG) recognizerXml.next()
                assertEquals("recognition-service", recognizerXml.name)
                assertEquals("false", recognizerXml.getAttributeValue(namespace, "selectableAsDefault"))
            }
            assertTrue(context.packageManager.getActivityInfo(ComponentName(context.packageName, settings), 0).enabled)
        }
    }

    @Test
    fun assistIntentStartsAndRecreatesTheFallbackActivity() {
        val intent = Intent(Intent.ACTION_ASSIST).setPackage(context.packageName)
        val resolved = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        assertNotNull(resolved)
        assertEquals(QuickAssistOverlayActivity::class.java.name, resolved!!.activityInfo.name)
        ActivityScenario.launch<QuickAssistOverlayActivity>(intent).use { scenario ->
            scenario.onActivity { assertFalse(it.isFinishing) }
            scenario.recreate()
            scenario.onActivity { assertFalse(it.isFinishing) }
        }
    }

    @Test
    fun recognitionAdapterReturnsAnExplicitErrorInsteadOfInventingSpeech() {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            // This test never opens audio; the framework checks the client's permission before dispatch.
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        }
        val received = CountDownLatch(1)
        val error = AtomicInteger(-1)
        var recognizer: SpeechRecognizer? = null
        try {
            instrumentation.runOnMainSync {
                recognizer = SpeechRecognizer.createSpeechRecognizer(context, ComponentName(context, ProactiveRecognitionService::class.java)).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onError(code: Int) { error.set(code); received.countDown() }
                        override fun onResults(results: Bundle?) { received.countDown() }
                        override fun onReadyForSpeech(params: Bundle?) = Unit
                        override fun onBeginningOfSpeech() = Unit
                        override fun onRmsChanged(rmsdB: Float) = Unit
                        override fun onBufferReceived(buffer: ByteArray?) = Unit
                        override fun onEndOfSpeech() = Unit
                        override fun onPartialResults(partialResults: Bundle?) = Unit
                        override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    })
                    startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    ))
                }
            }
            assertTrue("Recognition callback timed out", received.await(15, TimeUnit.SECONDS))
            assertEquals(SpeechRecognizer.ERROR_CLIENT, error.get())
        } finally {
            instrumentation.runOnMainSync { recognizer?.destroy() }
        }
    }
}
