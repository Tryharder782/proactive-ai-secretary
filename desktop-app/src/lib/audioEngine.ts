export function bytesToBase64(bytes: Uint8Array): string {
  let binary = "";
  const chunkSize = 0x8000;
  for (let i = 0; i < bytes.length; i += chunkSize) {
    const slice = bytes.subarray(i, i + chunkSize);
    binary += String.fromCharCode(...slice);
  }
  return btoa(binary);
}

export function base64ToBytes(b64: string): Uint8Array {
  const binary = atob(b64);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

export function downsampleFloatToPcm16(
  input: Float32Array,
  inputSampleRate: number,
  targetRate = 16000
): Int16Array {
  if (inputSampleRate === targetRate) {
    const out = new Int16Array(input.length);
    for (let i = 0; i < input.length; i++) {
      const s = Math.max(-1, Math.min(1, input[i]));
      out[i] = s < 0 ? s * 0x8000 : s * 0x7fff;
    }
    return out;
  }
  const ratio = inputSampleRate / targetRate;
  const newLength = Math.max(1, Math.round(input.length / ratio));
  const result = new Int16Array(newLength);
  let offsetResult = 0;
  let offsetBuffer = 0;
  while (offsetResult < newLength) {
    const nextOffsetBuffer = Math.min(input.length, Math.round((offsetResult + 1) * ratio));
    let accum = 0;
    let count = 0;
    for (let i = offsetBuffer; i < nextOffsetBuffer; i++) {
      accum += input[i];
      count++;
    }
    const sample = count > 0 ? accum / count : 0;
    const clamped = Math.max(-1, Math.min(1, sample));
    result[offsetResult] = clamped < 0 ? clamped * 0x8000 : clamped * 0x7fff;
    offsetResult++;
    offsetBuffer = nextOffsetBuffer;
  }
  return result;
}

export class LiveAudioEngine {
  private captureCtx: AudioContext | null = null;
  private playbackCtx: AudioContext | null = null;
  private stream: MediaStream | null = null;
  private sourceNode: MediaStreamAudioSourceNode | null = null;
  private processorNode: ScriptProcessorNode | null = null;
  private activeSources: Set<AudioBufferSourceNode> = new Set();
  private nextPlayTime = 0;
  private micMuted = false;

  async startCapture(
    onPcmChunk: (b64: string) => void,
    onVolume: (rms: number) => void
  ): Promise<void> {
    await this.stopCapture();
    this.stream = await navigator.mediaDevices.getUserMedia({
      audio: {
        channelCount: 1,
        echoCancellation: true,
        noiseSuppression: true,
        autoGainControl: true,
      },
    });
    const Ctx = window.AudioContext || (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
    this.captureCtx = new Ctx();
    if (this.captureCtx.state === "suspended") {
      await this.captureCtx.resume();
    }
    this.sourceNode = this.captureCtx.createMediaStreamSource(this.stream);
    this.processorNode = this.captureCtx.createScriptProcessor(2048, 1, 1);

    let pendingPcm: number[] = [];
    const SAMPLES_PER_CHUNK = 640; // 40ms @ 16kHz = 1280 bytes

    this.processorNode.onaudioprocess = (ev) => {
      if (this.micMuted || !this.captureCtx) {
        onVolume(0);
        return;
      }
      const input = ev.inputBuffer.getChannelData(0);
      let sumSq = 0;
      for (let i = 0; i < input.length; i++) {
        sumSq += input[i] * input[i];
      }
      const rms = Math.sqrt(sumSq / Math.max(1, input.length));
      onVolume(Math.min(1, rms * 4.5));

      const downsampled = downsampleFloatToPcm16(input, this.captureCtx.sampleRate, 16000);
      for (let i = 0; i < downsampled.length; i++) {
        pendingPcm.push(downsampled[i]);
      }
      while (pendingPcm.length >= SAMPLES_PER_CHUNK) {
        const chunk = new Int16Array(pendingPcm.splice(0, SAMPLES_PER_CHUNK));
        onPcmChunk(bytesToBase64(new Uint8Array(chunk.buffer)));
      }
    };

    const muteGain = this.captureCtx.createGain();
    muteGain.gain.value = 0;
    this.sourceNode.connect(this.processorNode);
    this.processorNode.connect(muteGain);
    muteGain.connect(this.captureCtx.destination);
  }

  setMuted(muted: boolean): void {
    this.micMuted = muted;
  }

  enqueuePcm24kBase64(b64: string): void {
    const raw = base64ToBytes(b64);
    if (raw.byteLength < 2) return;

    if (!this.playbackCtx) {
      const Ctx = window.AudioContext || (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
      this.playbackCtx = new Ctx({ sampleRate: 24000 });
    }
    if (this.playbackCtx.state === "suspended") {
      void this.playbackCtx.resume();
    }

    const sampleCount = Math.floor(raw.byteLength / 2);
    const view = new DataView(raw.buffer, raw.byteOffset, sampleCount * 2);
    const floatBuf = new Float32Array(sampleCount);
    for (let i = 0; i < sampleCount; i++) {
      floatBuf[i] = view.getInt16(i * 2, true) / 32768;
    }

    const audioBuffer = this.playbackCtx.createBuffer(1, sampleCount, 24000);
    audioBuffer.copyToChannel(floatBuf, 0);

    const src = this.playbackCtx.createBufferSource();
    src.buffer = audioBuffer;
    src.connect(this.playbackCtx.destination);

    const now = this.playbackCtx.currentTime;
    const startAt = Math.max(now + 0.02, this.nextPlayTime);
    this.nextPlayTime = startAt + audioBuffer.duration;
    this.activeSources.add(src);
    src.onended = () => {
      this.activeSources.delete(src);
    };
    src.start(startAt);
  }

  interruptPlayback(): void {
    for (const src of this.activeSources) {
      try {
        src.stop();
      } catch {
        // already stopped
      }
    }
    this.activeSources.clear();
    if (this.playbackCtx) {
      this.nextPlayTime = this.playbackCtx.currentTime;
    } else {
      this.nextPlayTime = 0;
    }
  }

  async stopCapture(): Promise<void> {
    if (this.processorNode) {
      this.processorNode.onaudioprocess = null;
      this.processorNode.disconnect();
      this.processorNode = null;
    }
    if (this.sourceNode) {
      this.sourceNode.disconnect();
      this.sourceNode = null;
    }
    if (this.stream) {
      for (const track of this.stream.getTracks()) {
        track.stop();
      }
      this.stream = null;
    }
    if (this.captureCtx) {
      await this.captureCtx.close().catch(() => {});
      this.captureCtx = null;
    }
  }

  async dispose(): Promise<void> {
    this.interruptPlayback();
    await this.stopCapture();
    if (this.playbackCtx) {
      await this.playbackCtx.close().catch(() => {});
      this.playbackCtx = null;
    }
  }
}

let activeAudioEl: HTMLAudioElement | null = null;

export function stopSpokenAudio(): void {
  if (activeAudioEl) {
    activeAudioEl.pause();
    activeAudioEl.src = "";
    activeAudioEl = null;
  }
  if (typeof window !== "undefined" && "speechSynthesis" in window) {
    window.speechSynthesis.cancel();
  }
}

export async function playWavBase64(b64: string): Promise<void> {
  stopSpokenAudio();
  const audio = new Audio(`data:audio/wav;base64,${b64}`);
  activeAudioEl = audio;
  await audio.play();
}

export function stripMarkdownForSpeech(markdown: string): string {
  return markdown
    .replace(/```[\s\S]*?```/g, " блок кода ")
    .replace(/`([^`]+)`/g, "$1")
    .replace(/^#{1,6}\s+/gm, "")
    .replace(/[*_~>-]+/g, " ")
    .replace(/\[([^\]]+)\]\([^)]+\)/g, "$1")
    .replace(/\s+/g, " ")
    .trim();
}

export function speakRussianText(
  text: string,
  ttsAudioBase64?: string | null,
  onDone?: () => void
): void {
  stopSpokenAudio();
  if (ttsAudioBase64) {
    const audio = new Audio(`data:audio/wav;base64,${ttsAudioBase64}`);
    activeAudioEl = audio;
    audio.onended = () => {
      activeAudioEl = null;
      onDone?.();
    };
    audio.onerror = () => {
      activeAudioEl = null;
      speakRussianFallback(text, onDone);
    };
    void audio.play().catch(() => speakRussianFallback(text, onDone));
    return;
  }
  speakRussianFallback(text, onDone);
}

function speakRussianFallback(text: string, onDone?: () => void): void {
  if (typeof window === "undefined" || !("speechSynthesis" in window)) {
    onDone?.();
    return;
  }
  const clean = stripMarkdownForSpeech(text);
  if (!clean) {
    onDone?.();
    return;
  }
  const utt = new SpeechSynthesisUtterance(clean);
  utt.lang = "ru-RU";
  utt.rate = 1.04;
  utt.onend = () => onDone?.();
  utt.onerror = () => onDone?.();
  window.speechSynthesis.speak(utt);
}
