import { defineStore } from 'pinia'
import { api, AuthUser, getStoredToken, setStoredToken } from '../api/client'

export const useAuthStore = defineStore('auth', {
  state: () => ({
    token: getStoredToken(),
    user: null as AuthUser | null,
    institutionCode: '',
    institutionName: '',
    initialized: false,
  }),
  getters: {
    isAuthenticated: (state) => Boolean(state.token && state.user),
  },
  actions: {
    async restore() {
      if (!this.token) {
        this.initialized = true
        return
      }
      try {
        const res = await api.me()
        this.user = res.user
        this.institutionCode = res.institutionCode
        this.institutionName = res.institutionName
      } catch {
        this.clearSession()
      } finally {
        this.initialized = true
      }
    },
    async login(institutionCode: string, username: string, password: string) {
      const res = await api.login(institutionCode, username, password)
      this.token = res.token
      this.user = res.user
      this.institutionCode = res.institutionCode
      this.institutionName = res.institutionName
      setStoredToken(res.token)
      return res
    },
    async logout() {
      try {
        await api.logout()
      } catch {
        // 忽略已失效会话
      }
      this.clearSession()
    },
    clearSession() {
      this.token = ''
      this.user = null
      this.institutionCode = ''
      this.institutionName = ''
      setStoredToken('')
    },
  },
})
