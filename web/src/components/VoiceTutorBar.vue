<template>
  <div class="voice-bar" :class="`state-${voiceState}`">
    <div class="voice-left">
      <a-button
        :type="micActive ? 'default' : 'primary'"
        shape="round"
        size="small"
        :disabled="disabled || !classroomId"
        @click="toggleVoice"
      >
        {{ micActive ? '结束语音' : '开启语音对话' }}
      </a-button>

      <div class="wave-box">
        <canvas ref="waveCanvasRef" width="128" height="28" class="wave-canvas"></canvas>
      </div>

      <span class="voice-status">{{ statusLabel }}</span>
      <span v-if="ttsMode === 'CLOUD_OPENAI_COMPAT'" class="mode-badge">云端高清语音</span>
    </div>

    <div class="voice-right">
      <span v-if="statusPill" class="event-pill">{{ statusPill }}</span>
      <a-button
        v-if="voiceState === 'speaking'"
        size="small"
        shape="round"
        @click="triggerManualBargeIn"
      >
        随时插话
      </a-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { message } from 'ant-design-vue'
import { buildVoiceWsUrl, SafetyDecision, TutorCitation, TutorTurnView } from '../api/client'

interface SpeechRecognitionAlternativeLike {
  transcript: string
}

interface SpeechRecognitionResultLike {
  isFinal: boolean
  0: SpeechRecognitionAlternativeLike
}

interface SpeechRecognitionEventLike {
  resultIndex: number
  results: ArrayLike<SpeechRecognitionResultLike>
}

interface SpeechRecognitionLike {
  lang: string
  continuous: boolean
  interimResults: boolean
  onresult: ((event: SpeechRecognitionEventLike) => void) | null
  onerror: ((event: { error: string }) => void) | null
  onend: (() => void) | null
  start: () => void
  stop: () => void
}

interface TtsQueueItem {
  generationId: number
  seq: number
  text: string
  startMs: number
  endMs: number
  estimatedMs: number
  audioBase64?: string
  audioMimeType?: string
}

type VoiceUiState = 'idle' | 'listening' | 'thinking' | 'speaking'
type SpeechMode = 'CLOUD_OPENAI_COMPAT' | 'BROWSER_FALLBACK'

const TARGET_PCM_RATE = 16000
const PCM_FRAME_SAMPLES = 2048

const props = defineProps<{
  classroomId?: number
  coursewareId: number | null
  disabled?: boolean
}>()

const emit = defineEmits<{
  citation: [citations: TutorCitation[]]
  turnComplete: [turn: TutorTurnView]
  safetyBlocked: [messageText: string, details?: SafetyDecision]
}>()

const waveCanvasRef = ref<HTMLCanvasElement | null>(null)
const micActive = ref(false)
const voiceState = ref<VoiceUiState>('idle')
const statusPill = ref('')
const asrMode = ref<SpeechMode>('BROWSER_FALLBACK')
const ttsMode = ref<SpeechMode>('BROWSER_FALLBACK')

let ws: WebSocket | null = null
let recognition: SpeechRecognitionLike | null = null
let captureCtx: AudioContext | null = null
let playbackCtx: AudioContext | null = null
let activeAudioSource: AudioBufferSourceNode | null = null
let analyser: AnalyserNode | null = null
let pcmProcessor: ScriptProcessorNode | null = null
let silentGain: GainNode | null = null
let mediaStream: MediaStream | null = null
let pcmPending: number[] = []
let waveFrameId = 0

let activeGenerationId = 0
let ttsQueue: TtsQueueItem[] = []
let speakingNow = false
let playbackStartTs = 0
let currentPlayedMs = 0
let progressTimer = 0
let pillTimer = 0

const statusLabel = computed(() => {
  if (!micActive.value) return '语音私教就绪'
  switch (voiceState.value) {
    case 'listening':
      return '正在聆听…'
    case 'thinking':
      return '正在思考…'
    case 'speaking':
      return '正在讲解（可直接打断）'
    default:
      return '已连接'
  }
})

function flashPill(text: string) {
  statusPill.value = text
  window.clearTimeout(pillTimer)
  pillTimer = window.setTimeout(() => {
    statusPill.value = ''
  }, 3600)
}

function sendWs(payload: Record<string, unknown>) {
  if (ws && ws.readyState === WebSocket.OPEN) {
    ws.send(JSON.stringify(payload))
  }
}

function syncContext() {
  if (!props.classroomId) return
  sendWs({
    type: 'session.start',
    classroomId: props.classroomId,
    coursewareId: props.coursewareId,
  })
}

function stopActiveAudioSource() {
  if (activeAudioSource) {
    activeAudioSource.onended = null
    try {
      activeAudioSource.stop()
      activeAudioSource.disconnect()
    } catch {
      // 忽略已结束节点
    }
    activeAudioSource = null
  }
}

function cancelLocalTts() {
  ttsQueue = []
  speakingNow = false
  window.clearInterval(progressTimer)
  progressTimer = 0
  stopActiveAudioSource()
  const synth = typeof window !== 'undefined' ? window.speechSynthesis : undefined
  if (synth) {
    synth.cancel()
  }
}

function decodeBase64ToArrayBuffer(b64: string): ArrayBuffer {
  const binary = window.atob(b64)
  const bytes = new Uint8Array(binary.length)
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i)
  }
  return bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength)
}

function finishSegment(seg: TtsQueueItem) {
  currentPlayedMs = seg.endMs
  speakingNow = false
  if (seg.generationId === activeGenerationId) {
    playNextSegment()
  }
}

function speakWithBrowserSynthesis(next: TtsQueueItem) {
  const synth = typeof window !== 'undefined' ? window.speechSynthesis : undefined
  if (synth) {
    const utter = new SpeechSynthesisUtterance(next.text)
    utter.lang = 'zh-CN'
    utter.rate = 1.05
    utter.onend = () => finishSegment(next)
    utter.onerror = () => finishSegment(next)
    synth.speak(utter)
  } else {
    globalThis.setTimeout(() => finishSegment(next), Math.min(next.estimatedMs, 2200))
  }
}

async function playCloudAudioChunk(next: TtsQueueItem) {
  if (!next.audioBase64) {
    speakWithBrowserSynthesis(next)
    return
  }
  try {
    if (!playbackCtx || playbackCtx.state === 'closed') {
      playbackCtx = new AudioContext()
    }
    if (playbackCtx.state === 'suspended') {
      await playbackCtx.resume()
    }
    const audioBuf = decodeBase64ToArrayBuffer(next.audioBase64)
    const decoded = await playbackCtx.decodeAudioData(audioBuf)
    // 解码耗时期间若已被学员打断，立即丢弃过期音频块
    if (!micActive.value || next.generationId !== activeGenerationId) {
      speakingNow = false
      return
    }
    const source = playbackCtx.createBufferSource()
    source.buffer = decoded
    source.connect(playbackCtx.destination)
    activeAudioSource = source
    source.onended = () => {
      if (activeAudioSource === source) {
        activeAudioSource = null
      }
      finishSegment(next)
    }
    source.start(0)
  } catch {
    if (micActive.value && next.generationId === activeGenerationId) {
      speakWithBrowserSynthesis(next)
    } else {
      speakingNow = false
    }
  }
}

function playNextSegment() {
  if (speakingNow) return
  const next = ttsQueue.shift()
  if (!next) {
    if (voiceState.value === 'speaking') {
      sendWs({ type: 'playback.done', generationId: activeGenerationId })
      voiceState.value = micActive.value ? 'listening' : 'idle'
    }
    return
  }
  if (next.generationId !== activeGenerationId) {
    playNextSegment()
    return
  }
  speakingNow = true
  voiceState.value = 'speaking'
  playbackStartTs = performance.now() - next.startMs
  currentPlayedMs = next.startMs

  window.clearInterval(progressTimer)
  progressTimer = window.setInterval(() => {
    if (!speakingNow) return
    currentPlayedMs = Math.max(next.startMs, Math.round(performance.now() - playbackStartTs))
    sendWs({
      type: 'playback.progress',
      generationId: activeGenerationId,
      playedMs: currentPlayedMs,
    })
  }, 180)

  if (next.audioBase64) {
    void playCloudAudioChunk(next)
  } else {
    speakWithBrowserSynthesis(next)
  }
}

function connectWebSocket(): Promise<void> {
  return new Promise((resolve, reject) => {
    if (ws && ws.readyState === WebSocket.OPEN) {
      syncContext()
      resolve()
      return
    }
    const socket = new WebSocket(buildVoiceWsUrl())
    socket.binaryType = 'arraybuffer'
    ws = socket

    socket.onopen = () => {
      syncContext()
      resolve()
    }
    socket.onerror = () => {
      reject(new Error('语音通道连接失败'))
    }
    socket.onclose = () => {
      if (ws === socket) {
        ws = null
      }
      if (micActive.value) {
        stopVoice()
      }
    }
    socket.onmessage = (event) => {
      try {
        handleServerEvent(JSON.parse(String(event.data)))
      } catch {
        // 忽略非法帧
      }
    }
  })
}

function handleServerEvent(msg: Record<string, unknown>) {
  const type = String(msg.type || '')
  if (type === 'session_ready') {
    asrMode.value = msg.asrMode === 'CLOUD_OPENAI_COMPAT' ? 'CLOUD_OPENAI_COMPAT' : 'BROWSER_FALLBACK'
    ttsMode.value = msg.ttsMode === 'CLOUD_OPENAI_COMPAT' ? 'CLOUD_OPENAI_COMPAT' : 'BROWSER_FALLBACK'
    // 仅在未配置云端 ASR 时启用浏览器原生听写兜底
    if (micActive.value && asrMode.value === 'BROWSER_FALLBACK' && !recognition) {
      startSpeechRecognition()
    } else if (asrMode.value === 'CLOUD_OPENAI_COMPAT' && recognition) {
      stopSpeechRecognition()
    }
    return
  }
  if (type === 'asr_transcript') {
    const text = String(msg.text || '').trim()
    if (text) {
      voiceState.value = 'thinking'
      flashPill(text.length > 14 ? `听到：${text.slice(0, 14)}…` : `听到：${text}`)
    }
    return
  }
  if (type === 'citation' && Array.isArray(msg.citations)) {
    emit('citation', msg.citations as TutorCitation[])
    return
  }
  if (type === 'backchannel_ack') {
    flashPill('收到回应，继续讲解')
    return
  }
  if (type === 'barge_in_flush') {
    activeGenerationId = Number(msg.generationId || 0)
    cancelLocalTts()
    voiceState.value = 'listening'
    const latency = Number(msg.latencyMs || 1)
    flashPill(`已即时打断 · ${latency}ms`)
    return
  }
  if (type === 'tts_chunk') {
    const genId = Number(msg.generationId || 0)
    if (genId < activeGenerationId) return
    if (genId > activeGenerationId) {
      activeGenerationId = genId
      cancelLocalTts()
    }
    ttsQueue.push({
      generationId: genId,
      seq: Number(msg.seq || 0),
      text: String(msg.text || ''),
      startMs: Number(msg.startMs || 0),
      endMs: Number(msg.endMs || 0),
      estimatedMs: Number(msg.estimatedMs || 800),
      audioBase64: typeof msg.audioBase64 === 'string' ? msg.audioBase64 : undefined,
      audioMimeType: typeof msg.audioMimeType === 'string' ? msg.audioMimeType : undefined,
    })
    playNextSegment()
    return
  }
  if (type === 'turn_complete') {
    const latency = Number(msg.firstChunkLatencyMs || 0)
    if (latency > 0) {
      flashPill(`首响 ${latency}ms`)
    }
    emit('turnComplete', {
      turnId: Number(msg.turnId || Date.now()),
      classroomId: Number(msg.classroomId || props.classroomId || 0),
      coursewareId: msg.coursewareId ? Number(msg.coursewareId) : null,
      question: String(msg.question || ''),
      answer: String(msg.answer || ''),
      engineMode: 'VOICE_DUPLEX',
      tokensUsed: 0,
      citations: (msg.citations as TutorCitation[]) || [],
      createdAt: new Date().toISOString(),
    })
    return
  }
  if (type === 'safety_blocked') {
    cancelLocalTts()
    stopVoice()
    emit('safetyBlocked', String(msg.message || '当前时段已开启休息保护'), msg.details as SafetyDecision | undefined)
  }
}

function stopSpeechRecognition() {
  if (recognition) {
    recognition.onend = null
    try {
      recognition.stop()
    } catch {
      // 忽略停止异常
    }
    recognition = null
  }
}

function startSpeechRecognition() {
  const win = window as unknown as {
    SpeechRecognition?: new () => SpeechRecognitionLike
    webkitSpeechRecognition?: new () => SpeechRecognitionLike
  }
  const Ctor = win.SpeechRecognition || win.webkitSpeechRecognition
  if (!Ctor) {
    flashPill('当前浏览器不支持原生听写，可配置云端语音或在下方输入同步播报')
    return
  }
  const rec = new Ctor()
  rec.lang = 'zh-CN'
  rec.continuous = true
  rec.interimResults = true
  rec.onresult = (event) => {
    for (let i = event.resultIndex; i < event.results.length; i++) {
      const result = event.results[i]
      const text = result[0]?.transcript?.trim() || ''
      if (!text) continue
      sendWs({
        type: result.isFinal ? 'speech.final' : 'speech.partial',
        text,
        playedMs: currentPlayedMs,
      })
      if (result.isFinal) {
        voiceState.value = 'thinking'
      }
    }
  }
  rec.onerror = () => {
    // 无麦克风或用户取消权限时保持文本+语音通道可用
  }
  rec.onend = () => {
    if (micActive.value && asrMode.value === 'BROWSER_FALLBACK') {
      try {
        rec.start()
      } catch {
        // 忽略重复启动
      }
    }
  }
  recognition = rec
  try {
    rec.start()
  } catch {
    // 忽略启动受限
  }
}

function downsampleToPcm16(input: Float32Array, inputRate: number): Int16Array {
  if (inputRate <= TARGET_PCM_RATE) {
    const out = new Int16Array(input.length)
    for (let i = 0; i < input.length; i++) {
      const s = Math.max(-1, Math.min(1, input[i]))
      out[i] = s < 0 ? Math.round(s * 32768) : Math.round(s * 32767)
    }
    return out
  }
  const ratio = inputRate / TARGET_PCM_RATE
  const outLen = Math.max(1, Math.floor(input.length / ratio))
  const out = new Int16Array(outLen)
  let offsetResult = 0
  let offsetBuffer = 0
  while (offsetResult < outLen) {
    const nextOffsetBuffer = Math.min(input.length, Math.round((offsetResult + 1) * ratio))
    let accum = 0
    let count = 0
    for (let i = offsetBuffer; i < nextOffsetBuffer; i++) {
      accum += input[i]
      count++
    }
    const sample = count > 0 ? Math.max(-1, Math.min(1, accum / count)) : 0
    out[offsetResult] = sample < 0 ? Math.round(sample * 32768) : Math.round(sample * 32767)
    offsetResult++
    offsetBuffer = nextOffsetBuffer
  }
  return out
}

function startWaveformAndPcmCapture() {
  // 立即启动波形绘制，麦克风权限探测异步挂载，避免权限弹窗或无麦环境阻塞波形渲染
  window.cancelAnimationFrame(waveFrameId)
  drawWave()
  if (!navigator.mediaDevices?.getUserMedia) {
    analyser = null
    return
  }
  navigator.mediaDevices
    .getUserMedia({
      audio: {
        echoCancellation: true,
        noiseSuppression: true,
        autoGainControl: true,
      },
    })
    .then((stream) => {
      if (!micActive.value) {
        stream.getTracks().forEach((t) => t.stop())
        return
      }
      mediaStream = stream
      captureCtx = new AudioContext()
      const src = captureCtx.createMediaStreamSource(stream)
      analyser = captureCtx.createAnalyser()
      analyser.fftSize = 64
      src.connect(analyser)

      // 实时下采样为 16kHz 单声道 Int16 PCM 二进制帧，推给服务端 VAD 与云端 ASR
      pcmPending = []
      pcmProcessor = captureCtx.createScriptProcessor(2048, 1, 1)
      silentGain = captureCtx.createGain()
      silentGain.gain.value = 0
      const sampleRate = captureCtx.sampleRate
      pcmProcessor.onaudioprocess = (ev) => {
        if (!micActive.value || !ws || ws.readyState !== WebSocket.OPEN) return
        const channel = ev.inputBuffer.getChannelData(0)
        const downsampled = downsampleToPcm16(channel, sampleRate)
        for (let i = 0; i < downsampled.length; i++) {
          pcmPending.push(downsampled[i])
        }
        while (pcmPending.length >= PCM_FRAME_SAMPLES) {
          const frame = new Int16Array(pcmPending.splice(0, PCM_FRAME_SAMPLES))
          ws.send(frame.buffer)
        }
      }
      src.connect(pcmProcessor)
      pcmProcessor.connect(silentGain)
      silentGain.connect(captureCtx.destination)
    })
    .catch(() => {
      analyser = null
    })
}

function drawWave() {
  const canvas = waveCanvasRef.value
  if (!canvas) return
  const ctx = canvas.getContext('2d')
  if (!ctx) return
  const w = canvas.width
  const h = canvas.height
  ctx.clearRect(0, 0, w, h)

  const bars = 18
  const barW = 3
  const gap = (w - bars * barW) / (bars - 1)
  const freqData = analyser ? new Uint8Array(analyser.frequencyBinCount) : null
  if (analyser && freqData) {
    analyser.getByteFrequencyData(freqData)
  }

  const now = performance.now() / 180
  for (let i = 0; i < bars; i++) {
    let amp = 0.14
    if (micActive.value) {
      if (freqData && voiceState.value !== 'speaking') {
        amp = Math.max(0.16, freqData[i % freqData.length] / 255)
      } else if (voiceState.value === 'speaking') {
        amp = 0.25 + 0.55 * Math.abs(Math.sin(now + i * 0.55))
      } else {
        amp = 0.16 + 0.14 * Math.abs(Math.sin(now * 0.6 + i * 0.4))
      }
    }
    const barH = Math.max(4, Math.round(amp * (h - 4)))
    const x = i * (barW + gap)
    const y = (h - barH) / 2
    ctx.fillStyle =
      voiceState.value === 'speaking'
        ? '#f59e0b'
        : micActive.value
          ? '#2563eb'
          : '#cbd5e1'
    ctx.beginPath()
    ctx.roundRect(x, y, barW, barH, 2)
    ctx.fill()
  }

  if (micActive.value) {
    waveFrameId = window.requestAnimationFrame(drawWave)
  }
}

async function toggleVoice() {
  if (micActive.value) {
    stopVoice()
    return
  }
  try {
    // 在用户点击手势内预先解锁 AudioContext，避免云端音频播放被浏览器自动播放策略拦截
    if (!playbackCtx || playbackCtx.state === 'closed') {
      playbackCtx = new AudioContext()
    }
    if (playbackCtx.state === 'suspended') {
      void playbackCtx.resume().catch(() => {})
    }
    await connectWebSocket()
    micActive.value = true
    voiceState.value = 'listening'
    if (asrMode.value === 'BROWSER_FALLBACK') {
      startSpeechRecognition()
    }
    startWaveformAndPcmCapture()
  } catch (err) {
    message.error(err instanceof Error ? err.message : '开启语音失败')
    stopVoice()
  }
}

function stopVoice() {
  micActive.value = false
  voiceState.value = 'idle'
  cancelLocalTts()
  window.cancelAnimationFrame(waveFrameId)
  stopSpeechRecognition()
  pcmPending = []
  if (pcmProcessor) {
    pcmProcessor.onaudioprocess = null
    try {
      pcmProcessor.disconnect()
    } catch {
      // 忽略断开异常
    }
    pcmProcessor = null
  }
  if (silentGain) {
    try {
      silentGain.disconnect()
    } catch {
      // 忽略断开异常
    }
    silentGain = null
  }
  if (mediaStream) {
    mediaStream.getTracks().forEach((t) => t.stop())
    mediaStream = null
  }
  if (captureCtx) {
    void captureCtx.close().catch(() => {})
    captureCtx = null
  }
  if (playbackCtx) {
    void playbackCtx.close().catch(() => {})
    playbackCtx = null
  }
  analyser = null
  if (ws) {
    ws.close()
    ws = null
  }
  drawWave()
}

function triggerManualBargeIn() {
  sendWs({ type: 'barge_in', playedMs: currentPlayedMs })
}

/**
 * 供父组件在语音模式下发送文字追问时走同一全双工 WebSocket（自动支持播报中即时打断）。
 */
async function sendUtteranceOverVoice(text: string): Promise<boolean> {
  if (!micActive.value) return false
  await connectWebSocket()
  sendWs({
    type: 'speech.final',
    text,
    playedMs: currentPlayedMs,
  })
  voiceState.value = 'thinking'
  return true
}

defineExpose({ sendUtteranceOverVoice, stopVoice })

watch(
  () => [props.classroomId, props.coursewareId] as const,
  () => {
    if (micActive.value) {
      syncContext()
    }
  }
)

onMounted(() => {
  drawWave()
})

onBeforeUnmount(() => {
  stopVoice()
})
</script>

<style scoped>
.voice-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 12px;
  background: #f8fafc;
  border-bottom: 1px solid #e2e8f0;
  flex-wrap: wrap;
}

.voice-bar.state-speaking {
  background: #fffbeb;
  border-bottom-color: #fde68a;
}

.voice-bar.state-listening {
  background: #eff6ff;
  border-bottom-color: #bfdbfe;
}

.voice-left,
.voice-right {
  display: flex;
  align-items: center;
  gap: 10px;
}

.wave-box {
  display: flex;
  align-items: center;
}

.wave-canvas {
  display: block;
}

.voice-status {
  font-size: 12px;
  color: #475569;
  font-weight: 500;
}

.mode-badge {
  font-size: 11px;
  padding: 1px 7px;
  border-radius: 999px;
  background: #e0f2fe;
  color: #0369a1;
  border: 1px solid #bae6fd;
}

.event-pill {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  background: #ecfdf5;
  color: #047857;
  border: 1px solid #a7f3d0;
}
</style>
