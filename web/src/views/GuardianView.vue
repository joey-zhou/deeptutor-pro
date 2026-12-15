<template>
  <div class="guardian-wrap">
    <div v-if="reports.length === 0" class="empty-card">
      <a-card :bordered="false" class="report-card">
        <div class="empty-tip">暂无已绑定学员</div>
      </a-card>
    </div>

    <div v-for="item in reports" :key="item.student.userId" class="report-card">
      <div class="report-banner">
        <div>
          <h2>{{ item.student.displayName }} · 每周学情简报</h2>
          <p>统计周期：{{ item.report.periodStart }} 至 {{ item.report.periodEnd }}</p>
        </div>
        <div class="banner-actions">
          <a-tag :color="item.safety.allowedNow ? 'green' : 'orange'">
            {{ item.safety.allowedNow ? '学习节奏正常' : '已开启休息提醒' }}
          </a-tag>
          <a-button size="small" @click="printReport">打印周报</a-button>
        </div>
      </div>

      <div class="kpi-grid">
        <div class="kpi-box">
          <div class="kpi-val">{{ item.report.totalMinutes7d }}<span class="kpi-unit">分钟</span></div>
          <div class="kpi-label">本周累计学习</div>
        </div>
        <div class="kpi-box">
          <div class="kpi-val">{{ item.report.totalTurns7d }}<span class="kpi-unit">轮</span></div>
          <div class="kpi-label">课堂与课后提问</div>
        </div>
        <div class="kpi-box">
          <div class="kpi-val">{{ Number(item.report.totalVoiceMinutes7d).toFixed(1) }}<span class="kpi-unit">分钟</span></div>
          <div class="kpi-label">语音互动练习</div>
        </div>
        <div class="kpi-box">
          <div class="kpi-val">{{ item.report.activeDays7d }}<span class="kpi-unit">/ 7 天</span></div>
          <div class="kpi-label">本周学习天数</div>
        </div>
      </div>

      <div class="report-body">
        <div class="chart-panel">
          <h3>近 7 日学习时长趋势</h3>
          <div class="bars-grid">
            <div v-for="day in item.report.dailyBreakdown" :key="day.date" class="day-col">
              <div class="day-val">{{ day.studyMinutes > 0 ? `${day.studyMinutes}m` : '' }}</div>
              <div class="day-bar-track">
                <div class="day-bar-fill" :style="{ height: barHeight(day.studyMinutes, item.report.dailyBreakdown) }"></div>
              </div>
              <div class="day-label">{{ day.label }}</div>
            </div>
          </div>
        </div>

        <div class="side-panel">
          <div class="guard-panel">
            <h3>每日配额与夜间守护</h3>
            <p>今日已学：<strong>{{ item.safety.usedMinutesToday }}</strong> / {{ item.safety.dailyLimitMinutes }} 分钟</p>
            <p>夜间休息时段：<strong>{{ item.safety.curfewStart }} – {{ item.safety.curfewEnd }}</strong></p>
          </div>

          <div class="topics-panel">
            <h3>近期重点关注知识点</h3>
            <div v-if="item.report.weakTopics.length === 0" class="muted-text">本周暂无高频疑难主题</div>
            <div v-else class="topic-tags">
              <span v-for="t in item.report.weakTopics" :key="t.id" class="topic-pill">
                {{ t.topicName }} · 掌握 {{ Math.round(Number(t.masteryScore)) }}%
              </span>
            </div>
          </div>
        </div>
      </div>

      <div class="advice-box">
        <strong>本周建议：</strong>{{ item.report.weeklyAdvice }}
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import {
  api,
  DailyStudyPoint,
  GuardianWeeklyReport,
  MemberView,
  SafetyStatusView,
} from '../api/client'

interface StudentWeeklyCard {
  student: MemberView
  report: GuardianWeeklyReport
  safety: SafetyStatusView
}

const reports = ref<StudentWeeklyCard[]>([])

function barHeight(minutes: number, all: DailyStudyPoint[]) {
  const maxVal = Math.max(15, ...all.map((d) => d.studyMinutes))
  if (minutes <= 0) return '6%'
  return `${Math.max(12, Math.round((minutes / maxVal) * 100))}%`
}

function printReport() {
  window.print()
}

onMounted(async () => {
  const students = await api.listVisibleStudents()
  reports.value = await Promise.all(
    students.map(async (student) => {
      const [report, safety] = await Promise.all([
        api.getGuardianWeeklyReport(student.userId),
        api.getSafetyStatus(student.userId),
      ])
      return { student, report, safety }
    })
  )
})
</script>

<style scoped>
.guardian-wrap {
  max-width: 980px;
  margin: 0 auto;
  padding: 16px 16px 20px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.report-card {
  background: #ffffff;
  border-radius: 14px;
  border: 1px solid #e2e8f0;
  box-shadow: 0 8px 24px rgba(15, 23, 42, 0.05);
  overflow: hidden;
}

.report-banner {
  padding: 20px 24px;
  background: linear-gradient(135deg, #eff6ff 0%, #f8fafc 100%);
  border-bottom: 1px solid #e2e8f0;
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.report-banner h2 {
  margin: 0;
  font-size: 19px;
  color: #0f172a;
}

.report-banner p {
  margin: 4px 0 0;
  font-size: 13px;
  color: #64748b;
}

.banner-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 12px;
  padding: 18px 24px 0;
}

.kpi-box {
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 12px;
  text-align: center;
}

.kpi-val {
  font-size: 22px;
  font-weight: 700;
  color: #1d4ed8;
}

.kpi-unit {
  font-size: 12px;
  font-weight: 500;
  color: #64748b;
  margin-left: 3px;
}

.kpi-label {
  font-size: 12px;
  color: #64748b;
  margin-top: 2px;
}

.report-body {
  display: grid;
  grid-template-columns: 1.2fr 1fr;
  gap: 16px;
  padding: 18px 24px;
}

.chart-panel,
.guard-panel,
.topics-panel {
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 14px;
  background: #ffffff;
}

.side-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

h3 {
  margin: 0 0 12px;
  font-size: 14px;
  color: #1e293b;
}

.bars-grid {
  height: 150px;
  display: grid;
  grid-template-columns: repeat(7, 1fr);
  gap: 8px;
  align-items: end;
}

.day-col {
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: flex-end;
  gap: 4px;
}

.day-val {
  font-size: 11px;
  color: #475569;
  min-height: 14px;
}

.day-bar-track {
  width: 24px;
  flex: 1;
  background: #f1f5f9;
  border-radius: 6px;
  display: flex;
  align-items: flex-end;
  overflow: hidden;
}

.day-bar-fill {
  width: 100%;
  background: linear-gradient(180deg, #3b82f6 0%, #60a5fa 100%);
  border-radius: 6px;
  transition: height 0.25s ease;
}

.day-label {
  font-size: 11px;
  color: #64748b;
}

.guard-panel p {
  margin: 4px 0;
  font-size: 13px;
  color: #334155;
}

.topic-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.topic-pill {
  font-size: 12px;
  padding: 4px 9px;
  border-radius: 999px;
  background: #fffbeb;
  color: #b45309;
  border: 1px solid #fde68a;
}

.advice-box {
  margin: 0 24px 20px;
  padding: 12px 14px;
  border-radius: 10px;
  background: #f0fdf4;
  border: 1px solid #bbf7d0;
  color: #166534;
  font-size: 13px;
  line-height: 1.5;
}

.muted-text,
.empty-tip {
  color: #94a3b8;
  font-size: 13px;
  text-align: center;
  padding: 12px 0;
}

@media (max-width: 780px) {
  .kpi-grid {
    grid-template-columns: repeat(2, 1fr);
  }
  .report-body {
    grid-template-columns: 1fr;
  }
}
</style>
