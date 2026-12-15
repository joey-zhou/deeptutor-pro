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

type VoiceUiState = 'idle' | 'listening' | 'thinking' | 'speaking'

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

let ws: WebSocket | null = null
let recognition: SpeechRecognitionLike | null = null
let audioCtx: AudioContext | null = null
let analyser: AnalyserNode | null = null
let mediaStream: MediaStream | null = null
let waveFrameId = 0

let activeGenerationId = 0
let ttsQueue: Array<{ generationId: number; seq: number; text: string; startMs: number; endMs: number; estimatedMs: number }> = []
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

function cancelLocalTts() {
  ttsQueue = []
  speakingNow = false
  window.clearInterval(progressTimer)
  progressTimer = 0
  if ('speechSynthesis' in window) {
    window.speechSynthesis.cancel()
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

  const synth = typeof window !== 'undefined' ? window.speechSynthesis : undefined
  if (synth) {
    const utter = new SpeechSynthesisUtterance(next.text)
    utter.lang = 'zh-CN'
    utter.rate = 1.05
    utter.onend = () => {
      currentPlayedMs = next.endMs
      speakingNow = false
      if (next.generationId === activeGenerationId) {
        playNextSegment()
      }
    }
    utter.onerror = () => {
      speakingNow = false
      if (next.generationId === activeGenerationId) {
        playNextSegment()
      }
    }
    synth.speak(utter)
  } else {
    globalThis.setTimeout(() => {
      currentPlayedMs = next.endMs
      speakingNow = false
      if (next.generationId === activeGenerationId) {
        playNextSegment()
      }
    }, Math.min(next.estimatedMs, 2200))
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

function startSpeechRecognition() {
  const win = window as unknown as {
    SpeechRecognition?: new () => SpeechRecognitionLike
    webkitSpeechRecognition?: new () => SpeechRecognitionLike
  }
  const Ctor = win.SpeechRecognition || win.webkitSpeechRecognition
  if (!Ctor) {
    flashPill('当前浏览器不支持原生语音听写，可在下方输入并同步语音播报')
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
    if (micActive.value) {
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

function startWaveform() {
  // 立即启动波形绘制，麦克风权限探测异步挂载，避免权限弹窗或无麦环境阻塞波形渲染
  window.cancelAnimationFrame(waveFrameId)
  drawWave()
  if (!navigator.mediaDevices?.getUserMedia) {
    analyser = null
    return
  }
  navigator.mediaDevices
    .getUserMedia({ audio: true })
    .then((stream) => {
      if (!micActive.value) {
        stream.getTracks().forEach((t) => t.stop())
        return
      }
      mediaStream = stream
      audioCtx = new AudioContext()
      const src = audioCtx.createMediaStreamSource(stream)
      analyser = audioCtx.createAnalyser()
      analyser.fftSize = 64
      src.connect(analyser)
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
    await connectWebSocket()
    micActive.value = true
    voiceState.value = 'listening'
    startSpeechRecognition()
    startWaveform()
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
  if (recognition) {
    recognition.onend = null
    try {
      recognition.stop()
    } catch {
      // 忽略停止异常
    }
    recognition = null
  }
  if (mediaStream) {
    mediaStream.getTracks().forEach((t) => t.stop())
    mediaStream = null
  }
  if (audioCtx) {
    void audioCtx.close().catch(() => {})
    audioCtx = null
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

.event-pill {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  background: #ecfdf5;
  color: #047857;
  border: 1px solid #a7f3d0;
}
</style>
