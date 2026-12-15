<template>
  <a-config-provider :theme="{ token: { colorPrimary: '#2563eb', borderRadius: 8 } }">
    <div v-if="!auth.initialized" class="boot-spin">
      <a-spin size="large" />
    </div>
    <LoginView v-else-if="!auth.isAuthenticated" />
    <div v-else class="app-shell">
      <header class="topbar">
        <div class="topbar-left">
          <span class="logo-dot">DT</span>
          <span class="brand-name">deeptutor-pro</span>
          <a-tag color="blue">{{ auth.institutionName }}</a-tag>
        </div>
        <div class="topbar-right">
          <a-segmented
            v-if="canSwitchPreview"
            v-model:value="activeTab"
            :options="[
              { label: '教务工作台', value: 'console' },
              { label: '分屏私教预览', value: 'workspace' },
            ]"
            size="small"
          />
          <span class="user-chip">{{ auth.user?.displayName }}（{{ roleText }}）</span>
          <a-button size="small" @click="auth.logout()">切换账号</a-button>
        </div>
      </header>

      <main class="main-body">
        <InstructorConsole v-if="showConsole" />
        <GuardianView v-else-if="auth.user?.role === 'GUARDIAN'" />
        <StudentWorkspace v-else />
      </main>
    </div>
  </a-config-provider>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useAuthStore } from './stores/auth'
import LoginView from './views/LoginView.vue'
import InstructorConsole from './views/InstructorConsole.vue'
import StudentWorkspace from './views/StudentWorkspace.vue'
import GuardianView from './views/GuardianView.vue'

const auth = useAuthStore()
const activeTab = ref<'console' | 'workspace'>('console')

const canSwitchPreview = computed(
  () => auth.user?.role === 'INSTITUTION_ADMIN' || auth.user?.role === 'INSTRUCTOR'
)

const showConsole = computed(() => canSwitchPreview.value && activeTab.value === 'console')

const roleText = computed(() => {
  const role = auth.user?.role
  if (role === 'STUDENT' && auth.user?.audienceType === 'AUDIENCE_CHILD') return '未成年学员'
  const map: Record<string, string> = {
    INSTITUTION_ADMIN: '机构管理员',
    INSTRUCTOR: '讲师',
    STUDENT: '学员',
    GUARDIAN: '家长',
  }
  return (role && map[role]) || ''
})

watch(
  () => auth.user?.userId,
  () => {
    activeTab.value = canSwitchPreview.value ? 'console' : 'workspace'
  }
)

onMounted(() => {
  void auth.restore()
})
</script>

<style scoped>
.boot-spin {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
}

.app-shell {
  min-height: 100vh;
  background: #f1f5f9;
}

.topbar {
  height: 56px;
  padding: 0 20px;
  background: #ffffff;
  border-bottom: 1px solid #e2e8f0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.topbar-left,
.topbar-right {
  display: flex;
  align-items: center;
  gap: 10px;
}

.logo-dot {
  width: 28px;
  height: 28px;
  border-radius: 8px;
  background: linear-gradient(135deg, #2563eb, #4f46e5);
  color: #ffffff;
  font-size: 12px;
  font-weight: 800;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.brand-name {
  font-weight: 700;
  font-size: 16px;
  color: #0f172a;
}

.user-chip {
  font-size: 13px;
  color: #334155;
  font-weight: 500;
}

.main-body {
  min-height: calc(100vh - 56px);
}
</style>
