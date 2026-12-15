<template>
  <view class="page">
    <view v-if="digest" class="card">
      <text class="title">{{ digest.weeklyReport.studentName }} · 每周学情简报</text>
      <text class="period">{{ digest.weeklyReport.periodStart }} ~ {{ digest.weeklyReport.periodEnd }}</text>
      <view class="stats">
        <view class="stat"><text class="val">{{ digest.weeklyReport.totalMinutes7d }}m</text><text class="lbl">本周学习</text></view>
        <view class="stat"><text class="val">{{ digest.weeklyReport.totalTurns7d }}</text><text class="lbl">提问轮次</text></view>
      </view>
      <view class="guard">
        <text>今日已学 {{ digest.safetyStatus.usedMinutesToday }} / {{ digest.safetyStatus.dailyLimitMinutes }} 分钟 · 夜间休息 {{ digest.safetyStatus.curfewStart }}-{{ digest.safetyStatus.curfewEnd }}</text>
      </view>
      <view class="advice">
        <text>{{ digest.weeklyReport.weeklyAdvice }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { miniappApi } from '../../api/miniapp'

const digest = ref<Awaited<ReturnType<typeof miniappApi.guardianDigest>> | null>(null)

onLoad(async (query) => {
  const studentId = Number(query?.studentId || 4)
  try {
    digest.value = await miniappApi.guardianDigest(studentId)
  } catch (err) {
    uni.showToast({ title: err instanceof Error ? err.message : '加载周报失败', icon: 'none' })
  }
})
</script>

<style scoped>
.page { padding: 24rpx; background: #f1f5f9; min-height: 100vh; }
.card { background: #fff; border-radius: 20rpx; padding: 28rpx; }
.title { font-size: 34rpx; font-weight: 700; color: #0f172a; display: block; }
.period { font-size: 24rpx; color: #64748b; margin-top: 6rpx; display: block; }
.stats { display: flex; gap: 16rpx; margin: 24rpx 0; }
.stat { flex: 1; background: #f8fafc; border-radius: 14rpx; padding: 20rpx; text-align: center; }
.val { font-size: 36rpx; font-weight: 700; color: #1d4ed8; display: block; }
.lbl { font-size: 24rpx; color: #64748b; }
.guard { padding: 16rpx; background: #fffbeb; color: #b45309; border-radius: 12rpx; font-size: 24rpx; margin-bottom: 16rpx; }
.advice { padding: 18rpx; background: #f0fdf4; color: #166534; border-radius: 12rpx; font-size: 26rpx; line-height: 1.5; }
</style>
