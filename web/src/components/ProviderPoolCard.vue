<template>
  <a-card title="模型连接池（国内 / 国际端点）" :bordered="false" class="panel-card">
    <template #extra>
      <a-button type="primary" size="small" @click="openCreate">新增连接</a-button>
    </template>

    <div v-if="providers.length === 0" class="empty-tip">
      暂未配置自定义连接，当前默认沿用服务端环境变量（未配 Key 时自动走本地引导兜底）。
    </div>

    <div v-else class="provider-list">
      <div v-for="item in providers" :key="item.id" class="provider-row">
        <div class="provider-head">
          <span class="provider-name">{{ item.name }}</span>
          <a-tag :color="item.region === 'CN' ? 'cyan' : item.region === 'GLOBAL' ? 'blue' : 'default'">
            {{ item.region === 'CN' ? '国内' : item.region === 'GLOBAL' ? '国际' : '自定义' }}
          </a-tag>
          <a-tag v-if="item.isDefault" color="green">默认 · {{ item.purpose }}</a-tag>
          <a-tag v-else>{{ item.purpose }}</a-tag>
          <a-tag v-if="item.lastCheckStatus === 'OK'" color="success">
            正常 {{ item.lastCheckLatencyMs ?? 0 }}ms
          </a-tag>
          <a-tag v-else-if="item.lastCheckStatus === 'FAILED'" color="error">
            异常
          </a-tag>
        </div>
        <div class="provider-meta">
          <span>{{ item.baseUrl }}</span>
          <span>模型：{{ item.defaultModel }}</span>
          <span v-if="item.hasApiKey">Key：{{ item.apiKeyPreview }}</span>
          <span v-else class="warn-text">未填 Key</span>
        </div>
        <div v-if="item.lastCheckMessage" class="check-note">{{ item.lastCheckMessage }}</div>
        <div class="provider-actions">
          <a-button size="small" :loading="checkingId === item.id" @click="handleCheck(item.id)">
            测试连通性
          </a-button>
          <a-button v-if="!item.isDefault" size="small" @click="handleSetDefault(item.id)">
            设为默认
          </a-button>
          <a-button size="small" @click="openEdit(item)">编辑</a-button>
          <a-popconfirm title="确定删除该模型连接？" ok-text="删除" cancel-text="取消" @confirm="handleDelete(item.id)">
            <a-button size="small" danger>删除</a-button>
          </a-popconfirm>
        </div>
      </div>
    </div>

    <a-modal
      v-model:open="modalOpen"
      :title="editingId ? '编辑模型连接' : '新增模型连接'"
      ok-text="保存"
      cancel-text="取消"
      :confirm-loading="saving"
      @ok="handleSave"
    >
      <div class="preset-bar">
        <a-button
          v-for="p in presets"
          :key="p.providerType"
          size="small"
          :type="form.providerType === p.providerType ? 'primary' : 'default'"
          @click="applyPreset(p)"
        >
          {{ p.label }}
        </a-button>
      </div>
      <a-form layout="vertical" size="small">
        <a-form-item label="连接名称">
          <a-input v-model:value="form.name" placeholder="例如：SiliconFlow 国内教学主用" />
        </a-form-item>
        <div class="grid-2">
          <a-form-item label="区域">
            <a-select v-model:value="form.region" :options="regionOptions" />
          </a-form-item>
          <a-form-item label="用途">
            <a-select v-model:value="form.purpose" :options="purposeOptions" />
          </a-form-item>
        </div>
        <a-form-item label="Base URL（支持 .cn / .com 或自建兼容地址）">
          <a-input v-model:value="form.baseUrl" placeholder="https://api.siliconflow.cn/v1" />
        </a-form-item>
        <div class="grid-2">
          <a-form-item label="默认模型">
            <a-input v-model:value="form.defaultModel" placeholder="Qwen/Qwen2.5-72B-Instruct" />
          </a-form-item>
          <a-form-item :label="editingId ? 'API Key（留空保留原密钥）' : 'API Key'">
            <a-input-password v-model:value="form.apiKey" placeholder="sk-..." />
          </a-form-item>
        </div>
        <a-checkbox v-model:checked="form.isDefault">设为该用途的默认连接</a-checkbox>
      </a-form>
    </a-modal>
  </a-card>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { message } from 'ant-design-vue'
import { api, ProviderConnectionView, ProviderPreset } from '../api/client'

const presets = ref<ProviderPreset[]>([])
const providers = ref<ProviderConnectionView[]>([])
const modalOpen = ref(false)
const editingId = ref<number | null>(null)
const saving = ref(false)
const checkingId = ref<number | null>(null)

const form = reactive({
  name: '',
  providerType: 'SILICONFLOW_CN',
  region: 'CN',
  baseUrl: 'https://api.siliconflow.cn/v1',
  apiKey: '',
  defaultModel: 'Qwen/Qwen2.5-72B-Instruct',
  purpose: 'CHAT',
  isDefault: true,
})

const regionOptions = [
  { label: '国内（CN）', value: 'CN' },
  { label: '国际（GLOBAL）', value: 'GLOBAL' },
  { label: '自定义（CUSTOM）', value: 'CUSTOM' },
]

const purposeOptions = [
  { label: '对话 / 辅导（CHAT）', value: 'CHAT' },
  { label: '语音识别（ASR）', value: 'ASR' },
  { label: '语音合成（TTS）', value: 'TTS' },
  { label: '向量化（EMBEDDING）', value: 'EMBEDDING' },
]

async function loadData() {
  try {
    const [pList, cList] = await Promise.all([api.listProviderPresets(), api.listProviders()])
    presets.value = pList
    providers.value = cList
  } catch {
    providers.value = []
  }
}

function applyPreset(preset: ProviderPreset) {
  form.providerType = preset.providerType
  form.region = preset.region
  form.baseUrl = preset.defaultBaseUrl
  form.defaultModel = preset.defaultModel
  if (!editingId.value && !form.name.trim()) {
    form.name = preset.label
  }
}

function openCreate() {
  editingId.value = null
  const first = presets.value[0]
  form.name = first ? first.label : ''
  form.providerType = first ? first.providerType : 'CUSTOM'
  form.region = first ? first.region : 'CN'
  form.baseUrl = first ? first.defaultBaseUrl : ''
  form.apiKey = ''
  form.defaultModel = first ? first.defaultModel : ''
  form.purpose = 'CHAT'
  form.isDefault = providers.value.length === 0
  modalOpen.value = true
}

function openEdit(item: ProviderConnectionView) {
  editingId.value = item.id
  form.name = item.name
  form.providerType = item.providerType
  form.region = item.region
  form.baseUrl = item.baseUrl
  form.apiKey = ''
  form.defaultModel = item.defaultModel
  form.purpose = item.purpose
  form.isDefault = item.isDefault
  modalOpen.value = true
}

async function handleSave() {
  if (!form.name.trim() || !form.baseUrl.trim() || !form.defaultModel.trim()) {
    message.warning('请填写名称、端点地址和默认模型')
    return
  }
  saving.value = true
  try {
    if (editingId.value) {
      await api.updateProvider(editingId.value, {
        name: form.name.trim(),
        providerType: form.providerType,
        region: form.region,
        baseUrl: form.baseUrl.trim(),
        apiKey: form.apiKey.trim() ? form.apiKey.trim() : null,
        defaultModel: form.defaultModel.trim(),
        purpose: form.purpose,
        isDefault: form.isDefault,
      })
      message.success('连接已更新')
    } else {
      await api.createProvider({
        name: form.name.trim(),
        providerType: form.providerType,
        region: form.region,
        baseUrl: form.baseUrl.trim(),
        apiKey: form.apiKey.trim(),
        defaultModel: form.defaultModel.trim(),
        purpose: form.purpose,
        isDefault: form.isDefault,
      })
      message.success('连接已创建')
    }
    modalOpen.value = false
    await loadData()
  } catch (err) {
    message.error(err instanceof Error ? err.message : '保存连接失败')
  } finally {
    saving.value = false
  }
}

async function handleCheck(id: number) {
  checkingId.value = id
  try {
    const res = await api.checkProvider(id)
    if (res.status === 'OK') {
      message.success(`${res.message}（${res.latencyMs}ms）`)
    } else {
      message.warning(res.message)
    }
    await loadData()
  } catch (err) {
    message.error(err instanceof Error ? err.message : '检测失败')
  } finally {
    checkingId.value = null
  }
}

async function handleSetDefault(id: number) {
  try {
    await api.setDefaultProvider(id)
    message.success('已切换为默认连接')
    await loadData()
  } catch (err) {
    message.error(err instanceof Error ? err.message : '操作失败')
  }
}

async function handleDelete(id: number) {
  try {
    await api.deleteProvider(id)
    message.success('连接已删除')
    await loadData()
  } catch (err) {
    message.error(err instanceof Error ? err.message : '删除失败')
  }
}

onMounted(() => {
  void loadData()
})
</script>

<style scoped>
.panel-card {
  border-radius: 12px;
  box-shadow: 0 4px 16px rgba(15, 23, 42, 0.04);
}

.empty-tip {
  font-size: 12.5px;
  color: #64748b;
  padding: 6px 0;
}

.provider-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.provider-row {
  padding: 10px 12px;
  border-radius: 10px;
  border: 1px solid #e2e8f0;
  background: #f8fafc;
}

.provider-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.provider-name {
  font-weight: 600;
  color: #0f172a;
}

.provider-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 5px;
  font-size: 12px;
  color: #475569;
  word-break: break-all;
}

.warn-text {
  color: #c2410c;
}

.check-note {
  margin-top: 4px;
  font-size: 12px;
  color: #64748b;
}

.provider-actions {
  margin-top: 8px;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.preset-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 12px;
}

.grid-2 {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}
</style>
