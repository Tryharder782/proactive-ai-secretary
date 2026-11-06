package ai.lifemanager.escalator.voice

import ai.lifemanager.escalator.live.LiveConnection

/** A single visible session's voice resources, released on hide or destruction. */
interface VoiceSessionConnection : LiveConnection
