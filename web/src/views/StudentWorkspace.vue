<template>
  <div class="workspace-shell">
    <div class="workspace-bar">
      <a-space wrap>
        <a-select
          v-model:value="selectedClassroomId"
          style="width: 210px"
          placeholder="选择班级"
          :options="classroomOptions"
          @change="onClassroomChanged"
        />
        <a-select
          v-model:value="selectedCoursewareId"
          style="width: 260px"
          placeholder="选择已下发教材"
          :options="coursewareOptions"
          @change="onCoursewareChanged"
        />
        <div class="mode-switch">
          <button
            type="button"
            class="mode-btn"
            :class="{ active: workspaceMode === 'tutor' }"
            @click="workspaceMode = 'tutor'"
          >
            私教对话
          </button>
          <button
            type="button"
            class="mode-btn"
            :class="{ active: workspaceMode === 'quiz' }"
            @click="workspaceMode = 'quiz'"
          >
            随堂测验
            <span v-if="dueReviews.length > 0" class="review-dot">{{ dueReviews.length }}</span>
          </button>
        </div>
      </a-space>
      <div class="safety-pill" v-if="safetyStatus && safetyStatus.audienceType === 'AUDIENCE_CHILD'" :class="{ blocked: !safetyStatus.allowedNow }">
        <span>今日已学 {{ safetyStatus.usedMinutesToday }} / {{ safetyStatus.dailyLimitMinutes }} 分钟</span>
        <span>· 夜间休息 {{ safetyStatus.curfewStart }}-{{ safetyStatus.curfewEnd }}</span>
      </div>
    </div>

    <!-- 三栏分屏工作区：左学习记录 + 中全双工语音与对话 + 右 PDF 原页高亮 -->
    <div class="tri-layout">
      <aside class="history-pane">
        <div class="history-header">
          <span>学习记录</span>
          <span class="history-count">{{ turns.length }}</span>
        </div>
        <div class="history-list">
          <div v-if="turns.length === 0" class="history-empty">暂无提问记录</div>
          <button
            v-for="turn in reversedTurns"
            :key="`hist-${turn.turnId}`"
            type="button"
            class="history-item"
            :class="{ active: activeTurnId === turn.turnId }"
            @click="selectHistoryTurn(turn)"
          >
            <div class="history-q">{{ turn.question }}</div>
            <div class="history-meta" v-if="turn.citations.length > 0">
              <span>P.{{ turn.citations[0].pageNo }}</span>
            </div>
          </button>
        </div>
      </aside>

      <section class="chat-pane">
        <a-alert
          v-if="blockedNotice"
          type="warning"
          show-icon
          :message="blockedNotice"
          class="blocked-banner"
        />

        <template v-if="workspaceMode === 'tutor'">
          <VoiceTutorBar
            ref="voiceBarRef"
            :classroom-id="selectedClassroomId"
            :courseware-id="selectedCoursewareId"
            :disabled="Boolean(blockedNotice)"
            @citation="onVoiceCitations"
            @turn-complete="onVoiceTurnComplete"
            @safety-blocked="onVoiceSafetyBlocked"
          />

          <div v-if="contextBudget" class="context-bar" :class="{ warn: contextBudget.shouldCompact }">
            <div class="context-info">
              <span>
                上下文 {{ contextBudget.totalUsedTokens }} / {{ contextBudget.maxContextTokens }} tokens
                （{{ Math.round(contextBudget.utilizationRatio * 100) }}%）
              </span>
              <span v-if="contextBudget.compactedTurnCount > 0" class="compact-stat">
                · 已压缩 {{ contextBudget.compactedTurnCount }} 轮，省 {{ contextBudget.totalTokensSaved }} tokens
              </span>
            </div>
            <div class="context-actions">
              <a-button
                v-if="contextBudget.latestSummary"
                type="link"
                size="small"
                @click="showSummary = !showSummary"
              >
                {{ showSummary ? '收起摘要' : '查看摘要' }}
              </a-button>
              <a-button
                size="small"
                :loading="compacting"
                :disabled="!selectedClassroomId || contextBudget.activeTurnCount <= contextBudget.keepRecentTurns"
                @click="handleCompactSession"
              >
                压缩会话
              </a-button>
            </div>
          </div>
          <div v-if="showSummary && contextBudget?.latestSummary" class="summary-drawer">
            {{ contextBudget.latestSummary }}
          </div>

          <div class="messages-scroll" ref="messagesRef">
          <div v-if="turns.length === 0" class="welcome-box">
            <h3>开始学习</h3>
            <p>文字提问或点击上方开启语音对话，均可同步定位教材出处。</p>
          </div>

          <div
            v-for="turn in turns"
            :key="turn.turnId"
            :data-turn-id="turn.turnId"
            class="turn-group"
          >
            <div class="bubble bubble-user">
              <div class="bubble-role">我</div>
              <div class="bubble-text">{{ turn.question }}</div>
            </div>
            <div class="bubble bubble-tutor">
              <div class="bubble-role">AI 私教</div>
              <div class="bubble-text">{{ turn.answer }}</div>
              <div v-if="turn.citations.length > 0" class="citation-list">
                <button
                  v-for="(cite, idx) in turn.citations"
                  :key="`${turn.turnId}-${cite.boxId}-${idx}`"
                  type="button"
                  class="citation-chip"
                  :class="{ active: isCitationActive(cite) }"
                  @click="focusCitation(cite, turn.citations)"
                >
                  <span class="citation-page">P.{{ cite.pageNo }}</span>
                  <span class="citation-excerpt">{{ compactExcerpt(cite.excerpt) }}</span>
                </button>
              </div>
            </div>
          </div>
        </div>

          <div class="composer">
            <a-textarea
              v-model:value="questionInput"
              :rows="2"
              :disabled="asking || Boolean(blockedNotice)"
              placeholder="输入你的问题（Ctrl+Enter 发送）"
              @keydown.ctrl.enter.prevent="handleAsk"
            />
            <div class="composer-footer">
              <span class="hint-text">Ctrl + Enter 发送</span>
              <a-button
                type="primary"
                :loading="asking"
                :disabled="!selectedClassroomId || !questionInput.trim() || Boolean(blockedNotice)"
                @click="handleAsk"
              >
                发送
              </a-button>
            </div>
          </div>
        </template>

        <QuizPanel
          v-else
          :classroom-id="selectedClassroomId"
          :quizzes="quizzes"
          :due-reviews="dueReviews"
          :disabled="Boolean(blockedNotice)"
          @focus-citation="onQuizFocusCitation"
          @updated="onQuizUpdated"
          @safety-blocked="onVoiceSafetyBlocked"
        />
      </section>

      <section class="pdf-pane">
        <PdfHighlightViewer
          :courseware-id="selectedCoursewareId"
          :classroom-id="selectedClassroomId"
          :title="activeCoursewareTitle"
          :highlights="activeHighlights"
          :focus-page="focusPage"
          :active-box-id="activeBoxId"
        />
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { message } from 'ant-design-vue'
import PdfHighlightViewer from '../components/PdfHighlightViewer.vue'
import QuizPanel from '../components/QuizPanel.vue'
import VoiceTutorBar from '../components/VoiceTutorBar.vue'
import {
  api,
  ApiError,
  ClassroomView,
  ContextBudgetView,
  CoursewareView,
  QuizDetailView,
  ReviewCardView,
  SafetyStatusView,
  TutorCitation,
  TutorTurnView,
} from '../api/client'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const classrooms = ref<ClassroomView[]>([])
const coursewares = ref<CoursewareView[]>([])
const turns = ref<TutorTurnView[]>([])
const quizzes = ref<QuizDetailView[]>([])
const dueReviews = ref<ReviewCardView[]>([])
const workspaceMode = ref<'tutor' | 'quiz'>('tutor')

const selectedClassroomId = ref<number | undefined>(undefined)
const selectedCoursewareId = ref<number | null>(null)
const activeHighlights = ref<TutorCitation[]>([])
const focusPage = ref<number | null>(null)
const activeBoxId = ref<number | null>(null)
const activeTurnId = ref<number | null>(null)

const safetyStatus = ref<SafetyStatusView | null>(null)
const contextBudget = ref<ContextBudgetView | null>(null)
const compacting = ref(false)
const showSummary = ref(false)
const blockedNotice = ref('')
const questionInput = ref('')
const asking = ref(false)
const messagesRef = ref<HTMLDivElement | null>(null)
const voiceBarRef = ref<InstanceType<typeof VoiceTutorBar> | null>(null)

const reversedTurns = computed(() => [...turns.value].reverse())

const classroomOptions = computed(() =>
  classrooms.value.map((c) => ({ label: `${c.name} (${c.subject})`, value: c.id }))
)

const coursewareOptions = computed(() =>
  coursewares.value.map((cw) => ({
    label: `${cw.title} (${cw.pageCount}页)`,
    value: cw.id,
  }))
)

const activeCoursewareTitle = computed(
  () => coursewares.value.find((c) => c.id === selectedCoursewareId.value)?.title || ''
)

function compactExcerpt(text: string) {
  const clean = text.replace(/\s+/g, ' ').trim()
  return clean.length > 26 ? `${clean.slice(0, 26)}…` : clean
}

function isCitationActive(cite: TutorCitation) {
  return (
    activeBoxId.value === cite.boxId &&
    focusPage.value === cite.pageNo &&
    selectedCoursewareId.value === cite.coursewareId
  )
}

function focusCitation(cite: TutorCitation, group: TutorCitation[]) {
  selectedCoursewareId.value = cite.coursewareId
  activeHighlights.value = group.filter((c) => c.coursewareId === cite.coursewareId)
  focusPage.value = cite.pageNo
  activeBoxId.value = cite.boxId
}

function selectHistoryTurn(turn: TutorTurnView) {
  activeTurnId.value = turn.turnId
  if (turn.citations.length > 0) {
    focusCitation(turn.citations[0], turn.citations)
  }
  const el = messagesRef.value?.querySelector(`[data-turn-id="${turn.turnId}"]`)
  el?.scrollIntoView({ behavior: 'smooth', block: 'center' })
}

function onVoiceCitations(citations: TutorCitation[]) {
  if (citations.length > 0) {
    focusCitation(citations[0], citations)
  }
}

async function onVoiceTurnComplete(turn: TutorTurnView) {
  turns.value.push(turn)
  activeTurnId.value = turn.turnId
  if (turn.citations.length > 0) {
    focusCitation(turn.citations[0], turn.citations)
  }
  await Promise.all([loadSafety(), loadContextBudget()])
  await scrollChatBottom()
}

async function onVoiceSafetyBlocked(messageText: string) {
  blockedNotice.value = messageText
  message.warning(messageText)
  await loadSafety()
}

function onQuizFocusCitation(cite: TutorCitation) {
  focusCitation(cite, [cite])
}

async function onQuizUpdated() {
  await Promise.all([loadQuizzesAndReviews(), loadSafety()])
}

async function loadQuizzesAndReviews() {
  if (!selectedClassroomId.value) return
  try {
    const [qList, rList] = await Promise.all([
      api.listClassroomQuizzes(selectedClassroomId.value),
      api.listDueReviews(selectedClassroomId.value),
    ])
    quizzes.value = qList
    dueReviews.value = rList
  } catch {
    quizzes.value = []
    dueReviews.value = []
  }
}

async function scrollChatBottom() {
  await nextTick()
  if (messagesRef.value) {
    messagesRef.value.scrollTop = messagesRef.value.scrollHeight
  }
}

async function loadSafety() {
  if (!auth.user) return
  try {
    const st = await api.getSafetyStatus(auth.user.userId, selectedClassroomId.value)
    safetyStatus.value = st
    blockedNotice.value = st.allowedNow ? '' : st.statusMessage
  } catch {
    safetyStatus.value = null
  }
}

async function onClassroomChanged() {
  if (!selectedClassroomId.value) return
  const list = await api.listClassroomCourseware(selectedClassroomId.value)
  coursewares.value = list
  selectedCoursewareId.value = list.length > 0 ? list[0].id : null
  activeHighlights.value = []
  focusPage.value = 1
  activeBoxId.value = null
  await Promise.all([loadHistory(), loadSafety(), loadQuizzesAndReviews()])
}

async function onCoursewareChanged() {
  activeHighlights.value = []
  focusPage.value = 1
  activeBoxId.value = null
  await loadHistory()
}

async function loadContextBudget() {
  if (!selectedClassroomId.value) return
  try {
    contextBudget.value = await api.getContextStatus(selectedClassroomId.value, selectedCoursewareId.value)
  } catch {
    contextBudget.value = null
  }
}

async function handleCompactSession() {
  if (!selectedClassroomId.value) return
  compacting.value = true
  try {
    const res = await api.compactTutorSession(selectedClassroomId.value, selectedCoursewareId.value)
    contextBudget.value = res.budgetStatus
    if (res.compacted) {
      showSummary.value = true
      message.success(`已压缩 ${res.compactedTurnCount} 轮早期对话，节省 ${res.tokensSaved} tokens`)
    } else {
      message.info('当前对话轮次未超过保留阈值，暂无需压缩')
    }
  } catch (err) {
    message.error(err instanceof Error ? err.message : '压缩会话失败')
  } finally {
    compacting.value = false
  }
}

async function loadHistory() {
  if (!selectedClassroomId.value) return
  const [hist] = await Promise.all([
    api.listTutorHistory(selectedClassroomId.value, selectedCoursewareId.value),
    loadContextBudget(),
  ])
  turns.value = hist
  if (turns.value.length > 0) {
    const last = turns.value[turns.value.length - 1]
    activeTurnId.value = last.turnId
    if (last.citations.length > 0) {
      focusCitation(last.citations[0], last.citations)
    }
  }
  await scrollChatBottom()
}

async function handleAsk() {
  if (!selectedClassroomId.value || !questionInput.value.trim()) return
  const q = questionInput.value.trim()

  // 若语音会话已开启，文字追问同步走全双工通道（播报中直接触发打断并朗读新回复）
  if (voiceBarRef.value) {
    const handledByVoice = await voiceBarRef.value.sendUtteranceOverVoice(q)
    if (handledByVoice) {
      questionInput.value = ''
      return
    }
  }

  asking.value = true
  try {
    const res = await api.askTutor(selectedClassroomId.value, selectedCoursewareId.value, q)
    questionInput.value = ''
    const turn: TutorTurnView = {
      turnId: res.turnId,
      classroomId: res.classroomId,
      coursewareId: res.coursewareId,
      question: res.question,
      answer: res.answer,
      engineMode: res.engineMode,
      tokensUsed: res.tokensUsed,
      citations: res.citations,
      createdAt: new Date().toISOString(),
    }
    turns.value.push(turn)
    activeTurnId.value = turn.turnId
    if (res.contextBudget) {
      contextBudget.value = res.contextBudget
    }
    if (res.citations.length > 0) {
      focusCitation(res.citations[0], res.citations)
    }
    await loadSafety()
    await scrollChatBottom()
  } catch (err) {
    if (err instanceof ApiError && (err.status === 429 || err.code.startsWith('MINOR_'))) {
      blockedNotice.value = err.message
      message.warning(err.message)
      await loadSafety()
    } else {
      message.error(err instanceof Error ? err.message : '提问失败')
    }
  } finally {
    asking.value = false
  }
}

onMounted(async () => {
  classrooms.value = await api.listClassrooms()
  if (classrooms.value.length > 0) {
    selectedClassroomId.value = classrooms.value[0].id
    await onClassroomChanged()
  } else {
    await loadSafety()
  }
})
</script>

<style scoped>
.workspace-shell {
  height: calc(100vh - 56px);
  display: flex;
  flex-direction: column;
  padding: 12px 16px 16px;
  gap: 12px;
}

.workspace-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.safety-pill {
  background: #f0fdf4;
  color: #15803d;
  border: 1px solid #bbf7d0;
  padding: 5px 12px;
  border-radius: 999px;
  font-size: 13px;
  font-weight: 500;
  display: flex;
  gap: 6px;
}

.safety-pill.blocked {
  background: #fff7ed;
  color: #c2410c;
  border-color: #fed7aa;
}

.tri-layout {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: 210px minmax(340px, 0.95fr) minmax(420px, 1.2fr);
  gap: 12px;
}

.history-pane {
  display: flex;
  flex-direction: column;
  background: #ffffff;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  overflow: hidden;
  min-height: 0;
}

.history-header {
  padding: 10px 12px;
  border-bottom: 1px solid #e2e8f0;
  font-size: 13px;
  font-weight: 600;
  color: #334155;
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.history-count {
  font-size: 11px;
  padding: 1px 7px;
  border-radius: 999px;
  background: #f1f5f9;
  color: #64748b;
}

.history-list {
  flex: 1;
  overflow-y: auto;
  padding: 8px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.history-empty {
  text-align: center;
  color: #94a3b8;
  font-size: 12px;
  padding: 20px 8px;
}

.history-item {
  text-align: left;
  border: 1px solid transparent;
  background: #f8fafc;
  border-radius: 8px;
  padding: 8px 10px;
  cursor: pointer;
  transition: all 0.15s ease;
}

.history-item:hover {
  background: #eff6ff;
  border-color: #bfdbfe;
}

.history-item.active {
  background: #eff6ff;
  border-color: #60a5fa;
}

.history-q {
  font-size: 12px;
  color: #1e293b;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  line-height: 1.45;
}

.history-meta {
  margin-top: 4px;
  font-size: 11px;
  color: #64748b;
}

.chat-pane {
  display: flex;
  flex-direction: column;
  background: #ffffff;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  overflow: hidden;
  min-height: 0;
}

.blocked-banner {
  border-radius: 0;
}

.context-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 6px 12px;
  background: #f8fafc;
  border-bottom: 1px solid #e2e8f0;
  font-size: 12px;
  color: #475569;
  flex-wrap: wrap;
}

.context-bar.warn {
  background: #fffbeb;
  border-bottom-color: #fde68a;
  color: #92400e;
}

.context-info {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
}

.compact-stat {
  color: #0f766e;
  font-weight: 500;
}

.context-actions {
  display: flex;
  align-items: center;
  gap: 4px;
}

.summary-drawer {
  padding: 8px 12px;
  background: #f0f9ff;
  border-bottom: 1px solid #bae6fd;
  font-size: 12px;
  line-height: 1.5;
  color: #0c4a6e;
  white-space: pre-wrap;
}

.messages-scroll {
  flex: 1;
  overflow-y: auto;
  padding: 16px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.welcome-box {
  margin: auto;
  text-align: center;
  max-width: 300px;
  color: #64748b;
}

.welcome-box h3 {
  color: #0f172a;
  margin-bottom: 6px;
}

.turn-group {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.bubble {
  padding: 12px 14px;
  border-radius: 12px;
  line-height: 1.6;
  font-size: 14px;
  white-space: pre-wrap;
}

.bubble-user {
  align-self: flex-end;
  max-width: 86%;
  background: #eff6ff;
  border: 1px solid #bfdbfe;
  color: #0f172a;
}

.bubble-tutor {
  align-self: flex-start;
  max-width: 94%;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  color: #0f172a;
}

.bubble-role {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  font-weight: 600;
  color: #64748b;
  margin-bottom: 4px;
}

.citation-list {
  margin-top: 10px;
  padding-top: 8px;
  border-top: 1px solid #e2e8f0;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.citation-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 100%;
  border: 1px solid #e2e8f0;
  background: #ffffff;
  color: #334155;
  border-radius: 8px;
  padding: 4px 9px;
  font-size: 12px;
  cursor: pointer;
  transition: all 0.15s ease;
}

.citation-chip:hover {
  border-color: #93c5fd;
  background: #eff6ff;
  color: #1d4ed8;
}

.citation-chip.active {
  border-color: #60a5fa;
  background: #eff6ff;
  color: #1e40af;
}

.citation-page {
  font-weight: 700;
  font-size: 11px;
  padding: 1px 5px;
  border-radius: 4px;
  background: #f1f5f9;
  color: #475569;
  flex-shrink: 0;
}

.citation-chip.active .citation-page {
  background: #dbeafe;
  color: #1d4ed8;
}

.citation-excerpt {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.composer {
  padding: 12px;
  border-top: 1px solid #e2e8f0;
  background: #f8fafc;
}

.composer-footer {
  margin-top: 8px;
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.hint-text {
  font-size: 12px;
  color: #94a3b8;
}

.pdf-pane {
  min-height: 0;
  height: 100%;
}

.mode-switch {
  display: inline-flex;
  background: #f1f5f9;
  padding: 2px;
  border-radius: 999px;
  gap: 2px;
}

.mode-btn {
  border: none;
  background: transparent;
  color: #475569;
  padding: 4px 12px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.mode-btn.active {
  background: #fff;
  color: #1d4ed8;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08);
}

.review-dot {
  background: #f59e0b;
  color: #fff;
  border-radius: 999px;
  padding: 0 6px;
  font-size: 11px;
  line-height: 16px;
}

@media (max-width: 1160px) {
  .tri-layout {
    grid-template-columns: minmax(320px, 1fr) minmax(380px, 1.2fr);
  }
  .history-pane {
    display: none;
  }
}

@media (max-width: 900px) {
  .tri-layout {
    grid-template-columns: 1fr;
  }
}
</style>
