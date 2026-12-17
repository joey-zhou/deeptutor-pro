<template>
  <div class="console-grid">
    <!-- 左列：班级管理 + PDF 教材上传与一键下发 -->
    <div class="console-main">
      <a-card title="班级管理" :bordered="false" class="panel-card">
        <template #extra>
          <a-space>
            <a-input v-model:value="newClassName" placeholder="新班级名称" size="small" style="width: 150px" />
            <a-input v-model:value="newClassSubject" placeholder="学科" size="small" style="width: 88px" />
            <a-button type="primary" size="small" :loading="creatingClass" @click="handleCreateClass">新建班级</a-button>
          </a-space>
        </template>
        <div class="class-list">
          <div
            v-for="cls in classrooms"
            :key="cls.id"
            class="class-chip"
            :class="{ active: selectedClassroomId === cls.id }"
            @click="selectClassroom(cls.id)"
          >
            <div class="class-chip-name">{{ cls.name }}</div>
            <div class="class-chip-meta">
              <span>{{ cls.subject }}</span>
              <span>邀请码 <strong>{{ cls.inviteCode }}</strong></span>
              <span>{{ cls.studentCount }} 名学员</span>
            </div>
          </div>
        </div>
      </a-card>

      <a-card title="教材上传与一键下发" :bordered="false" class="panel-card">
        <div class="upload-bar">
          <a-input v-model:value="uploadTitle" placeholder="教材标题（留空则取文件名）" style="max-width: 240px" />
          <a-select
            v-model:value="selectedClassroomId"
            placeholder="上传后自动下发至班级"
            style="width: 220px"
            :options="classroomOptions"
            @change="loadClassroomRadar"
          />
          <label class="file-pick-btn">
            <input type="file" accept=".pdf,application/pdf" @change="onFileSelected" />
            {{ selectedFile ? selectedFile.name : '选择 PDF 文件' }}
          </label>
          <a-button type="primary" :loading="uploading" :disabled="!selectedFile" @click="handleUpload">
            上传并解析
          </a-button>
        </div>

        <a-table
          :data-source="coursewares"
          :columns="coursewareColumns"
          row-key="id"
          size="small"
          :pagination="false"
          class="mt-16"
        >
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'boxes'">
              <a-tag color="blue">{{ record.pageCount }} 页 / {{ record.boxCount }} 段落</a-tag>
            </template>
            <template v-else-if="column.key === 'published'">
              <a-tag v-if="isPublishedToSelected(record)" color="green">已下发当前班</a-tag>
              <a-tag v-else color="default">未下发</a-tag>
            </template>
            <template v-else-if="column.key === 'action'">
              <a-space :size="4">
                <a-button
                  size="small"
                  type="link"
                  :disabled="!selectedClassroomId || isPublishedToSelected(record)"
                  @click="handlePublish(record.id)"
                >
                  下发到当前班
                </a-button>
                <a-button
                  size="small"
                  type="link"
                  :loading="generatingQuizForId === record.id"
                  :disabled="!selectedClassroomId"
                  @click="handleGenerateQuiz(record.id)"
                >
                  生成测验
                </a-button>
              </a-space>
            </template>
          </template>
        </a-table>
      </a-card>

      <a-card title="机构用量与费用账本" :bordered="false" class="panel-card" v-if="summary">
        <div class="metrics-row">
          <div class="metric-box">
            <div class="metric-val">{{ summary.totalTurns }}</div>
            <div class="metric-label">累计问答轮次</div>
          </div>
          <div class="metric-box">
            <div class="metric-val">{{ summary.totalStudyMinutes }}m</div>
            <div class="metric-label">累计学习时长</div>
          </div>
          <div class="metric-box">
            <div class="metric-val">{{ Number(summary.totalVoiceMinutes).toFixed(1) }}m</div>
            <div class="metric-label">累计语音互动</div>
          </div>
          <div class="metric-box">
            <div class="metric-val">{{ Number(summary.totalCostCents).toFixed(2) }}¢</div>
            <div class="metric-label">累计算力费用</div>
          </div>
        </div>
      </a-card>
    </div>

    <!-- 右列：全班薄弱知识点热力雷达 + 未成年防沉迷策略 -->
    <div class="console-side">
      <a-card title="全班薄弱知识点热力雷达" :bordered="false" class="panel-card">
        <KnowledgeRadarChart :radar="radar" />
      </a-card>

      <a-card title="未成年学习时长保护" :bordered="false" class="panel-card">
        <a-form layout="vertical" size="small">
          <a-form-item label="选择学员">
            <a-select
              v-model:value="selectedStudentId"
              :options="studentOptions"
              placeholder="选择学员查看或调整配额"
              @change="loadStudentSafety"
            />
          </a-form-item>
          <div v-if="safetyStatus" class="safety-summary">
            <a-tag :color="safetyStatus.audienceType === 'AUDIENCE_CHILD' ? 'orange' : 'default'">
              {{ safetyStatus.audienceType === 'AUDIENCE_CHILD' ? '未成年账号' : '成年账号' }}
            </a-tag>
            <span>今日已学 {{ safetyStatus.usedMinutesToday }} / {{ safetyStatus.dailyLimitMinutes }} 分钟</span>
          </div>
          <div class="form-row">
            <a-form-item label="每日上限（分钟）">
              <a-input-number v-model:value="policyForm.dailyLimitMinutes" :min="1" :max="600" style="width: 100%" />
            </a-form-item>
            <a-form-item label="每日轮次上限">
              <a-input-number v-model:value="policyForm.dailyLimitTurns" :min="1" :max="300" style="width: 100%" />
            </a-form-item>
          </div>
          <div class="form-row">
            <a-form-item label="夜间休息开始">
              <a-input v-model:value="policyForm.curfewStart" placeholder="22:00" />
            </a-form-item>
            <a-form-item label="夜间休息结束">
              <a-input v-model:value="policyForm.curfewEnd" placeholder="07:00" />
            </a-form-item>
          </div>
          <a-button type="primary" block :loading="savingPolicy" :disabled="!selectedStudentId" @click="handleSavePolicy">
            保存保护策略
          </a-button>
        </a-form>
      </a-card>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { message } from 'ant-design-vue'
import KnowledgeRadarChart from '../components/KnowledgeRadarChart.vue'
import {
  api,
  ClassroomRadarView,
  ClassroomView,
  CoursewareView,
  InstitutionUsageSummary,
  MemberView,
  SafetyStatusView,
} from '../api/client'

const classrooms = ref<ClassroomView[]>([])
const coursewares = ref<CoursewareView[]>([])
const students = ref<MemberView[]>([])
const summary = ref<InstitutionUsageSummary | null>(null)
const radar = ref<ClassroomRadarView | null>(null)

const selectedClassroomId = ref<number | undefined>(undefined)
const selectedStudentId = ref<number | undefined>(undefined)
const safetyStatus = ref<SafetyStatusView | null>(null)

const newClassName = ref('')
const newClassSubject = ref('数学')
const creatingClass = ref(false)

const uploadTitle = ref('')
const selectedFile = ref<File | null>(null)
const uploading = ref(false)
const savingPolicy = ref(false)
const generatingQuizForId = ref<number | null>(null)

const policyForm = reactive({
  dailyLimitMinutes: 90,
  dailyLimitTurns: 60,
  curfewStart: '22:00',
  curfewEnd: '07:00',
})

const classroomOptions = computed(() =>
  classrooms.value.map((c) => ({ label: `${c.name} (${c.inviteCode})`, value: c.id }))
)

const studentOptions = computed(() =>
  students.value.map((s) => ({
    label: `${s.displayName} (${s.audienceType === 'AUDIENCE_CHILD' ? '未成年' : '成年'})`,
    value: s.userId,
  }))
)

const coursewareColumns = [
  { title: '教材名称', dataIndex: 'title', key: 'title' },
  { title: '解析结构', key: 'boxes' },
  { title: '下发状态', key: 'published' },
  { title: '操作', key: 'action', width: 175 },
]

function isPublishedToSelected(cw: CoursewareView) {
  return Boolean(selectedClassroomId.value && cw.publishedClassroomIds.includes(selectedClassroomId.value))
}

function onFileSelected(event: Event) {
  const input = event.target as HTMLInputElement
  selectedFile.value = input.files?.[0] || null
}

async function selectClassroom(classroomId: number) {
  selectedClassroomId.value = classroomId
  await loadClassroomRadar()
}

async function loadClassroomRadar() {
  if (!selectedClassroomId.value) return
  try {
    radar.value = await api.getClassroomRadar(selectedClassroomId.value)
  } catch {
    radar.value = null
  }
}

async function refreshAll() {
  const [clsList, cwList, stuList, instSummary] = await Promise.all([
    api.listClassrooms(),
    api.listInstitutionCourseware(),
    api.listVisibleStudents(),
    api.getInstitutionSummary(),
  ])
  classrooms.value = clsList
  coursewares.value = cwList
  students.value = stuList
  summary.value = instSummary

  if (!selectedClassroomId.value && clsList.length > 0) {
    selectedClassroomId.value = clsList[0].id
  }
  await loadClassroomRadar()

  if (!selectedStudentId.value && stuList.length > 0) {
    const child = stuList.find((s) => s.audienceType === 'AUDIENCE_CHILD')
    selectedStudentId.value = (child || stuList[0]).userId
    await loadStudentSafety()
  }
}

async function loadStudentSafety() {
  if (!selectedStudentId.value) return
  try {
    const st = await api.getSafetyStatus(selectedStudentId.value, selectedClassroomId.value)
    safetyStatus.value = st
    policyForm.dailyLimitMinutes = st.dailyLimitMinutes
    policyForm.dailyLimitTurns = st.dailyLimitTurns
    policyForm.curfewStart = st.curfewStart
    policyForm.curfewEnd = st.curfewEnd
  } catch (err) {
    message.error(err instanceof Error ? err.message : '读取保护策略失败')
  }
}

async function handleCreateClass() {
  if (!newClassName.value.trim()) {
    message.warning('请输入班级名称')
    return
  }
  creatingClass.value = true
  try {
    const created = await api.createClassroom(newClassName.value.trim(), newClassSubject.value.trim())
    newClassName.value = ''
    selectedClassroomId.value = created.id
    message.success(`班级创建成功，邀请码 ${created.inviteCode}`)
    await refreshAll()
  } catch (err) {
    message.error(err instanceof Error ? err.message : '创建失败')
  } finally {
    creatingClass.value = false
  }
}

async function handleUpload() {
  if (!selectedFile.value) return
  uploading.value = true
  try {
    const cw = await api.uploadCourseware(selectedFile.value, uploadTitle.value.trim(), selectedClassroomId.value)
    uploadTitle.value = ''
    selectedFile.value = null
    message.success(`已解析 ${cw.pageCount} 页、提取 ${cw.boxCount} 个段落`)
    await refreshAll()
  } catch (err) {
    message.error(err instanceof Error ? err.message : '上传解析失败')
  } finally {
    uploading.value = false
  }
}

async function handlePublish(coursewareId: number) {
  if (!selectedClassroomId.value) return
  try {
    await api.publishCourseware(coursewareId, selectedClassroomId.value)
    message.success('教材已下发到当前班级')
    await refreshAll()
  } catch (err) {
    message.error(err instanceof Error ? err.message : '下发失败')
  }
}

async function handleGenerateQuiz(coursewareId: number) {
  if (!selectedClassroomId.value) return
  generatingQuizForId.value = coursewareId
  try {
    const quiz = await api.generateQuiz(selectedClassroomId.value, coursewareId, 3)
    message.success(`已生成「${quiz.title}」（${quiz.questionCount} 题），学员端已可作答`)
    await refreshAll()
  } catch (err) {
    message.error(err instanceof Error ? err.message : '生成测验失败')
  } finally {
    generatingQuizForId.value = null
  }
}

async function handleSavePolicy() {
  if (!selectedStudentId.value) return
  savingPolicy.value = true
  try {
    await api.updateSafetyPolicy({
      scopeType: 'STUDENT',
      scopeId: selectedStudentId.value,
      dailyLimitMinutes: policyForm.dailyLimitMinutes,
      dailyLimitTurns: policyForm.dailyLimitTurns,
      curfewStart: policyForm.curfewStart,
      curfewEnd: policyForm.curfewEnd,
      timezone: 'Asia/Shanghai',
      enabled: true,
    })
    message.success('策略已生效')
    await loadStudentSafety()
  } catch (err) {
    message.error(err instanceof Error ? err.message : '保存失败')
  } finally {
    savingPolicy.value = false
  }
}

onMounted(() => {
  void refreshAll()
})
</script>

<style scoped>
.console-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.45fr) minmax(340px, 1fr);
  gap: 12px;
  padding: 12px 16px;
  max-width: 1440px;
  margin: 0 auto;
}

.console-main,
.console-side {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.panel-card {
  border-radius: 12px;
  box-shadow: 0 4px 16px rgba(15, 23, 42, 0.04);
}

.class-list {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}

.class-chip {
  padding: 10px 14px;
  border-radius: 10px;
  border: 1px solid #e2e8f0;
  background: #f8fafc;
  cursor: pointer;
  min-width: 210px;
  transition: all 0.15s ease;
}

.class-chip.active {
  border-color: #2563eb;
  background: #eff6ff;
}

.class-chip-name {
  font-weight: 600;
  color: #0f172a;
}

.class-chip-meta {
  display: flex;
  gap: 10px;
  font-size: 12px;
  color: #64748b;
  margin-top: 4px;
}

.upload-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}

.file-pick-btn {
  display: inline-flex;
  align-items: center;
  padding: 5px 12px;
  border: 1px dashed #94a3b8;
  border-radius: 6px;
  background: #f8fafc;
  color: #334155;
  font-size: 13px;
  cursor: pointer;
  max-width: 220px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.file-pick-btn input {
  display: none;
}

.mt-16 {
  margin-top: 16px;
}

.safety-summary {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
  font-size: 13px;
  color: #334155;
}

.form-row {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}

.metrics-row {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 10px;
}

.metric-box {
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 10px;
  text-align: center;
}

.metric-val {
  font-size: 20px;
  font-weight: 700;
  color: #1d4ed8;
}

.metric-label {
  font-size: 12px;
  color: #64748b;
  margin-top: 2px;
}

@media (max-width: 960px) {
  .console-grid {
    grid-template-columns: 1fr;
  }
  .metrics-row {
    grid-template-columns: repeat(2, 1fr);
  }
}
</style>
