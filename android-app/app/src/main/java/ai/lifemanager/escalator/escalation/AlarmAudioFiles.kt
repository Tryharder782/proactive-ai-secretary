package ai.lifemanager.escalator.escalation

import android.content.Context
import android.util.AtomicFile
import android.util.Base64
import java.io.File

internal class AlarmAudioFiles(context: Context) {
    private val directory = File(context.filesDir, "alarm_audio")

    fun file(alarm: StoredAlarm): File? = alarm.audioFileName?.let { File(directory, it) }

    fun save(generation: String, base64: String?): String? {
        if (base64.isNullOrBlank()) return null
        require(generation.matches(Regex("[a-f0-9-]{36}")))
        require(base64.length <= 8 * 1024 * 1024) { "Alarm audio is too large" }
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        require(bytes.size >= 44 && bytes.copyOfRange(0, 4).decodeToString() == "RIFF" &&
            bytes.copyOfRange(8, 12).decodeToString() == "WAVE") { "Alarm audio must be WAV" }
        check(directory.isDirectory || directory.mkdirs())
        // Cache pre-synthesized TTS persistently so the alarm can speak offline, even after reboot.
        val name = "$generation.wav"
        val atomic = AtomicFile(File(directory, name))
        val output = atomic.startWrite()
        try {
            output.write(bytes)
            atomic.finishWrite(output)
        } catch (error: Exception) {
            atomic.failWrite(output)
            throw error
        }
        return name
    }

    fun collect(referenced: Set<String>) {
        // Called under the scheduler's storage mutex, including every audio writer.
        directory.listFiles()?.filter { it.isFile && it.name !in referenced }?.forEach { it.delete() }
    }
}
