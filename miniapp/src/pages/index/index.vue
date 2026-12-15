<template>
  <view class="page">
    <view class="hero-card">
      <text class="brand">deeptutor-pro</text>
      <text class="subtitle">微信扫码进班 · 手机随时问作业</text>
    </view>

    <view v-if="!loggedIn" class="card">
      <input v-model="institutionCode" class="input" placeholder="机构编码（如 demo-academy）" />
      <input v-model="username" class="input" placeholder="首次绑定账号（如 student_chen）" />
      <input v-model="password" password class="input" placeholder="密码" />
      <button class="btn-primary" @tap="handleWechatLogin">微信一键登录</button>
    </view>

    <view v-else class="card">
      <view class="row-between">
        <text class="section-title">我的班级</text>
        <button size="mini" type="primary" @tap="handleScanJoin">扫码进班</button>
      </view>
      <view v-for="cls in classrooms" :key="cls.id" class="class-row" @tap="openTutor(cls.id)">
        <text class="class-name">{{ cls.name }}</text>
        <text class="class-meta">{{ cls.subject }} · 进入答疑 ›</text>
      </view>
      <view class="quick-nav">
        <button size="mini" @tap="goPage('/pages/report/report')">家长周报</button>
        <button size="mini" @tap="goPage('/pages/packages/packages')">课时包订阅</button>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { miniappApi, saveToken } from '../../api/miniapp'

const institutionCode = ref('demo-academy')
const username = ref('student_chen')
const password = ref('')
const loggedIn = ref(false)
const classrooms = ref<Array<{ id: number; name: string; subject: string; inviteCode: string }>>([])

function handleWechatLogin() {
  uni.login({
    provider: 'weixin',
    success: async (res) => {
      try {
        const result = await miniappApi.codeLogin({
          institutionCode: institutionCode.value,
          wxCode: res.code || 'dev_code',
          username: username.value,
          password: password.value,
        })
        saveToken(result.session.token)
        loggedIn.value = true
        classrooms.value = await miniappApi.listClassrooms()
      } catch (err) {
        uni.showToast({ title: err instanceof Error ? err.message : '登录失败', icon: 'none' })
      }
    },
  })
}

function handleScanJoin() {
  uni.scanCode({
    success: async (res) => {
      try {
        const joined = await miniappApi.scanJoin(res.result)
        uni.showToast({ title: `已加入 ${joined.name}`, icon: 'success' })
        classrooms.value = await miniappApi.listClassrooms()
      } catch (err) {
        uni.showToast({ title: err instanceof Error ? err.message : '入班失败', icon: 'none' })
      }
    },
  })
}

function openTutor(classroomId: number) {
  uni.navigateTo({ url: `/pages/tutor/tutor?classroomId=${classroomId}` })
}

function goPage(url: string) {
  uni.navigateTo({ url })
}
</script>

<style scoped>
.page { padding: 24rpx; background: #f1f5f9; min-height: 100vh; }
.hero-card { background: #2563eb; color: #fff; border-radius: 20rpx; padding: 32rpx; margin-bottom: 24rpx; }
.brand { font-size: 38rpx; font-weight: 700; display: block; }
.subtitle { font-size: 24rpx; opacity: 0.9; margin-top: 8rpx; display: block; }
.card { background: #fff; border-radius: 20rpx; padding: 28rpx; }
.input { border: 1px solid #e2e8f0; border-radius: 12rpx; padding: 18rpx 20rpx; margin-bottom: 18rpx; font-size: 28rpx; }
.btn-primary { background: #2563eb; color: #fff; border-radius: 14rpx; font-size: 30rpx; }
.row-between { display: flex; justify-content: space-between; align-items: center; margin-bottom: 20rpx; }
.section-title { font-size: 30rpx; font-weight: 600; color: #0f172a; }
.class-row { padding: 20rpx; background: #f8fafc; border-radius: 14rpx; margin-bottom: 14rpx; }
.class-name { font-size: 28rpx; font-weight: 600; display: block; color: #0f172a; }
.class-meta { font-size: 24rpx; color: #64748b; margin-top: 6rpx; display: block; }
.quick-nav { display: flex; gap: 16rpx; margin-top: 20rpx; }
</style>
