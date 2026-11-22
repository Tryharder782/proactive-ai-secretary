package ai.lifemanager.escalator.voice

interface VoiceDictationCallbacks {
    fun onState(state: DictationState)
    fun onFinalResult(text: String)
}

interface VoiceDictationClient : AutoCloseable {
    fun startListening()
    fun stopListening()
    fun cancel()
    override fun close()
}
