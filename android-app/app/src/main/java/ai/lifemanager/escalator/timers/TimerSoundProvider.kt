package ai.lifemanager.escalator.timers

import android.content.Context

object TimerSoundProvider {
    @Volatile var create: (Context) -> TimerSound = { NativeTimerSound(it) }
}
