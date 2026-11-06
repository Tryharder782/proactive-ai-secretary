package ai.lifemanager.escalator.live

class AndroidLiveAudio(recordingAllowed: () -> Boolean) :
    LiveAudioDevice by ManagedLiveAudio(AndroidPcmAudioFactory(), recordingAllowed)
