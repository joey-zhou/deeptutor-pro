<template>
  <view class="page">
    <view v-for="pkg in packages" :key="pkg.id" class="pkg-card">
      <view class="pkg-head">
        <text class="pkg-name">{{ pkg.name }}</text>
        <text class="pkg-price">¥{{ (pkg.priceCents / 100).toFixed(2) }}</text>
      </view>
      <text class="pkg-desc">{{ pkg.description }}</text>
      <text class="pkg-meta">含 {{ pkg.voiceMinutesGrant }} 分钟语音 · 有效期 {{ pkg.durationDays }} 天</text>
      <button class="btn-buy" size="mini" type="primary" @tap="buyPackage(pkg.id)">微信下单</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { miniappApi } from '../../api/miniapp'

const packages = ref<Awaited<ReturnType<typeof miniappApi.listPackages>>>([])

async function buyPackage(packageId: number) {
  try {
    const order = await miniappApi.createOrder(packageId)
    uni.showToast({ title: `订单已创建 ${order.outTradeNo}`, icon: 'none' })
  } catch (err) {
    uni.showToast({ title: err instanceof Error ? err.message : '下单失败', icon: 'none' })
  }
}

onMounted(async () => {
  packages.value = await miniappApi.listPackages()
})
</script>

<style scoped>
.page { padding: 24rpx; background: #f1f5f9; min-height: 100vh; }
.pkg-card { background: #fff; border-radius: 20rpx; padding: 26rpx; margin-bottom: 20rpx; }
.pkg-head { display: flex; justify-content: space-between; align-items: center; }
.pkg-name { font-size: 32rpx; font-weight: 700; color: #0f172a; }
.pkg-price { font-size: 34rpx; font-weight: 700; color: #2563eb; }
.pkg-desc { font-size: 26rpx; color: #475569; margin: 10rpx 0; display: block; }
.pkg-meta { font-size: 24rpx; color: #64748b; display: block; margin-bottom: 16rpx; }
.btn-buy { background: #2563eb; }
</style>
