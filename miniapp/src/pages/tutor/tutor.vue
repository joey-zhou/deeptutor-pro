<template>
  <view class="page">
    <view class="card">
      <textarea v-model="question" class="textarea" placeholder="语音或输入你的作业疑问..." />
      <view class="toolbar">
        <button size="mini" @tap="pickPhoto">拍照识题</button>
        <button size="mini" type="primary" :loading="sending" @tap="submitQuestion">发送提问</button>
      </view>
    </view>

    <view v-if="answer" class="card reply-card">
      <text class="reply-title">AI 私教</text>
      <text class="reply-body">{{ answer }}</text>
      <view v-for="(c, idx) in citations" :key="idx" class="cite-chip">
        <text>P.{{ c.pageNo }} · {{ c.excerpt }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { miniappApi } from '../../api/miniapp'

const classroomId = ref(1)
const question = ref('')
const photoOcrText = ref('')
const answer = ref('')
const citations = ref<Array<{ pageNo: number; excerpt: string }>>([])
const sending = ref(false)

onLoad((query) => {
  if (query?.classroomId) {
    classroomId.value = Number(query.classroomId)
  }
})

function pickPhoto() {
  uni.chooseImage({
    count: 1,
    success: () => {
      // 接入机构 OCR 服务后将识别题面写入 photoOcrText
      uni.showToast({ title: '已选取题目照片', icon: 'none' })
    },
  })
}

async function submitQuestion() {
  if (!question.value.trim()) return
  sending.value = true
  try {
    const res = await miniappApi.askHomework({
      classroomId: classroomId.value,
      question: question.value.trim(),
      photoOcrText: photoOcrText.value || undefined,
    })
    answer.value = res.answer
    citations.value = res.citations
  } catch (err) {
    uni.showToast({ title: err instanceof Error ? err.message : '提问受限', icon: 'none' })
  } finally {
    sending.value = false
  }
}
</script>

<style scoped>
.page { padding: 24rpx; background: #f1f5f9; min-height: 100vh; }
.card { background: #fff; border-radius: 20rpx; padding: 24rpx; margin-bottom: 20rpx; }
.textarea { width: 100%; height: 180rpx; font-size: 28rpx; }
.toolbar { display: flex; justify-content: space-between; margin-top: 16rpx; }
.reply-title { font-size: 26rpx; color: #2563eb; font-weight: 600; display: block; margin-bottom: 10rpx; }
.reply-body { font-size: 28rpx; line-height: 1.6; color: #0f172a; display: block; white-space: pre-wrap; }
.cite-chip { margin-top: 12rpx; padding: 10rpx 14rpx; background: #eff6ff; color: #1d4ed8; border-radius: 10rpx; font-size: 24rpx; }
</style>
