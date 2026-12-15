export interface ApiEnvelope<T> {
  code: string
  message: string
  data: T
}

const TOKEN_STORAGE_KEY = 'dt_miniapp_token'
const BASE_URL = (import.meta.env?.VITE_API_BASE_URL as string) || 'http://localhost:8080'

export function getToken(): string {
  return String(uni.getStorageSync(TOKEN_STORAGE_KEY) || '')
}

export function saveToken(token: string): void {
  uni.setStorageSync(TOKEN_STORAGE_KEY, token)
}

function request<T>(path: string, method: 'GET' | 'POST' | 'PUT', data?: Record<string, unknown>): Promise<T> {
  const token = getToken()
  return new Promise((resolve, reject) => {
    uni.request({
      url: `${BASE_URL}${path}`,
      method,
      data,
      header: {
        'Content-Type': 'application/json',
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
      success: (res) => {
        const body = res.data as ApiEnvelope<T> | undefined
        if (res.statusCode >= 200 && res.statusCode < 300 && body && body.code === 'OK') {
          resolve(body.data)
        } else {
          reject(new Error(body?.message || `请求失败 (${res.statusCode})`))
        }
      },
      fail: (err) => reject(new Error(err.errMsg || '网络连接失败')),
    })
  })
}

export const miniappApi = {
  codeLogin: (payload: { institutionCode: string; wxCode: string; username?: string; password?: string }) =>
    request<{ session: { token: string; user: { userId: number; displayName: string; role: string } } }>(
      '/api/miniapp/auth/code-login',
      'POST',
      payload
    ),
  listClassrooms: () =>
    request<Array<{ id: number; name: string; subject: string; inviteCode: string }>>(
      '/api/academic/classrooms',
      'GET'
    ),
  scanJoin: (qrPayload: string) =>
    request<{ id: number; name: string }>('/api/miniapp/classrooms/scan-join', 'POST', { qrPayload }),
  askHomework: (payload: {
    classroomId: number
    question: string
    photoOcrText?: string
    voiceMinutes?: number
  }) =>
    request<{
      answer: string
      citations: Array<{ pageNo: number; excerpt: string }>
    }>('/api/miniapp/homework/ask', 'POST', payload),
  guardianDigest: (studentId: number) =>
    request<{
      weeklyReport: {
        studentName: string
        periodStart: string
        periodEnd: string
        totalMinutes7d: number
        totalTurns7d: number
        weeklyAdvice: string
        dailyBreakdown: Array<{ label: string; studyMinutes: number }>
      }
      safetyStatus: { usedMinutesToday: number; dailyLimitMinutes: number; curfewStart: string; curfewEnd: string }
    }>(`/api/miniapp/guardian/weekly-digest/${studentId}`, 'GET'),
  listPackages: () =>
    request<
      Array<{
        id: number
        code: string
        name: string
        description: string
        priceCents: number
        voiceMinutesGrant: number
        durationDays: number
      }>
    >('/api/billing/packages', 'GET'),
  createOrder: (packageId: number) =>
    request<{ outTradeNo: string; packageName: string; amountCents: number; prepayId: string }>(
      '/api/billing/orders',
      'POST',
      { packageId, provider: 'WECHAT_PAY' }
    ),
}
