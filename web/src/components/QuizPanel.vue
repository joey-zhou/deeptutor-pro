<template>
  <div class="quiz-panel">
    <div class="quiz-header">
      <div class="sub-tabs">
        <button
          type="button"
          class="sub-tab"
          :class="{ active: activeTab === 'quizzes' }"
          @click="activeTab = 'quizzes'"
        >
          随堂测验 ({{ quizzes.length }})
        </button>
        <button
          type="button"
          class="sub-tab"
          :class="{ active: activeTab === 'reviews' }"
          @click="activeTab = 'reviews'"
        >
          错题复练
          <span v-if="dueReviews.length > 0" class="due-badge">{{ dueReviews.length }}</span>
        </button>
      </div>
      <a-select
        v-if="activeTab === 'quizzes' && quizzes.length > 0"
        v-model:value="selectedQuizId"
        size="small"
        style="width: 220px"
        :options="quizOptions"
        @change="onQuizSelected"
      />
    </div>

    <!-- 随堂测验列表与作答 -->
    <div v-if="activeTab === 'quizzes'" class="quiz-scroll">
      <div v-if="!activeQuiz" class="empty-box">
        暂无随堂测验，讲师在教务台点击教材「生成随堂测验」后即可在此作答。
      </div>

      <template v-else>
        <div v-if="submitResult" class="result-banner" :class="{ high: submitResult.scorePercent >= 80 }">
          <div>
            <strong>本次得分 {{ submitResult.scorePercent }} 分</strong>
            <span>
              （{{ Number(submitResult.earnedPoints).toFixed(2) }} / {{ submitResult.totalCount }} 分，全对 {{ submitResult.correctCount }} 题）
            </span>
          </div>
          <a-button size="small" @click="resetAttempt">再测一次</a-button>
        </div>

        <div v-for="q in activeQuiz.questions" :key="q.id" class="q-card">
          <div class="q-top">
            <span class="q-seq">第 {{ q.seq }} 题</span>
            <span class="q-type" :class="{ multi: q.questionType === 'multiple_select' }">
              {{ q.questionType === 'multiple_select' ? '多选' : '单选' }}
            </span>
            <span class="q-topic">{{ q.topicName }}</span>
            <button type="button" class="loc-btn" @click="emitFocus(q.citation)">
              定位原文 P.{{ q.citation.pageNo }}
            </button>
          </div>
          <div class="q-prompt">{{ q.prompt }}</div>

          <div class="option-list">
            <button
              v-for="(opt, idx) in q.options"
              :key="`${q.id}-${idx}`"
              type="button"
              class="option-btn"
              :class="optionClass(q.id, idx)"
              :disabled="Boolean(submitResult) || disabled"
              @click="selectOption(q, idx)"
            >
              <span class="opt-letter">{{ LETTERS[idx] || idx + 1 }}</span>
              <span class="opt-text">{{ opt }}</span>
            </button>
          </div>

          <div
            v-if="gradedByQuestionId[q.id]"
            class="feedback-box"
            :class="gradedByQuestionId[q.id].correct ? 'ok' : gradedByQuestionId[q.id].gradeStatus === 'PARTIAL' ? 'partial' : 'wrong'"
          >
            <div class="feedback-title">
              {{ feedbackHeading(gradedByQuestionId[q.id]) }}
            </div>
            <div v-if="!gradedByQuestionId[q.id].correct" class="feedback-hint">
              {{ gradedByQuestionId[q.id].hintText }}
            </div>
            <div class="feedback-exp">{{ gradedByQuestionId[q.id].explanation }}</div>
          </div>
        </div>

        <div v-if="!submitResult" class="submit-row">
          <a-button
            type="primary"
            :loading="submitting"
            :disabled="disabled || answeredCount === 0"
            @click="handleSubmitQuiz"
          >
            提交批改（已选 {{ answeredCount }} / {{ activeQuiz.questions.length }} 题）
          </a-button>
        </div>
      </template>
    </div>

    <!-- SM-2 错题复练卡片 -->
    <div v-else class="quiz-scroll">
      <div v-if="dueReviews.length === 0" class="empty-box">
        今日暂无到期复练错题，继续保持！
      </div>

      <div v-for="card in dueReviews" :key="card.cardId" class="q-card">
        <div class="q-top">
          <span class="q-type" :class="{ multi: card.questionType === 'multiple_select' }">
            {{ card.questionType === 'multiple_select' ? '多选' : '单选' }}
          </span>
          <span class="q-topic">{{ card.topicName }}</span>
          <span class="review-meta">累计错 {{ card.wrongCount }} 次 · 当前间隔 {{ card.intervalDays }} 天</span>
          <button type="button" class="loc-btn" @click="emitFocus(card.citation)">
            定位原文 P.{{ card.citation.pageNo }}
          </button>
        </div>
        <div class="q-prompt">{{ card.prompt }}</div>

        <div class="option-list">
          <button
            v-for="(opt, idx) in card.options"
            :key="`${card.cardId}-${idx}`"
            type="button"
            class="option-btn"
            :class="{ selected: isReviewSelected(card.cardId, idx) }"
            :disabled="disabled || reviewingCardId === card.cardId"
            @click="selectReviewOption(card, idx)"
          >
            <span class="opt-letter">{{ LETTERS[idx] || idx + 1 }}</span>
            <span class="opt-text">{{ opt }}</span>
          </button>
        </div>

        <div class="review-actions">
          <a-checkbox v-model:checked="reviewConfident[card.cardId]">已熟练掌握</a-checkbox>
          <a-button
            type="primary"
            size="small"
            :loading="reviewingCardId === card.cardId"
            :disabled="disabled || (reviewSelections[card.cardId]?.length || 0) === 0"
            @click="handleSubmitReview(card)"
          >
            提交复练
          </a-button>
        </div>

        <div v-if="reviewFeedback[card.cardId]" class="feedback-box" :class="reviewFeedback[card.cardId].correct ? 'ok' : 'wrong'">
          <div class="feedback-title">
            {{
              reviewFeedback[card.cardId].correct
                ? reviewFeedback[card.cardId].status === 'MASTERED'
                  ? '已掌握，移出近期复习队列'
                  : `复练通过，下次复习：${reviewFeedback[card.cardId].intervalDays} 天后`
                : '还不够稳妥，已安排次日再练一次'
            }}
          </div>
          <div class="feedback-exp">{{ reviewFeedback[card.cardId].explanation }}</div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { message } from 'ant-design-vue'
import {
  api,
  ApiError,
  GradedQuestionResult,
  QuizDetailView,
  QuizQuestionView,
  QuizSubmitResult,
  ReviewCardView,
  ReviewSubmitResult,
  TutorCitation,
} from '../api/client'

const LETTERS = ['A', 'B', 'C', 'D', 'E', 'F']

const props = defineProps<{
  classroomId?: number
  quizzes: QuizDetailView[]
  dueReviews: ReviewCardView[]
  disabled?: boolean
}>()

const emit = defineEmits<{
  focusCitation: [citation: TutorCitation]
  updated: []
  safetyBlocked: [messageText: string]
}>()

const activeTab = ref<'quizzes' | 'reviews'>('quizzes')
const selectedQuizId = ref<number | undefined>(undefined)
const selections = reactive<Record<number, number[]>>({})
const submitResult = ref<QuizSubmitResult | null>(null)
const submitting = ref(false)

const reviewSelections = reactive<Record<number, number[]>>({})
const reviewConfident = reactive<Record<number, boolean>>({})
const reviewFeedback = reactive<Record<number, ReviewSubmitResult>>({})
const reviewingCardId = ref<number | null>(null)

const quizOptions = computed(() =>
  props.quizzes.map((q) => ({ label: `${q.title} (${q.questionCount}题)`, value: q.id }))
)

const activeQuiz = computed(() =>
  props.quizzes.find((q) => q.id === selectedQuizId.value) || props.quizzes[0] || null
)

const answeredCount = computed(() => {
  if (!activeQuiz.value) return 0
  return activeQuiz.value.questions.filter((q) => (selections[q.id]?.length || 0) > 0).length
})

const gradedByQuestionId = computed(() => {
  const map: Record<number, GradedQuestionResult> = {}
  if (submitResult.value) {
    for (const item of submitResult.value.results) {
      map[item.questionId] = item
    }
  }
  return map
})

watch(
  () => props.quizzes,
  (list) => {
    if (list.length > 0 && !list.some((q) => q.id === selectedQuizId.value)) {
      selectedQuizId.value = list[0].id
      resetAttempt()
    }
  },
  { immediate: true }
)

function onQuizSelected() {
  resetAttempt()
}

function resetAttempt() {
  submitResult.value = null
  for (const key of Object.keys(selections)) {
    delete selections[Number(key)]
  }
}

function selectOption(q: QuizQuestionView, idx: number) {
  if (q.questionType === 'multiple_select') {
    const cur = [...(selections[q.id] || [])]
    const pos = cur.indexOf(idx)
    if (pos >= 0) {
      cur.splice(pos, 1)
    } else {
      cur.push(idx)
    }
    selections[q.id] = cur.sort((a, b) => a - b)
  } else {
    selections[q.id] = [idx]
  }
}

function isReviewSelected(cardId: number, idx: number) {
  return (reviewSelections[cardId] || []).includes(idx)
}

function selectReviewOption(card: ReviewCardView, idx: number) {
  if (card.questionType === 'multiple_select') {
    const cur = [...(reviewSelections[card.cardId] || [])]
    const pos = cur.indexOf(idx)
    if (pos >= 0) {
      cur.splice(pos, 1)
    } else {
      cur.push(idx)
    }
    reviewSelections[card.cardId] = cur.sort((a, b) => a - b)
  } else {
    reviewSelections[card.cardId] = [idx]
  }
}

function optionClass(questionId: number, idx: number) {
  const graded = gradedByQuestionId.value[questionId]
  if (!graded) {
    return { selected: (selections[questionId] || []).includes(idx) }
  }
  const correctList = graded.correctIndices?.length ? graded.correctIndices : [graded.correctIndex]
  const selectedList = graded.selectedIndices?.length ? graded.selectedIndices : [graded.selectedIndex]
  return {
    correct: correctList.includes(idx),
    wrong: selectedList.includes(idx) && !correctList.includes(idx),
  }
}

function feedbackHeading(item: GradedQuestionResult) {
  if (item.correct) return '回答正确（满分）'
  if (item.gradeStatus === 'PARTIAL') {
    return `部分正确（得 ${Number(item.scoreRatio).toFixed(2)} 分，漏选已加入错题复练）`
  }
  return '再对照教材看看（已加入错题复练）'
}

function emitFocus(citation: TutorCitation) {
  emit('focusCitation', citation)
}

async function handleSubmitQuiz() {
  if (!activeQuiz.value) return
  const answers = activeQuiz.value.questions
    .filter((q) => (selections[q.id]?.length || 0) > 0)
    .map((q) => {
      const picks = selections[q.id]
      return { questionId: q.id, selectedIndex: picks[0], selectedIndices: picks }
    })
  if (answers.length === 0) return

  submitting.value = true
  try {
    const res = await api.submitQuiz(activeQuiz.value.id, answers)
    submitResult.value = res
    const firstWrong = res.results.find((r) => !r.correct)
    if (firstWrong) {
      emitFocus(firstWrong.citation)
    } else if (res.results.length > 0) {
      emitFocus(res.results[0].citation)
    }
    emit('updated')
  } catch (err) {
    if (err instanceof ApiError && (err.status === 429 || err.code.startsWith('MINOR_'))) {
      emit('safetyBlocked', err.message)
    } else {
      message.error(err instanceof Error ? err.message : '提交测验失败')
    }
  } finally {
    submitting.value = false
  }
}

async function handleSubmitReview(card: ReviewCardView) {
  const picks = reviewSelections[card.cardId]
  if (!picks || picks.length === 0) return
  reviewingCardId.value = card.cardId
  try {
    const res = await api.submitReviewCard(
      card.cardId,
      picks[0],
      Boolean(reviewConfident[card.cardId]),
      picks
    )
    reviewFeedback[card.cardId] = res
    emitFocus(res.citation)
    if (res.correct) {
      message.success(res.status === 'MASTERED' ? '该题已熟练掌握' : `已安排 ${res.intervalDays} 天后再次复习`)
      emit('updated')
    }
  } catch (err) {
    if (err instanceof ApiError && (err.status === 429 || err.code.startsWith('MINOR_'))) {
      emit('safetyBlocked', err.message)
    } else {
      message.error(err instanceof Error ? err.message : '提交复练失败')
    }
  } finally {
    reviewingCardId.value = null
  }
}
</script>

<style scoped>
.quiz-panel {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
}

.quiz-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 14px;
  border-bottom: 1px solid #e2e8f0;
  background: #f8fafc;
  flex-wrap: wrap;
}

.sub-tabs {
  display: flex;
  gap: 6px;
}

.sub-tab {
  border: 1px solid #cbd5e1;
  background: #fff;
  color: #334155;
  border-radius: 999px;
  padding: 4px 12px;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.sub-tab.active {
  background: #1d4ed8;
  border-color: #1d4ed8;
  color: #fff;
}

.due-badge {
  background: #f59e0b;
  color: #fff;
  border-radius: 999px;
  padding: 0 6px;
  font-size: 11px;
  line-height: 16px;
}

.quiz-scroll {
  flex: 1;
  overflow-y: auto;
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.empty-box {
  text-align: center;
  color: #64748b;
  font-size: 13px;
  padding: 48px 16px;
}

.result-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 14px;
  border-radius: 10px;
  background: #fffbeb;
  border: 1px solid #fde68a;
  color: #92400e;
  font-size: 13px;
}

.result-banner.high {
  background: #ecfdf5;
  border-color: #a7f3d0;
  color: #065f46;
}

.q-card {
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 12px 14px;
  background: #fff;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.q-top {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.q-seq {
  font-size: 12px;
  font-weight: 600;
  color: #1e293b;
}

.q-type {
  font-size: 11px;
  padding: 2px 7px;
  border-radius: 6px;
  background: #f1f5f9;
  color: #475569;
  font-weight: 600;
}

.q-type.multi {
  background: #ede9fe;
  color: #6d28d9;
}

.q-topic {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  background: #eff6ff;
  color: #1d4ed8;
}

.review-meta {
  font-size: 11px;
  color: #64748b;
}

.loc-btn {
  margin-left: auto;
  border: 1px solid #bae6fd;
  background: #f0f9ff;
  color: #0369a1;
  border-radius: 999px;
  padding: 2px 10px;
  font-size: 11px;
  cursor: pointer;
}

.loc-btn:hover {
  background: #e0f2fe;
}

.q-prompt {
  font-size: 13.5px;
  color: #0f172a;
  line-height: 1.55;
  font-weight: 500;
}

.option-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.option-btn {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  text-align: left;
  padding: 8px 10px;
  border-radius: 8px;
  border: 1px solid #e2e8f0;
  background: #f8fafc;
  color: #334155;
  font-size: 13px;
  cursor: pointer;
}

.option-btn:hover:not(:disabled) {
  border-color: #93c5fd;
  background: #eff6ff;
}

.option-btn.selected {
  border-color: #2563eb;
  background: #dbeafe;
  color: #1e3a8a;
}

.option-btn.correct {
  border-color: #10b981;
  background: #ecfdf5;
  color: #065f46;
}

.option-btn.wrong {
  border-color: #f59e0b;
  background: #fffbeb;
  color: #92400e;
}

.opt-letter {
  font-weight: 700;
  min-width: 18px;
}

.feedback-box {
  padding: 9px 11px;
  border-radius: 8px;
  font-size: 12.5px;
  line-height: 1.5;
}

.feedback-box.ok {
  background: #ecfdf5;
  border: 1px solid #a7f3d0;
  color: #065f46;
}

.feedback-box.wrong {
  background: #fffbeb;
  border: 1px solid #fde68a;
  color: #92400e;
}

.feedback-box.partial {
  background: #eff6ff;
  border: 1px solid #93c5fd;
  color: #1e40af;
}

.feedback-title {
  font-weight: 600;
  margin-bottom: 3px;
}

.feedback-hint {
  margin-bottom: 4px;
}

.submit-row,
.review-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 12px;
  padding-top: 4px;
}
</style>
