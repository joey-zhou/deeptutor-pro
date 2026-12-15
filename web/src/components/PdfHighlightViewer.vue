<template>
  <div class="pdf-viewer">
    <div class="pdf-toolbar">
      <div class="pdf-title-wrap">
        <span class="pdf-doc-name">{{ title || '教材原文' }}</span>
      </div>
      <div class="pdf-controls" v-if="totalPages > 0">
        <a-button size="small" :disabled="currentPage <= 1" @click="goToPage(currentPage - 1)">上一页</a-button>
        <span class="page-indicator">{{ currentPage }} / {{ totalPages }}</span>
        <a-button size="small" :disabled="currentPage >= totalPages" @click="goToPage(currentPage + 1)">下一页</a-button>
        <a-button size="small" @click="adjustScale(-0.15)">-</a-button>
        <span class="scale-indicator">{{ Math.round(scale * 100) }}%</span>
        <a-button size="small" @click="adjustScale(0.15)">+</a-button>
      </div>
    </div>

    <div class="pdf-stage" ref="stageRef">
      <div v-if="!coursewareId" class="pdf-empty">
        <p>请选择班级教材开始学习</p>
      </div>
      <div v-else-if="loading" class="pdf-empty">
        <a-spin tip="正在加载教材..." />
      </div>
      <div v-else-if="loadError" class="pdf-empty">
        <a-alert type="error" :message="loadError" show-icon />
      </div>
      <div v-show="coursewareId && !loading && !loadError" class="pdf-canvas-shell" :style="shellStyle">
        <canvas ref="canvasRef" class="pdf-canvas"></canvas>
        <!-- 纯 Apache-2.0 PDFBox 归一化坐标原文高亮层 -->
        <div
          v-for="(box, idx) in pageHighlights"
          :key="`${box.boxId}-${idx}-${pulseTick}`"
          class="bbox-highlight"
          :class="isPrimaryBox(box, idx) ? 'bbox-primary' : 'bbox-secondary'"
          :style="boxStyle(box)"
          :title="box.excerpt"
        >
          <span v-if="pageHighlights.length > 1" class="bbox-index">{{ idx + 1 }}</span>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import * as pdfjsLib from 'pdfjs-dist'
import type { PDFDocumentProxy } from 'pdfjs-dist'
import { api, TutorCitation } from '../api/client'

pdfjsLib.GlobalWorkerOptions.workerSrc = new URL(
  'pdfjs-dist/build/pdf.worker.min.mjs',
  import.meta.url
).toString()

const props = defineProps<{
  coursewareId: number | null
  classroomId?: number
  title?: string
  highlights: TutorCitation[]
  focusPage?: number | null
  activeBoxId?: number | null
}>()

const canvasRef = ref<HTMLCanvasElement | null>(null)
const stageRef = ref<HTMLDivElement | null>(null)
const pdfDoc = shallowRef<PDFDocumentProxy | null>(null)

const loading = ref(false)
const loadError = ref('')
const totalPages = ref(0)
const currentPage = ref(1)
const scale = ref(1.0)
const userZoomed = ref(false)
const viewportWidth = ref(0)
const viewportHeight = ref(0)
const pulseTick = ref(0)

const pageHighlights = computed(() =>
  props.highlights.filter(
    (c) => c.coursewareId === props.coursewareId && c.pageNo === currentPage.value
  )
)

const shellStyle = computed(() => ({
  width: viewportWidth.value ? `${viewportWidth.value}px` : 'auto',
  height: viewportHeight.value ? `${viewportHeight.value}px` : 'auto',
}))

function isPrimaryBox(box: TutorCitation, idx: number) {
  if (props.activeBoxId != null) {
    return box.boxId === props.activeBoxId
  }
  return idx === 0
}

function boxStyle(box: TutorCitation) {
  // 四周微幅外扩留白，避免左侧琥珀高亮竖条紧贴首字
  return {
    left: `calc(${box.normX * 100}% - 6px)`,
    top: `calc(${box.normY * 100}% - 3px)`,
    width: `calc(${Math.max(box.normW * 100, 4)}% + 12px)`,
    height: `calc(${Math.max(box.normH * 100, 2.5)}% + 6px)`,
  }
}

async function loadDocument(coursewareId: number | null) {
  if (pdfDoc.value) {
    await pdfDoc.value.destroy().catch(() => {})
    pdfDoc.value = null
  }
  totalPages.value = 0
  loadError.value = ''
  if (!coursewareId) return

  loading.value = true
  try {
    const bytes = await api.fetchPdfBytes(coursewareId, props.classroomId)
    const task = pdfjsLib.getDocument({ data: bytes })
    const doc = await task.promise
    pdfDoc.value = doc
    totalPages.value = doc.numPages
    const targetPage =
      props.focusPage && props.focusPage >= 1 && props.focusPage <= doc.numPages
        ? props.focusPage
        : 1
    currentPage.value = targetPage
    loading.value = false
    await nextTick()
    await renderPage(targetPage)
  } catch (err) {
    loading.value = false
    loadError.value = err instanceof Error ? err.message : 'PDF 加载失败'
  }
}

async function renderPage(pageNo: number) {
  const doc = pdfDoc.value
  const canvas = canvasRef.value
  if (!doc || !canvas) return

  const page = await doc.getPage(pageNo)
  const dpr = window.devicePixelRatio || 1
  if (!userZoomed.value && stageRef.value) {
    const baseViewport = page.getViewport({ scale: 1.0 })
    const availableW = Math.max(340, stageRef.value.clientWidth - 68)
    scale.value = Math.round(Math.min(1.12, Math.max(0.78, availableW / baseViewport.width)) * 100) / 100
  }
  const viewport = page.getViewport({ scale: scale.value })
  viewportWidth.value = viewport.width
  viewportHeight.value = viewport.height

  canvas.width = Math.floor(viewport.width * dpr)
  canvas.height = Math.floor(viewport.height * dpr)
  canvas.style.width = `${viewport.width}px`
  canvas.style.height = `${viewport.height}px`

  const ctx = canvas.getContext('2d')
  if (!ctx) return
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
  await page.render({ canvasContext: ctx, viewport, canvas }).promise
  scrollToPrimaryHighlight()
}

function scrollToPrimaryHighlight() {
  if (!stageRef.value || pageHighlights.value.length === 0) return
  const primary =
    pageHighlights.value.find((b) => b.boxId === props.activeBoxId) || pageHighlights.value[0]
  const targetTop = primary.normY * viewportHeight.value - 120
  stageRef.value.scrollTo({ top: Math.max(0, targetTop), behavior: 'smooth' })
}

async function goToPage(pageNo: number) {
  if (!pdfDoc.value || pageNo < 1 || pageNo > totalPages.value) return
  currentPage.value = pageNo
  await renderPage(pageNo)
}

async function adjustScale(delta: number) {
  const next = Math.min(2.2, Math.max(0.75, Math.round((scale.value + delta) * 100) / 100))
  if (next === scale.value) return
  userZoomed.value = true
  scale.value = next
  await renderPage(currentPage.value)
}

watch(
  () => props.coursewareId,
  (newId) => {
    void loadDocument(newId)
  },
  { immediate: true }
)

watch(
  () => [props.focusPage, props.activeBoxId, props.highlights] as const,
  async ([nextFocus]) => {
    pulseTick.value++
    if (!pdfDoc.value) return
    if (nextFocus && nextFocus >= 1 && nextFocus <= totalPages.value && nextFocus !== currentPage.value) {
      currentPage.value = nextFocus
      await renderPage(nextFocus)
    } else {
      await nextTick()
      scrollToPrimaryHighlight()
    }
  },
  { deep: true }
)

onBeforeUnmount(() => {
  if (pdfDoc.value) {
    void pdfDoc.value.destroy().catch(() => {})
  }
})
</script>

<style scoped>
.pdf-viewer {
  display: flex;
  flex-direction: column;
  height: 100%;
  background: #f1f5f9;
  border-radius: 12px;
  border: 1px solid #e2e8f0;
  overflow: hidden;
}

.pdf-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 14px;
  background: #ffffff;
  border-bottom: 1px solid #e2e8f0;
  flex-wrap: wrap;
}

.pdf-title-wrap {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.pdf-doc-name {
  font-weight: 600;
  font-size: 14px;
  color: #0f172a;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.pdf-controls {
  display: flex;
  align-items: center;
  gap: 6px;
}

.page-indicator,
.scale-indicator {
  font-size: 12px;
  color: #475569;
  min-width: 44px;
  text-align: center;
}

.pdf-stage {
  flex: 1;
  overflow: auto;
  padding: 20px;
  display: flex;
  justify-content: center;
  align-items: flex-start;
}

.pdf-empty {
  margin: auto;
  color: #64748b;
  text-align: center;
  max-width: 340px;
}

.pdf-canvas-shell {
  position: relative;
  background: #ffffff;
  box-shadow: 0 10px 30px rgba(15, 23, 42, 0.12);
  border-radius: 4px;
  flex-shrink: 0;
}

.pdf-canvas {
  display: block;
}

.bbox-highlight {
  position: absolute;
  border-radius: 4px;
  pointer-events: none;
  box-sizing: border-box;
  transition: all 0.25s ease;
}

.bbox-primary {
  border: 1.5px solid rgba(245, 158, 11, 0.78);
  border-left: 4px solid #f59e0b;
  background: rgba(254, 240, 138, 0.36);
  box-shadow: 0 0 0 3px rgba(251, 191, 36, 0.2);
  animation: bbox-pulse 1.4s ease-out 1;
}

.bbox-secondary {
  border: 1px dashed rgba(59, 130, 246, 0.45);
  background: rgba(219, 234, 254, 0.2);
}

.bbox-index {
  position: absolute;
  top: -10px;
  right: -10px;
  width: 18px;
  height: 18px;
  border-radius: 999px;
  background: #d97706;
  color: #ffffff;
  font-size: 11px;
  font-weight: 600;
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 2px 4px rgba(15, 23, 42, 0.16);
}

.bbox-secondary .bbox-index {
  background: #64748b;
}

@keyframes bbox-pulse {
  0% {
    box-shadow: 0 0 0 10px rgba(251, 191, 36, 0.34);
  }
  100% {
    box-shadow: 0 0 0 3px rgba(251, 191, 36, 0.2);
  }
}
</style>
