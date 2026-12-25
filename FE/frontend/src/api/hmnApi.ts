import axios from 'axios'

const BASE_URL = import.meta.env.VITE_API_BASE_URL || ''

export const api = axios.create({
  baseURL: BASE_URL,
  headers: { 'Content-Type': 'application/json' }
})

const TOKEN_KEY = 'hmn_jwt_token'
const REFRESH_KEY = 'hmn_refresh_token'

export function getStoredToken(): string | null {
  return localStorage.getItem(TOKEN_KEY)
}

export function clearTokens(): void {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(REFRESH_KEY)
}

api.interceptors.request.use((config) => {
  const token = getStoredToken()
  if (token && !config.url?.includes('/api/auth/login')) {
    config.headers['X-Authorization'] = `Bearer ${token}`
  }
  return config
})

export interface AuthUser {
  id: { id: string }
  email: string
  firstName?: string
  lastName?: string
  authority: 'SYS_ADMIN' | 'TENANT_ADMIN' | 'CUSTOMER_USER'
  customerId?: { id: string }
  additionalInfo?: { role?: string; smartOfficeRole?: string }
}

export interface DeviceStatusItem {
  deviceId: string
  name: string
  label: string | null
  online: boolean
  status: 'ONLINE' | 'OFFLINE'
  lastActivityTime: number | null
  secondsSinceLastSeen: number | null
}

export interface DeviceStatusSummary {
  total: number
  online: number
  offline: number
  devices: DeviceStatusItem[]
}

export interface FloorplanNode {
  id: string
  entityType: string
  name: string
  type: string
  label: string | null
  attributes: Record<string, unknown>
  children: FloorplanNode[]
}

export interface SmartOfficeUser {
  id: string
  email: string
  firstName: string | null
  lastName: string | null
  role: string
  authority: string
  customerId: string | null
  createdTime: number
}

export interface AlarmItem {
  id: { id: string }
  type: string
  severity: string
  status: string
  originatorName?: string
  createdTime: number
}

export interface ScheduleItem {
  id: string
  name: string
  targetZoneType: string
  cronHhmm: string
  commandMethod: string
  commandParams: Record<string, unknown>
  enabled: boolean
}

export interface PinItem {
  id: string
  roomId: string | null
  pinLast2: string
  label: string
  pinType: string
  accessLevel: number
  expiresAt: string | null
  maxUses: number | null
  usedCount: number
  revoked: boolean
}

export interface PowerReportItem {
  roomId: string
  roomName: string
  estimatedKwh: number
  lightHours: number
  fanHours: number
}

export interface RoomBookingItem {
  id: string
  roomId: string
  organizerEmail: string
  title: string
  startTime: string
  endTime: string
  status: string
}

export interface HotDeskItem {
  seatCode: string
  occupied: boolean
  reservedByEmail: string | null
  reservedUntil: string | null
}

export interface RoomHealthInsightDto {
  deviceId: string
  deviceName: string
  roomLabel: string
  healthScore: number
  status: string
  latestTemp: number | null
  latestGas: number | null
  latestPir: number | null
  anomalyMessage: string
}

export interface EnergyForecastDto {
  estimated7DayKwh: number
  projectedMonthlyKwh: number
  projectedMonthlyCostVnd: number
  wasteFinding: string
  recommendedScheduleName: string
  recommendedCronHhmm: string
  recommendedZoneType: string
}

export interface MaintenanceRiskDto {
  deviceId: string
  deviceName: string
  runtimeHours: number
  riskPct: number
  remainingDays: number
  priority: string
  recommendation: string
}

export interface SecurityAnomalyDto {
  pinId: string | null
  label: string
  severity: string
  reason: string
  detectedAt: string
}

export interface AiInsightsResponse {
  generatedAt: string
  executiveDigest: string[]
  roomHealth: RoomHealthInsightDto[]
  energyForecast: EnergyForecastDto
  maintenanceRisks: MaintenanceRiskDto[]
  securityAnomalies: SecurityAnomalyDto[]
}

export interface PinAccessLogItem {
  id: string
  roomId: string
  deviceId: string
  pinId: string | null
  accessLevel: number | null
  granted: boolean
  reason: string
  attemptedAt: string
}

export interface AttendanceSummaryItem {
  label: string
  date: string
  firstCheckIn: string
  lastCheckOut: string
  workedHours: number
  totalCheckIns: number
}

export interface ControlAuditLogItem {
  id: string
  roomId: string
  deviceId: string
  actorType: string
  actorName: string
  commandMethod: string
  commandParams: Record<string, unknown>
  createdAt: string
}

export interface TempPoint {
  t: string
  v: number
}

export const hmnApi = {
  async login(username: string, password: string): Promise<AuthUser> {
    clearTokens()
    const { data } = await api.post<{ token: string; refreshToken: string }>('/api/auth/login', {
      username: username.trim(),
      password: password.trim()
    })
    localStorage.setItem(TOKEN_KEY, data.token)
    localStorage.setItem(REFRESH_KEY, data.refreshToken)
    return this.getCurrentUser()
  },

  async getCurrentUser(): Promise<AuthUser> {
    const { data } = await api.get<AuthUser>('/api/auth/user')
    return data
  },

  async getDevicesStatus(): Promise<DeviceStatusSummary> {
    const { data } = await api.get<DeviceStatusSummary>('/api/smart-office/v1/devices/status')
    return data
  },

  async getFloorplan(): Promise<FloorplanNode[]> {
    const { data } = await api.get<FloorplanNode[]>('/api/smart-office/v1/floorplan')
    return data
  },

  async getActiveAlarms(): Promise<AlarmItem[]> {
    const { data } = await api.get<{ data: AlarmItem[] }>('/api/alarms?pageSize=20&page=0&statusList=ACTIVE')
    return data?.data || []
  },

  async acknowledgeAlarm(alarmId: string): Promise<void> {
    await api.post(`/api/alarm/${alarmId}/ack`)
  },

  async controlRoom(roomId: string, method: string, params: Record<string, unknown>): Promise<unknown> {
    const { data } = await api.post(`/api/smart-office/v1/rooms/${roomId}/control`, { method, params })
    return data
  },

  async setManualOverride(roomId: string, enabled: boolean, durationMinutes = 60): Promise<unknown> {
    const { data } = await api.put(`/api/smart-office/v1/rooms/${roomId}/manual-override`, {
      enabled,
      durationMinutes
    })
    return data
  },

  async emergencyUnlockAll(): Promise<{ unlockedRooms: number }> {
    const { data } = await api.post<{ unlockedRooms: number }>('/api/smart-office/v1/emergency/unlock-all')
    return data
  },

  async getAdminUsers(): Promise<SmartOfficeUser[]> {
    const { data } = await api.get<SmartOfficeUser[]>('/api/smart-office/v1/admin/users')
    return data
  },

  async createAdminUser(payload: {
    email: string
    password: string
    firstName: string
    lastName: string
    role: string
  }): Promise<SmartOfficeUser> {
    const { data } = await api.post<SmartOfficeUser>('/api/smart-office/v1/admin/users', payload)
    return data
  },

  async getSchedules(): Promise<ScheduleItem[]> {
    const { data } = await api.get<ScheduleItem[]>('/api/smart-office/v1/schedules')
    return data
  },

  async deleteSchedule(scheduleId: string): Promise<void> {
    await api.delete(`/api/smart-office/v1/schedules/${scheduleId}`)
  },

  async getPins(): Promise<PinItem[]> {
    const { data } = await api.get<PinItem[]>('/api/smart-office/v1/pins')
    return data
  },

  async createGuestPin(payload: {
    pin: string
    label: string
    roomId: string | null
    expiresAt: string
    maxUses: number
  }): Promise<PinItem> {
    const { data } = await api.post<PinItem>('/api/smart-office/v1/pins/guest', payload)
    return data
  },

  async revokePin(pinId: string, isGuest: boolean): Promise<void> {
    await api.delete(isGuest ? `/api/smart-office/v1/pins/guest/${pinId}` : `/api/smart-office/v1/pins/${pinId}`)
  },

  async getPowerReport(): Promise<PowerReportItem[]> {
    const endTs = Date.now()
    const startTs = endTs - 7 * 24 * 3600 * 1000
    const { data } = await api.get<PowerReportItem[]>(
      `/api/smart-office/v1/reports/power-consumption?startTs=${startTs}&endTs=${endTs}`
    )
    return data
  },

  async downloadPowerCsv(): Promise<void> {
    const endTs = Date.now()
    const startTs = endTs - 7 * 24 * 3600 * 1000
    const res = await api.get(`/api/smart-office/v1/reports/export?startTs=${startTs}&endTs=${endTs}`, {
      responseType: 'blob'
    })
    const url = URL.createObjectURL(res.data)
    const a = document.createElement('a')
    a.href = url
    a.download = 'smart-office-power-report.csv'
    a.click()
    URL.revokeObjectURL(url)
  },

  async getBookings(): Promise<RoomBookingItem[]> {
    const { data } = await api.get<RoomBookingItem[]>('/api/smart-office/v1/bookings')
    return data
  },

  async createBooking(payload: {
    roomId: string
    title: string
    startTime: string
    endTime: string
  }): Promise<RoomBookingItem> {
    const { data } = await api.post<RoomBookingItem>('/api/smart-office/v1/bookings', payload)
    return data
  },

  async cancelBooking(bookingId: string): Promise<void> {
    await api.delete(`/api/smart-office/v1/bookings/${bookingId}`)
  },

  async getHotDesks(): Promise<HotDeskItem[]> {
    const { data } = await api.get<HotDeskItem[]>('/api/smart-office/v1/hot-desks')
    return data
  },

  async reserveHotDesk(seatCode: string, hours = 4): Promise<HotDeskItem> {
    const { data } = await api.post<HotDeskItem>(`/api/smart-office/v1/hot-desks/${seatCode}/reserve`, { hours })
    return data
  },

  async releaseHotDesk(seatCode: string): Promise<void> {
    await api.delete(`/api/smart-office/v1/hot-desks/${seatCode}`)
  },

  async getAiInsights(): Promise<AiInsightsResponse> {
    const { data } = await api.get<AiInsightsResponse>('/api/smart-office/v1/ai/insights')
    return data
  },

  async getDeviceTempHistory(deviceId: string): Promise<TempPoint[]> {
    const endTs = Date.now()
    const startTs = endTs - 24 * 3600 * 1000
    const { data } = await api.get<Record<string, Array<{ ts: number; value: string }>>>(
      `/api/plugins/telemetry/DEVICE/${deviceId}/values/timeseries?keys=temp,temperature&startTs=${startTs}&endTs=${endTs}&limit=24`
    )
    const raw = data?.temp?.length ? data.temp : data?.temperature || []
    return raw
      .slice()
      .sort((a, b) => a.ts - b.ts)
      .map((pt) => ({
        t: new Date(pt.ts).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }),
        v: Number(Number(pt.value).toFixed(1))
      }))
      .filter((pt) => !Number.isNaN(pt.v))
  },

  async createPermanentPin(payload: {
    pin: string
    label: string
    accessLevel: number
    roomId: string | null
  }): Promise<PinItem> {
    const { data } = await api.post<PinItem>('/api/smart-office/v1/pins', payload)
    return data
  },

  async getPinLogs(): Promise<PinAccessLogItem[]> {
    const { data } = await api.get<{ data: PinAccessLogItem[] }>('/api/smart-office/v1/pins/logs?page=0&size=30')
    return data?.data || []
  },

  async createSchedule(payload: {
    name: string
    targetZoneType: string
    cronHhmm: string
    commandMethod: string
    commandParams: Record<string, unknown>
    enabled: boolean
  }): Promise<ScheduleItem> {
    const { data } = await api.post<ScheduleItem>('/api/smart-office/v1/schedules', payload)
    return data
  },

  async getAttendance(): Promise<AttendanceSummaryItem[]> {
    const { data } = await api.get<AttendanceSummaryItem[]>('/api/smart-office/v1/attendance')
    return data
  },

  async getControlAuditLogs(): Promise<ControlAuditLogItem[]> {
    const { data } = await api.get<{ data: ControlAuditLogItem[] }>('/api/smart-office/v1/audit-logs/controls?page=0&size=30')
    return data?.data || []
  }
}
