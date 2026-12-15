<template>
  <div class="login-page">
    <div class="login-panel">
      <div class="brand-header">
        <div class="brand-logo">DT</div>
        <div>
          <h1>deeptutor-pro</h1>
          <p>机构级多租户教务与原页高亮私教工作台</p>
        </div>
      </div>

      <a-form layout="vertical" :model="form" @finish="onSubmit">
        <a-form-item label="机构编码" name="institutionCode">
          <a-input v-model:value="form.institutionCode" placeholder="例如 demo-academy" />
        </a-form-item>
        <a-form-item label="账号" name="username">
          <a-input v-model:value="form.username" placeholder="请输入用户名" />
        </a-form-item>
        <a-form-item label="密码" name="password">
          <a-input-password v-model:value="form.password" placeholder="请输入密码" />
        </a-form-item>
        <a-alert v-if="errorMsg" type="error" :message="errorMsg" show-icon class="mb-12" />
        <a-button type="primary" html-type="submit" block size="large" :loading="submitting">
          登录工作台
        </a-button>
      </a-form>

      <div v-if="demoAccounts.length > 0" class="demo-section">
        <div class="demo-title">一键体验演示角色</div>
        <div class="demo-grid">
          <button
            v-for="item in demoAccounts"
            :key="item.username"
            type="button"
            class="demo-card"
            :disabled="submitting"
            @click="quickLogin(item)"
          >
            <div class="demo-card-top">
              <span class="demo-name">{{ item.displayName }}</span>
              <a-tag :color="roleColor(item.role)">{{ roleLabel(item.role, item.audienceType) }}</a-tag>
            </div>
            <div class="demo-desc">{{ item.description }}</div>
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { api, DemoAccountHint } from '../api/client'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const submitting = ref(false)
const errorMsg = ref('')
const demoAccounts = ref<DemoAccountHint[]>([])

const form = reactive({
  institutionCode: 'demo-academy',
  username: 'teacher_lin',
  password: '',
})

function roleLabel(role: string, audienceType: string) {
  if (role === 'STUDENT' && audienceType === 'AUDIENCE_CHILD') return '未成年学员'
  const map: Record<string, string> = {
    INSTITUTION_ADMIN: '管理员',
    INSTRUCTOR: '讲师',
    STUDENT: '学员',
    GUARDIAN: '家长',
  }
  return map[role] || role
}

function roleColor(role: string) {
  const map: Record<string, string> = {
    INSTITUTION_ADMIN: 'purple',
    INSTRUCTOR: 'blue',
    STUDENT: 'green',
    GUARDIAN: 'orange',
  }
  return map[role] || 'default'
}

async function onSubmit() {
  errorMsg.value = ''
  submitting.value = true
  try {
    await auth.login(form.institutionCode, form.username, form.password)
  } catch (err) {
    errorMsg.value = err instanceof Error ? err.message : '登录失败'
  } finally {
    submitting.value = false
  }
}

async function quickLogin(item: DemoAccountHint) {
  form.institutionCode = item.institutionCode
  form.username = item.username
  form.password = item.password
  await onSubmit()
}

onMounted(async () => {
  try {
    demoAccounts.value = await api.getDemoAccounts()
  } catch {
    demoAccounts.value = []
  }
})
</script>

<style scoped>
.login-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px;
  background: linear-gradient(135deg, #f0f7ff 0%, #f8fafc 50%, #eef2ff 100%);
}

.login-panel {
  width: 100%;
  max-width: 560px;
  background: #ffffff;
  border-radius: 16px;
  padding: 32px;
  box-shadow: 0 20px 50px rgba(15, 23, 42, 0.08);
  border: 1px solid #e2e8f0;
}

.brand-header {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-bottom: 24px;
}

.brand-logo {
  width: 44px;
  height: 44px;
  border-radius: 12px;
  background: linear-gradient(135deg, #2563eb, #4f46e5);
  color: #ffffff;
  font-weight: 800;
  display: flex;
  align-items: center;
  justify-content: center;
  letter-spacing: 0.5px;
}

.brand-header h1 {
  margin: 0;
  font-size: 22px;
  color: #0f172a;
}

.brand-header p {
  margin: 2px 0 0;
  font-size: 13px;
  color: #64748b;
}

.mb-12 {
  margin-bottom: 12px;
}

.demo-section {
  margin-top: 24px;
  padding-top: 18px;
  border-top: 1px solid #e2e8f0;
}

.demo-title {
  font-size: 13px;
  font-weight: 600;
  color: #475569;
  margin-bottom: 10px;
}

.demo-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 10px;
}

.demo-card {
  text-align: left;
  padding: 10px 12px;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  background: #f8fafc;
  cursor: pointer;
  transition: all 0.15s ease;
}

.demo-card:last-child:nth-child(odd) {
  grid-column: 1 / -1;
}

.demo-card:hover {
  border-color: #3b82f6;
  background: #eff6ff;
}

.demo-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 4px;
}

.demo-name {
  font-weight: 600;
  color: #0f172a;
  font-size: 14px;
}

.demo-desc {
  font-size: 12px;
  color: #64748b;
  line-height: 1.4;
}
</style>
