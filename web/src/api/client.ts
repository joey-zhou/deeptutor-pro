export interface ApiResponse<T> {
  code: string
  message: string
  data: T
}

export class ApiError extends Error {
  status: number
  code: string
  details: unknown

  constructor(status: number, code: string, message: string, details?: unknown) {
    super(message)
    this.status = status
    this.code = code
    this.details = details
  }
}

export interface AuthUser {
  userId: number
  institutionId: number
  username: string
  displayName: string
  role: 'INSTITUTION_ADMIN' | 'INSTRUCTOR' | 'STUDENT' | 'GUARDIAN'
  audienceType: 'AUDIENCE_ADULT' | 'AUDIENCE_CHILD'
}

export interface LoginResult {
  token: string
  user: AuthUser
  institutionCode: string
  institutionName: string
}

export interface DemoAccountHint {
  institutionCode: string
  username: string
  password: string
  displayName: string
  role: string
  audienceType: string
  description: string
}

export interface ClassroomView {
  id: number
  institutionId: number
  name: string
  subject: string
  inviteCode: string
  instructorId: number
  instructorName: string
  studentCount: number
}

export interface MemberView {
  userId: number
  username: string
  displayName: string
  role: string
  audienceType: string
}

export interface CoursewareView {
  id: number
  institutionId: number
  title: string
  fileName: string
  pageCount: number
  boxCount: number
  status: string
  publishedClassroomIds: number[]
  createdAt: string
}

export interface TutorCitation {
  coursewareId: number
  coursewareTitle: string
  pageNo: number
  boxId: number
  boxIndex: number
  blockType: string
  excerpt: string
  normX: number
  normY: number
  normW: number
  normH: number
  score: number
}

export interface SafetyDecision {
  allowed: boolean
  reasonCode: string
  message: string
  usedMinutesToday: number
  dailyLimitMinutes: number
  remainingMinutes: number
  usedTurnsToday: number
  dailyLimitTurns: number
  curfewWindow: string
  inCurfew: boolean
}

export interface SafetyStatusView {
  studentId: number
  studentName: string
  audienceType: string
  policyScope: string
  dailyLimitMinutes: number
  dailyLimitTurns: number
  curfewStart: string
  curfewEnd: string
  timezone: string
  policyEnabled: boolean
  usedMinutesToday: number
  remainingMinutes: number
  usedTurnsToday: number
  allowedNow: boolean
  statusCode: string
  statusMessage: string
  inCurfew: boolean
}

export interface ContextBudgetView {
  maxContextTokens: number
  systemReserveTokens: number
  summaryTokens: number
  activeTurnTokens: number
  totalUsedTokens: number
  remainingTokens: number
  utilizationRatio: number
  activeTurnCount: number
  compactedTurnCount: number
  keepRecentTurns: number
  shouldCompact: boolean
  latestSummary: string
  totalTokensSaved: number
}

export interface CompactionResultView {
  compacted: boolean
  compactionId: number | null
  compactedTurnCount: number
  keptRecentTurns: number
  tokensBefore: number
  tokensAfter: number
  tokensSaved: number
  summaryText: string
  budgetStatus: ContextBudgetView
}

export interface ProviderPreset {
  providerType: string
  label: string
  region: string
  defaultBaseUrl: string
  defaultModel: string
  description: string
}

export interface ProviderConnectionView {
  id: number
  institutionId: number
  name: string
  providerType: string
  region: string
  baseUrl: string
  hasApiKey: boolean
  apiKeyPreview: string
  defaultModel: string
  purpose: string
  isDefault: boolean
  enabled: boolean
  timeoutSeconds: number
  lastCheckStatus: string
  lastCheckLatencyMs: number | null
  lastCheckMessage: string
  lastCheckedAt: string
}

export interface ConnectivityCheckResult {
  id: number
  endpoint: string
  status: string
  httpStatus: number
  latencyMs: number
  modelCount: number
  message: string
  checkedAt: string
}

export interface CoursewareDeleteResult {
  coursewareId: number
  title: string
  deletedIndexRecords: number
  deletedBoxes: number
  detachedClassrooms: number
  deletedQuizzes: number
  deletedFile: boolean
  remainingInstitutionChunks: number
  rebuildRequired: boolean
}

export interface TutorAskResponse {
  turnId: number
  classroomId: number
  coursewareId: number | null
  question: string
  answer: string
  engineMode: string
  detectedTopic: string
  citations: TutorCitation[]
  tokensUsed: number
  costCents: number
  safetyStatus: SafetyDecision
  contextBudget?: ContextBudgetView
}

export interface TutorTurnView {
  turnId: number
  classroomId: number
  coursewareId: number | null
  question: string
  answer: string
  engineMode: string
  tokensUsed: number
  citations: TutorCitation[]
  createdAt: string
}

export interface KnowledgeGap {
  id: number
  classroomId: number
  coursewareId: number | null
  topicName: string
  questionCount: number
  missCount: number
  masteryScore: number
  lastSeenAt: string
}

export interface InstitutionUsageSummary {
  institutionId: number
  institutionName: string
  creditBalanceCents: number
  totalStudyMinutes: number
  totalTurns: number
  totalTokens: number
  totalVoiceMinutes: number
  totalCostCents: number
  topKnowledgeGaps: KnowledgeGap[]
}

export interface StudentUsageSummary {
  studentId: number
  studentName: string
  audienceType: string
  todayStudyMinutes: number
  todayTurns: number
  recent7dMinutes: number
  recent7dTurns: number
  todayCostCents: number
}

export interface RadarAxisPoint {
  id: number
  topicName: string
  questionCount: number
  missCount: number
  masteryScore: number
  riskLevel: 'HIGH' | 'MEDIUM' | 'LOW'
}

export interface ClassroomRadarView {
  classroomId: number
  classroomName: string
  subject: string
  totalQuestions: number
  avgMasteryScore: number
  axes: RadarAxisPoint[]
}

export interface DailyStudyPoint {
  date: string
  label: string
  studyMinutes: number
  turnCount: number
  voiceMinutes: number
}

export interface GuardianWeeklyReport {
  studentId: number
  studentName: string
  audienceType: string
  periodStart: string
  periodEnd: string
  totalMinutes7d: number
  totalTurns7d: number
  totalVoiceMinutes7d: number
  activeDays7d: number
  dailyBreakdown: DailyStudyPoint[]
  weakTopics: KnowledgeGap[]
  weeklyAdvice: string
}

export interface VoiceCapabilities {
  enabled: boolean
  wsPath: string
  detectorMode: string
  asrMode: string
  ttsMode: string
  ttsVoice: string
  pcmSampleRate: number
  silenceCommitMs: number
  bargeInMinSpeechMs: number
  supportsBargeIn: boolean
  supportsBackchannelTolerance: boolean
}

export interface QuizQuestionView {
  id: number
  seq: number
  questionType: 'single_choice' | 'multiple_select'
  topicName: string
  prompt: string
  options: string[]
  correctIndex: number | null
  correctIndices: number[] | null
  allowPartialCredit: boolean
  hintText: string
  citation: TutorCitation
}

export interface QuizDetailView {
  id: number
  classroomId: number
  coursewareId: number
  coursewareTitle: string
  title: string
  questionCount: number
  createdAt: string
  questions: QuizQuestionView[]
}

export interface GradedQuestionResult {
  questionId: number
  seq: number
  questionType: 'single_choice' | 'multiple_select'
  topicName: string
  selectedIndex: number
  selectedIndices: number[]
  correctIndex: number
  correctIndices: number[]
  correct: boolean
  scoreRatio: number
  gradeStatus: 'FULL' | 'PARTIAL' | 'WRONG'
  hintText: string
  explanation: string
  citation: TutorCitation
}

export interface QuizSubmitResult {
  attemptId: number
  quizId: number
  totalCount: number
  correctCount: number
  earnedPoints: number
  scorePercent: number
  dueReviewCount: number
  results: GradedQuestionResult[]
}

export interface ReviewCardView {
  cardId: number
  classroomId: number
  coursewareId: number
  questionId: number
  questionType: 'single_choice' | 'multiple_select'
  topicName: string
  prompt: string
  options: string[]
  hintText: string
  repetitions: number
  intervalDays: number
  easeFactor: number
  wrongCount: number
  nextReviewAt: string
  status: string
  citation: TutorCitation
}

export interface ReviewSubmitResult {
  cardId: number
  questionType: 'single_choice' | 'multiple_select'
  correct: boolean
  scoreRatio: number
  gradeStatus: 'FULL' | 'PARTIAL' | 'WRONG'
  correctIndex: number
  correctIndices: number[]
  hintText: string
  explanation: string
  repetitions: number
  intervalDays: number
  easeFactor: number
  nextReviewAt: string
  status: string
  citation: TutorCitation
}

export interface UpstreamStatusView {
  enabled: boolean
  reachable: boolean
  configuredUrl: string
  protocolMode: string
  upstreamProtocolVersion: string
  workerCount: number
  coordinationMode: string
  redisStatus: string
  fallbackEngine: string
}

export interface SkippedRosterRow {
  lineNo: number
  identifier: string
  reason: string
}

export interface RosterImportSummary {
  classroomId: number
  classroomName: string
  totalRows: number
  createdStudents: number
  reusedStudents: number
  enrolledCount: number
  guardianLinksCreated: number
  skippedRows: SkippedRosterRow[]
}

const TOKEN_KEY = 'deeptutor_pro_token'

export function getStoredToken(): string {
  return localStorage.getItem(TOKEN_KEY) || ''
}

export function setStoredToken(token: string) {
  if (token) {
    localStorage.setItem(TOKEN_KEY, token)
  } else {
    localStorage.removeItem(TOKEN_KEY)
  }
}

async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const token = getStoredToken()
  const headers = new Headers(init.headers)
  if (token) {
    headers.set('Authorization', `Bearer ${token}`)
  }
  if (!(init.body instanceof FormData) && init.body && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json')
  }

  const res = await fetch(path, { ...init, headers })
  const payload = (await res.json().catch(() => null)) as ApiResponse<T> | null
  if (!res.ok || !payload || payload.code !== 'OK') {
    throw new ApiError(
      res.status,
      payload?.code || `HTTP_${res.status}`,
      payload?.message || '请求失败',
      payload?.data
    )
  }
  return payload.data
}

export const api = {
  getDemoAccounts: () => request<DemoAccountHint[]>('/api/auth/demo-accounts'),
  login: (institutionCode: string, username: string, password: string) =>
    request<LoginResult>('/api/auth/login', {
      method: 'POST',
      body: JSON.stringify({ institutionCode, username, password }),
    }),
  me: () => request<LoginResult>('/api/auth/me'),
  logout: () => request<null>('/api/auth/logout', { method: 'POST' }),

  listClassrooms: () => request<ClassroomView[]>('/api/academic/classrooms'),
  createClassroom: (name: string, subject: string) =>
    request<ClassroomView>('/api/academic/classrooms', {
      method: 'POST',
      body: JSON.stringify({ name, subject }),
    }),
  joinClassroom: (inviteCode: string) =>
    request<ClassroomView>('/api/academic/classrooms/join', {
      method: 'POST',
      body: JSON.stringify({ inviteCode }),
    }),
  listVisibleStudents: () => request<MemberView[]>('/api/academic/students'),
  importRosterCsv: (classroomId: number, csvContent: string) =>
    request<RosterImportSummary>(`/api/academic/classrooms/${classroomId}/roster-import`, {
      method: 'POST',
      body: JSON.stringify({ csvContent }),
    }),

  listInstitutionCourseware: () => request<CoursewareView[]>('/api/courseware'),
  listClassroomCourseware: (classroomId: number) =>
    request<CoursewareView[]>(`/api/courseware/classroom/${classroomId}`),
  uploadCourseware: (file: File, title: string, classroomId?: number) => {
    const form = new FormData()
    form.append('file', file)
    if (title) form.append('title', title)
    if (classroomId) form.append('classroomId', String(classroomId))
    return request<CoursewareView>('/api/courseware/upload', {
      method: 'POST',
      body: form,
    })
  },
  publishCourseware: (coursewareId: number, classroomId: number) =>
    request<unknown>(`/api/courseware/${coursewareId}/publish`, {
      method: 'POST',
      body: JSON.stringify({ classroomId }),
    }),
  deleteCourseware: (coursewareId: number) =>
    request<CoursewareDeleteResult>(`/api/courseware/${coursewareId}`, {
      method: 'DELETE',
    }),
  fetchPdfBytes: async (coursewareId: number, classroomId?: number): Promise<Uint8Array> => {
    const token = getStoredToken()
    const query = classroomId ? `?classroomId=${classroomId}` : ''
    const res = await fetch(`/api/courseware/${coursewareId}/file${query}`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    })
    if (!res.ok) {
      throw new ApiError(res.status, 'PDF_LOAD_FAILED', '加载教材 PDF 文件失败')
    }
    return new Uint8Array(await res.arrayBuffer())
  },

  askTutor: (classroomId: number, coursewareId: number | null, question: string) =>
    request<TutorAskResponse>('/api/tutor/ask', {
      method: 'POST',
      body: JSON.stringify({ classroomId, coursewareId, question }),
    }),
  listTutorHistory: (classroomId: number, coursewareId?: number | null) => {
    const q = coursewareId ? `&coursewareId=${coursewareId}` : ''
    return request<TutorTurnView[]>(`/api/tutor/history?classroomId=${classroomId}${q}`)
  },
  getContextStatus: (classroomId: number, coursewareId?: number | null) => {
    const q = coursewareId ? `&coursewareId=${coursewareId}` : ''
    return request<ContextBudgetView>(`/api/tutor/context-status?classroomId=${classroomId}${q}`)
  },
  compactTutorSession: (classroomId: number, coursewareId?: number | null, keepRecentTurns?: number) =>
    request<CompactionResultView>('/api/tutor/compact', {
      method: 'POST',
      body: JSON.stringify({ classroomId, coursewareId, keepRecentTurns }),
    }),
  getUpstreamStatus: () => request<UpstreamStatusView>('/api/tutor/upstream-status'),

  listProviderPresets: () => request<ProviderPreset[]>('/api/providers/presets'),
  listProviders: () => request<ProviderConnectionView[]>('/api/providers'),
  createProvider: (payload: {
    name: string
    providerType: string
    region?: string
    baseUrl: string
    apiKey?: string
    defaultModel: string
    purpose?: string
    isDefault?: boolean
    enabled?: boolean
    timeoutSeconds?: number
  }) =>
    request<ProviderConnectionView>('/api/providers', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  updateProvider: (
    id: number,
    payload: {
      name?: string
      providerType?: string
      region?: string
      baseUrl?: string
      apiKey?: string | null
      defaultModel?: string
      purpose?: string
      isDefault?: boolean
      enabled?: boolean
      timeoutSeconds?: number
    }
  ) =>
    request<ProviderConnectionView>(`/api/providers/${id}`, {
      method: 'PUT',
      body: JSON.stringify(payload),
    }),
  setDefaultProvider: (id: number) =>
    request<ProviderConnectionView>(`/api/providers/${id}/default`, { method: 'POST' }),
  checkProvider: (id: number) =>
    request<ConnectivityCheckResult>(`/api/providers/${id}/check`, { method: 'POST' }),
  deleteProvider: (id: number) =>
    request<null>(`/api/providers/${id}`, { method: 'DELETE' }),

  getSafetyStatus: (studentId?: number, classroomId?: number) => {
    const params = new URLSearchParams()
    if (studentId) params.set('studentId', String(studentId))
    if (classroomId) params.set('classroomId', String(classroomId))
    const qs = params.toString() ? `?${params.toString()}` : ''
    return request<SafetyStatusView>(`/api/safety/status${qs}`)
  },
  updateSafetyPolicy: (payload: {
    scopeType: string
    scopeId?: number
    dailyLimitMinutes: number
    dailyLimitTurns: number
    curfewStart: string
    curfewEnd: string
    timezone?: string
    enabled?: boolean
  }) =>
    request<unknown>('/api/safety/policy', {
      method: 'PUT',
      body: JSON.stringify(payload),
    }),

  getInstitutionSummary: () => request<InstitutionUsageSummary>('/api/analytics/institution/summary'),
  getClassroomRadar: (classroomId: number) =>
    request<ClassroomRadarView>(`/api/analytics/classroom/${classroomId}/radar`),
  getStudentSummary: (studentId: number) =>
    request<StudentUsageSummary>(`/api/analytics/student/${studentId}/summary`),
  getGuardianWeeklyReport: (studentId: number) =>
    request<GuardianWeeklyReport>(`/api/analytics/guardian/weekly-report/${studentId}`),
  getVoiceCapabilities: () => request<VoiceCapabilities>('/api/voice/capabilities'),

  generateQuiz: (
    classroomId: number,
    coursewareId: number,
    questionCount = 3,
    title?: string,
    includeMultipleSelect = false
  ) =>
    request<QuizDetailView>('/api/quiz/generate', {
      method: 'POST',
      body: JSON.stringify({ classroomId, coursewareId, questionCount, title, includeMultipleSelect }),
    }),
  listClassroomQuizzes: (classroomId: number) =>
    request<QuizDetailView[]>(`/api/quiz/classroom/${classroomId}`),
  submitQuiz: (
    quizId: number,
    answers: Array<{ questionId: number; selectedIndex?: number; selectedIndices?: number[] }>
  ) =>
    request<QuizSubmitResult>(`/api/quiz/${quizId}/submit`, {
      method: 'POST',
      body: JSON.stringify({ answers }),
    }),
  listDueReviews: (classroomId: number) =>
    request<ReviewCardView[]>(`/api/quiz/reviews/due?classroomId=${classroomId}`),
  submitReviewCard: (
    cardId: number,
    selectedIndex: number | undefined,
    confident = true,
    selectedIndices?: number[]
  ) =>
    request<ReviewSubmitResult>(`/api/quiz/reviews/${cardId}/submit`, {
      method: 'POST',
      body: JSON.stringify({ selectedIndex, selectedIndices, confident }),
    }),
}

export function buildVoiceWsUrl(): string {
  const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
  const token = encodeURIComponent(getStoredToken())
  return `${protocol}//${window.location.host}/ws/voice?token=${token}`
}
