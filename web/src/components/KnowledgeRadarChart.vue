<template>
  <div class="radar-wrap">
    <div v-if="!radar || radar.axes.length === 0" class="radar-empty">
      暂无班级提问数据，学员开始提问后自动生成薄弱点雷达。
    </div>
    <template v-else>
      <div class="radar-header">
        <span>平均掌握度 <strong>{{ Number(radar.avgMasteryScore).toFixed(0) }}%</strong></span>
        <span>累计追问 <strong>{{ radar.totalQuestions }}</strong> 次</span>
      </div>

      <div class="radar-svg-box">
        <svg viewBox="0 0 360 220" class="radar-svg" role="img" aria-label="班级薄弱知识点雷达图">
          <!-- 同心网格多边形 -->
          <polygon
            v-for="ring in [0.25, 0.5, 0.75, 1]"
            :key="ring"
            :points="ringPoints(ring)"
            fill="none"
            stroke="#e2e8f0"
            stroke-width="1"
          />
          <!-- 轴线 -->
          <line
            v-for="(pt, idx) in axisEndpoints"
            :key="`axis-${idx}`"
            :x1="cx"
            :y1="cy"
            :x2="pt.x"
            :y2="pt.y"
            stroke="#e2e8f0"
            stroke-width="1"
          />
          <!-- 班级掌握度面 -->
          <polygon
            :points="dataPolygonPoints"
            fill="rgba(37, 99, 235, 0.16)"
            stroke="#2563eb"
            stroke-width="2"
          />
          <!-- 节点与标签 -->
          <g v-for="(node, idx) in dataNodes" :key="`node-${idx}`">
            <circle
              :cx="node.x"
              :cy="node.y"
              r="4"
              :fill="node.risk === 'HIGH' ? '#f59e0b' : node.risk === 'MEDIUM' ? '#3b82f6' : '#10b981'"
              stroke="#ffffff"
              stroke-width="1.5"
            />
            <text
              :x="node.labelX"
              :y="node.labelY"
              :text-anchor="node.anchor"
              font-size="10"
              fill="#475569"
            >
              {{ node.shortLabel }}
            </text>
          </g>
        </svg>
      </div>

      <div class="radar-bars">
        <div v-for="axis in radar.axes" :key="axis.id" class="axis-row">
          <div class="axis-meta">
            <span class="axis-name" :title="axis.topicName">{{ axis.topicName }}</span>
            <span class="axis-stat">{{ axis.questionCount }} 次 · {{ Math.round(Number(axis.masteryScore)) }}%</span>
          </div>
          <div class="bar-track">
            <div
              class="bar-fill"
              :class="`risk-${axis.riskLevel.toLowerCase()}`"
              :style="{ width: `${Math.max(8, Math.min(100, Number(axis.masteryScore)))}%` }"
            ></div>
          </div>
        </div>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { ClassroomRadarView } from '../api/client'

const props = defineProps<{
  radar: ClassroomRadarView | null
}>()

const cx = 180
const cy = 112
const radius = 64

const displayAxes = computed(() => {
  const raw = props.radar?.axes || []
  if (raw.length >= 3) return raw.slice(0, 6)
  // 少于 3 个知识点时补齐占位维度以保持雷达多边形几何完整
  const padded = [...raw]
  while (padded.length < 3) {
    padded.push({
      id: -padded.length - 1,
      topicName: '待积累维度',
      questionCount: 0,
      missCount: 0,
      masteryScore: 80,
      riskLevel: 'LOW',
    })
  }
  return padded
})

function polarToCartesian(index: number, total: number, ratio: number) {
  const angle = -Math.PI / 2 + (index * 2 * Math.PI) / total
  return {
    x: cx + Math.cos(angle) * radius * ratio,
    y: cy + Math.sin(angle) * radius * ratio,
  }
}

const axisEndpoints = computed(() =>
  displayAxes.value.map((_, i) => polarToCartesian(i, displayAxes.value.length, 1))
)

function ringPoints(ratio: number) {
  return displayAxes.value
    .map((_, i) => {
      const p = polarToCartesian(i, displayAxes.value.length, ratio)
      return `${p.x.toFixed(1)},${p.y.toFixed(1)}`
    })
    .join(' ')
}

const dataNodes = computed(() => {
  const total = displayAxes.value.length
  return displayAxes.value.map((axis, i) => {
    const ratio = Math.max(0.15, Math.min(1, Number(axis.masteryScore) / 100))
    const p = polarToCartesian(i, total, ratio)
    const lp = polarToCartesian(i, total, 1.24)
    const shortLabel = axis.topicName.length > 13 ? `${axis.topicName.slice(0, 13)}…` : axis.topicName
    const anchor = Math.abs(lp.x - cx) < 12 ? 'middle' : lp.x > cx ? 'start' : 'end'
    return {
      x: p.x,
      y: p.y,
      labelX: lp.x,
      labelY: lp.y + 3,
      anchor,
      shortLabel,
      risk: axis.riskLevel,
    }
  })
})

const dataPolygonPoints = computed(() =>
  dataNodes.value.map((n) => `${n.x.toFixed(1)},${n.y.toFixed(1)}`).join(' ')
)
</script>

<style scoped>
.radar-wrap {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.radar-empty {
  text-align: center;
  color: #94a3b8;
  font-size: 13px;
  padding: 18px 0;
}

.radar-header {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: #475569;
}

.radar-header strong {
  color: #1d4ed8;
}

.radar-svg-box {
  display: flex;
  justify-content: center;
}

.radar-svg {
  width: 100%;
  max-width: 340px;
  height: auto;
}

.radar-bars {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.axis-row {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.axis-meta {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
}

.axis-name {
  color: #1e293b;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.axis-stat {
  color: #64748b;
  flex-shrink: 0;
}

.bar-track {
  height: 6px;
  background: #f1f5f9;
  border-radius: 999px;
  overflow: hidden;
}

.bar-fill {
  height: 100%;
  border-radius: 999px;
  transition: width 0.25s ease;
}

.bar-fill.risk-high {
  background: #f59e0b;
}

.bar-fill.risk-medium {
  background: #3b82f6;
}

.bar-fill.risk-low {
  background: #10b981;
}
</style>
