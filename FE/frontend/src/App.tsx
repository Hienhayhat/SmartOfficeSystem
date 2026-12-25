import { useCallback, useEffect, useMemo, useState } from 'react'
import { useTranslation } from 'react-i18next'
import {
  Activity, AlertTriangle, ArrowRight, Bell, Building2, Calendar, Check, ChevronDown,
  ChevronLeft, ChevronRight, Clock3, Command, Download, Eye, EyeOff, Fan, FileBarChart,
  Globe, KeyRound, LayoutDashboard, Lightbulb, Lock, LockKeyhole, LogOut, Mail, Menu, Moon,
  Plus, RefreshCw, Search, Shield, ShieldAlert, ShieldCheck, SlidersHorizontal, Sparkles,
  Sun, Thermometer, Users, Wifi, Wind, Wrench, X, Zap
} from 'lucide-react'
import { Area, AreaChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { clearTokens, getStoredToken, hmnApi } from './api/hmnApi'
import type {
  AiInsightsResponse, AlarmItem, AttendanceSummaryItem, AuthUser, ControlAuditLogItem,
  DeviceStatusSummary, FloorplanNode, HotDeskItem, PinAccessLogItem, PinItem,
  PowerReportItem, RoomBookingItem, ScheduleItem, SmartOfficeUser, TempPoint
} from './api/hmnApi'
import './App.css'

const chartSample = [
  { t: '08:00', v: 22.8 }, { t: '10:00', v: 23.4 }, { t: '12:00', v: 24.1 },
  { t: '14:00', v: 24.5 }, { t: '16:00', v: 23.8 }, { t: '18:00', v: 23.1 }
]

function flattenRooms(nodes: FloorplanNode[]): FloorplanNode[] {
  const result: FloorplanNode[] = []
  const walk = (list: FloorplanNode[]) => {
    for (const n of list) {
      if (n.type === 'Room' || n.name.startsWith('Room-')) {
        result.push(n)
      }
      if (n.children?.length) walk(n.children)
    }
  }
  walk(nodes)
  return result
}

function App() {
  const { t, i18n } = useTranslation()
  const [user, setUser] = useState<AuthUser | null>(null)
  const [authChecking, setAuthChecking] = useState(true)
  const [page, setPage] = useState('Overview')
  const [collapsed, setCollapsed] = useState(false)
  const [dark, setDark] = useState(false)
  const [query, setQuery] = useState('')
  const [toast, setToast] = useState('')
  const [languageOpen, setLanguageOpen] = useState(false)
  const [createUserModal, setCreateUserModal] = useState(false)
  const [createPinModal, setCreatePinModal] = useState<'permanent' | 'guest' | null>(null)
  const [createScheduleModal, setCreateScheduleModal] = useState(false)
  const [createBookingModal, setCreateBookingModal] = useState(false)
  const [reportTab, setReportTab] = useState<'power' | 'attendance' | 'audit'>('power')

  // Live BE state
  const [deviceSummary, setDeviceSummary] = useState<DeviceStatusSummary>({ total: 0, online: 0, offline: 0, devices: [] })
  const [rooms, setRooms] = useState<FloorplanNode[]>([])
  const [alarms, setAlarms] = useState<AlarmItem[]>([])
  const [users, setUsers] = useState<SmartOfficeUser[]>([])
  const [schedules, setSchedules] = useState<ScheduleItem[]>([])
  const [pins, setPins] = useState<PinItem[]>([])
  const [pinLogs, setPinLogs] = useState<PinAccessLogItem[]>([])
  const [powerReport, setPowerReport] = useState<PowerReportItem[]>([])
  const [attendance, setAttendance] = useState<AttendanceSummaryItem[]>([])
  const [controlLogs, setControlLogs] = useState<ControlAuditLogItem[]>([])
  const [bookings, setBookings] = useState<RoomBookingItem[]>([])
  const [hotDesks, setHotDesks] = useState<HotDeskItem[]>([])
  const [aiInsights, setAiInsights] = useState<AiInsightsResponse | null>(null)
  const [tempHistory, setTempHistory] = useState<TempPoint[]>([])
  const [loading, setLoading] = useState(false)

  const isAdmin = user?.authority === 'TENANT_ADMIN' || user?.authority === 'SYS_ADMIN'
  const rawRole = (user?.additionalInfo?.role || user?.additionalInfo?.smartOfficeRole || (isAdmin ? 'IT_ADMIN' : 'EMPLOYEE')).toUpperCase()
  const role: 'IT_ADMIN' | 'DIRECTOR' | 'HR_RECEPTION' | 'EMPLOYEE' =
    isAdmin || rawRole === 'IT_ADMIN' ? 'IT_ADMIN'
    : rawRole === 'DIRECTOR' ? 'DIRECTOR'
    : (rawRole === 'HR_RECEPTION' || rawRole === 'HR_RECEPTIONIST') ? 'HR_RECEPTION'
    : 'EMPLOYEE'
  const userRole = role
  const roleInfo = {
    IT_ADMIN: { label: 'Quản trị IT (Toàn quyền)', scope: 'Toàn bộ 8 phòng, User, PIN, Lịch tự động, AI & Báo cáo' },
    DIRECTOR: { label: 'Giám đốc (Điều hành)', scope: 'Phòng Giám đốc/Họp, AI Digest, Báo cáo điện & Nhật ký ra vào' },
    HR_RECEPTION: { label: 'Hành chính / Lễ tân', scope: 'Khu vực chung, Cấp PIN khách, Lịch tự động & Chấm công' },
    EMPLOYEE: { label: 'Nhân viên văn phòng', scope: 'Xem trạng thái phòng, Đặt phòng họp, Hot-Desk & Chấm công' }
  }[role]

  const canManageOps = role === 'IT_ADMIN' || role === 'HR_RECEPTION'
  const canViewAi = role !== 'EMPLOYEE'
  const canViewDevices = role !== 'EMPLOYEE'
  const canControlAny = role !== 'EMPLOYEE'
  const canViewAlerts = role !== 'EMPLOYEE'
  const canAckAlerts = role === 'IT_ADMIN' || role === 'DIRECTOR'
  const canViewSchedules = role !== 'EMPLOYEE'
  const canViewPinAccess = role !== 'EMPLOYEE'
  const canCreatePermanentPin = role === 'IT_ADMIN'
  const canCreateGuestPin = role === 'IT_ADMIN' || role === 'HR_RECEPTION'
  const canViewPowerReport = role === 'IT_ADMIN' || role === 'DIRECTOR'
  const canViewAuditReport = role !== 'EMPLOYEE'

  const notify = useCallback((msg: string) => {
    setToast(msg)
    window.setTimeout(() => setToast(''), 3000)
  }, [])

  // Lightweight polling (only devices status + alarms — fast over remote DB)
  const refreshLiveStatus = useCallback(async () => {
    if (!user) return
    const [devRes, alarmRes] = await Promise.allSettled([
      hmnApi.getDevicesStatus(),
      canViewAlerts ? hmnApi.getActiveAlarms() : Promise.resolve([] as AlarmItem[])
    ])
    if (devRes.status === 'fulfilled') setDeviceSummary(devRes.value)
    if (alarmRes.status === 'fulfilled') setAlarms(alarmRes.value)
  }, [user, canViewAlerts])

  // Initial / manual full sync (floorplan + temp history + initial AI digest)
  const refreshCoreData = useCallback(async () => {
    if (!user) return
    setLoading(true)
    try {
      const [devRes, fpRes, alarmRes] = await Promise.allSettled([
        hmnApi.getDevicesStatus(),
        hmnApi.getFloorplan(),
        canViewAlerts ? hmnApi.getActiveAlarms() : Promise.resolve([] as AlarmItem[])
      ])
      if (devRes.status === 'fulfilled') {
        setDeviceSummary(devRes.value)
        const targetDev = devRes.value.devices.find((d) => d.online) || devRes.value.devices[0]
        if (targetDev) {
          hmnApi.getDeviceTempHistory(targetDev.deviceId).then((pts) => {
            if (pts.length > 0) setTempHistory(pts)
          }).catch(() => {})
        }
      }
      if (fpRes.status === 'fulfilled') setRooms(flattenRooms(fpRes.value))
      if (alarmRes.status === 'fulfilled') setAlarms(alarmRes.value)
      if (canViewAi) {
        hmnApi.getAiInsights().then(setAiInsights).catch(() => {})
      }
    } finally {
      setLoading(false)
    }
  }, [user, canViewAlerts, canViewAi])

  const refreshPageData = useCallback(async () => {
    if (!user) return
    if (page === 'AI Insights' && canViewAi) {
      hmnApi.getAiInsights().then(setAiInsights).catch(() => {})
    } else if (page === 'Users' && isAdmin) {
      hmnApi.getAdminUsers().then(setUsers).catch(() => {})
    } else if (page === 'Schedules' && canViewSchedules) {
      hmnApi.getSchedules().then(setSchedules).catch(() => {})
    } else if (page === 'PIN & Access' && canViewPinAccess) {
      const reqs: [Promise<PinItem[]>, Promise<PinAccessLogItem[]>] = [
        isAdmin ? hmnApi.getPins() : Promise.resolve([]),
        hmnApi.getPinLogs()
      ]
      Promise.allSettled(reqs).then(([p, l]) => {
        if (p.status === 'fulfilled') setPins(p.value)
        if (l.status === 'fulfilled') setPinLogs(l.value)
      })
    } else if (page === 'Reports') {
      Promise.allSettled([
        canViewPowerReport ? hmnApi.getPowerReport() : Promise.resolve([] as PowerReportItem[]),
        hmnApi.getAttendance(),
        canViewAuditReport ? hmnApi.getControlAuditLogs() : Promise.resolve([] as ControlAuditLogItem[])
      ]).then(([p, a, c]) => {
        if (p.status === 'fulfilled') setPowerReport(p.value)
        if (a.status === 'fulfilled') setAttendance(a.value)
        if (c.status === 'fulfilled') setControlLogs(c.value)
      })
    } else if (page === 'Bookings & Desks') {
      Promise.allSettled([hmnApi.getBookings(), hmnApi.getHotDesks()]).then(([b, h]) => {
        if (b.status === 'fulfilled') setBookings(b.value)
        if (h.status === 'fulfilled') setHotDesks(h.value)
      })
    }
  }, [user, page, isAdmin, canViewAi, canViewSchedules, canViewPinAccess, canViewPowerReport, canViewAuditReport])

  useEffect(() => {
    if (!getStoredToken()) {
      setAuthChecking(false)
      return
    }
    hmnApi.getCurrentUser()
      .then((u) => setUser(u))
      .catch(() => clearTokens())
      .finally(() => setAuthChecking(false))
  }, [])

  useEffect(() => {
    if (!user) return
    setReportTab(canViewPowerReport ? 'power' : 'attendance')
    void refreshCoreData()
    const timer = window.setInterval(() => void refreshLiveStatus(), 30000)
    return () => window.clearInterval(timer)
  }, [user, canViewPowerReport, refreshCoreData, refreshLiveStatus])

  useEffect(() => {
    void refreshPageData()
  }, [refreshPageData])

  const filteredDevices = useMemo(() => {
    const q = query.trim().toLowerCase()
    if (!q) return deviceSummary.devices
    return deviceSummary.devices.filter((d) =>
      `${d.name} ${d.label || ''} ${d.deviceId} ${d.status}`.toLowerCase().includes(q)
    )
  }, [deviceSummary.devices, query])

  const controllableRooms = useMemo(() => {
    if (role === 'IT_ADMIN') return rooms
    if (role === 'DIRECTOR') {
      return rooms.filter((r) => /Director|Meeting|Private|Reception/i.test(r.name))
    }
    if (role === 'HR_RECEPTION') {
      return rooms.filter((r) => !/Server|Director/i.test(r.name))
    }
    return []
  }, [rooms, role])

  const nav = useMemo(() => {
    const workspaceItems: Array<readonly [string, typeof LayoutDashboard]> = [
      ['Overview', LayoutDashboard],
      ...(canViewAi ? [['AI Insights', Sparkles] as const] : []),
      ['Rooms', Building2],
      ...(canViewDevices ? [['Devices', Command] as const] : []),
      ...(canControlAny ? [['Control', SlidersHorizontal] as const] : []),
      ['Bookings & Desks', Calendar]
    ]
    const managementItems: Array<readonly [string, typeof LayoutDashboard]> = [
      ...(canViewAlerts ? [['Alerts', AlertTriangle] as const] : []),
      ...(canViewSchedules ? [['Schedules', Clock3] as const] : []),
      ...(canViewPinAccess ? [['PIN & Access', KeyRound] as const] : []),
      ...(isAdmin ? [['Users', Users] as const] : []),
      ['Reports', FileBarChart]
    ]
    return [
      { group: 'WORKSPACE', items: workspaceItems },
      { group: 'MANAGEMENT', items: managementItems }
    ]
  }, [isAdmin, canViewAi, canViewDevices, canControlAny, canViewAlerts, canViewSchedules, canViewPinAccess])

  const handleLogout = () => {
    clearTokens()
    setUser(null)
    setPage('Overview')
    setUsers([])
    setPins([])
    setPinLogs([])
    setSchedules([])
    setPowerReport([])
    setAttendance([])
    setControlLogs([])
    setAiInsights(null)
    setAlarms([])
  }

  const handleRoomControl = async (roomId: string, method: string, params: Record<string, unknown>, label: string) => {
    try {
      await hmnApi.controlRoom(roomId, method, params)
      notify(`Đã gửi lệnh ${label}`)
      void refreshCoreData()
    } catch (err: unknown) {
      const msg = (err as { response?: { data?: { message?: string } } })?.response?.data?.message || 'Không đủ quyền hoặc thiết bị đang Offline'
      notify(msg)
    }
  }

  const handleCreateUser = async (e: React.FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    const fd = new FormData(e.currentTarget)
    try {
      await hmnApi.createAdminUser({
        email: String(fd.get('email')),
        password: String(fd.get('password')),
        firstName: String(fd.get('firstName')),
        lastName: String(fd.get('lastName')),
        role: String(fd.get('role'))
      })
      setCreateUserModal(false)
      notify('Tạo tài khoản thành công')
      void refreshPageData()
    } catch (err: unknown) {
      const msg = (err as { response?: { data?: { message?: string } } })?.response?.data?.message || 'Lỗi tạo tài khoản'
      notify(msg)
    }
  }

  const handleCreatePin = async (e: React.FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    const fd = new FormData(e.currentTarget)
    const roomVal = String(fd.get('roomId') || '').trim()
    try {
      if (createPinModal === 'permanent') {
        await hmnApi.createPermanentPin({
          pin: String(fd.get('pin')),
          label: String(fd.get('label')),
          accessLevel: Number(fd.get('accessLevel') || 1),
          roomId: roomVal || null
        })
      } else {
        const hours = Number(fd.get('expiresHours') || 4)
        const expiresAt = new Date(Date.now() + hours * 3600 * 1000).toISOString()
        await hmnApi.createGuestPin({
          pin: String(fd.get('pin')),
          label: String(fd.get('label')),
          roomId: roomVal || null,
          expiresAt,
          maxUses: Number(fd.get('maxUses') || 3)
        })
      }
      setCreatePinModal(null)
      notify('Đã cấp mã PIN thành công')
      void refreshPageData()
    } catch (err: unknown) {
      const msg = (err as { response?: { data?: { message?: string } } })?.response?.data?.message || 'Lỗi tạo mã PIN (PIN cần 4–10 chữ số)'
      notify(msg)
    }
  }

  const handleCreateSchedule = async (e: React.FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    const fd = new FormData(e.currentTarget)
    const method = String(fd.get('commandMethod'))
    const state = String(fd.get('state')) === 'true'
    try {
      await hmnApi.createSchedule({
        name: String(fd.get('name')),
        targetZoneType: String(fd.get('targetZoneType')),
        cronHhmm: String(fd.get('cronHhmm')),
        commandMethod: method,
        commandParams: method === 'setDoorLock' ? { locked: state } : { state },
        enabled: true
      })
      setCreateScheduleModal(false)
      notify('Đã tạo lịch tự động mới')
      void refreshPageData()
    } catch (err: unknown) {
      const msg = (err as { response?: { data?: { message?: string } } })?.response?.data?.message || 'Lỗi tạo lịch tự động'
      notify(msg)
    }
  }

  const handleCreateBooking = async (e: React.FormEvent<HTMLFormElement>) => {
    e.preventDefault()
    const fd = new FormData(e.currentTarget)
    const startRaw = String(fd.get('startTime'))
    const endRaw = String(fd.get('endTime'))
    try {
      await hmnApi.createBooking({
        roomId: String(fd.get('roomId')),
        title: String(fd.get('title')),
        startTime: new Date(startRaw).toISOString(),
        endTime: new Date(endRaw).toISOString()
      })
      setCreateBookingModal(false)
      notify('Đặt phòng họp thành công')
      void refreshPageData()
    } catch (err: unknown) {
      const msg = (err as { response?: { data?: { message?: string } } })?.response?.data?.message || 'Trùng lịch hoặc dữ liệu không hợp lệ'
      notify(msg)
    }
  }

  const handleApplyAiSchedule = async () => {
    if (!aiInsights?.energyForecast) return
    const ef = aiInsights.energyForecast
    try {
      await hmnApi.createSchedule({
        name: ef.recommendedScheduleName,
        targetZoneType: ef.recommendedZoneType,
        cronHhmm: ef.recommendedCronHhmm,
        commandMethod: 'setLight',
        commandParams: { state: false },
        enabled: true
      })
      notify(`Đã áp dụng lịch "${ef.recommendedScheduleName}" (${ef.recommendedCronHhmm})`)
    } catch {
      notify('Cần quyền IT_ADMIN hoặc HR_RECEPTION để áp dụng lịch tự động')
    }
  }

  if (authChecking) {
    return <div className="login-shell" style={{ alignItems: 'center', justifyContent: 'center' }}><p>Đang kiểm tra phiên đăng nhập...</p></div>
  }

  if (!user) {
    return <LoginPage dark={dark} onToggleTheme={() => setDark((v) => !v)} onSuccess={(u) => setUser(u)} />
  }

  const initials = ((user.firstName?.[0] || user.email[0]) + (user.lastName?.[0] || user.email[1] || '')).toUpperCase()
  const displayName = [user.firstName, user.lastName].filter(Boolean).join(' ') || user.email

  return (
    <div className={`app ${dark ? 'dark' : ''}`}>
      <aside className={`sidebar ${collapsed ? 'collapsed' : ''}`}>
        <div className="brand">
          <span className="brand-mark"><Building2 size={19} /></span>
          {!collapsed && <span>HMN<span className="brand-light"> / Office</span></span>}
        </div>
        <div className="workspace">
          <span className="workspace-icon">H</span>
          {!collapsed && (
            <>
              <span className="workspace-text"><b>HMN Smart Office</b><small>{userRole}</small></span>
              <ChevronDown size={14} />
            </>
          )}
        </div>
        <nav>
          {nav.map((g) => (
            <div className="nav-group" key={g.group}>
              <div className="nav-label">{!collapsed && t(g.group)}</div>
              {g.items.map(([n, Icon]) => (
                <button
                  title={t(n)}
                  className={`nav-item ${page === n ? 'active' : ''}`}
                  key={n}
                  onClick={() => setPage(n)}
                >
                  <Icon size={17} />
                  {!collapsed && <span>{t(n)}</span>}
                  {!collapsed && n === 'Alerts' && alarms.length > 0 && <i className="nav-count">{alarms.length}</i>}
                </button>
              ))}
            </div>
          ))}
        </nav>
        <div className="sidebar-bottom">
          <button className="nav-item" onClick={handleLogout} title="Đăng xuất">
            <LogOut size={17} />
            {!collapsed && <span>Đăng xuất</span>}
          </button>
          <div className="profile">
            <div className="avatar">{initials}</div>
            {!collapsed && (
              <span>
                <b>{displayName}</b>
                <small>{userRole}</small>
              </span>
            )}
          </div>
        </div>
        <button className="collapse" onClick={() => setCollapsed(!collapsed)}>
          {collapsed ? <ChevronRight size={16} /> : <ChevronLeft size={16} />}
        </button>
      </aside>

      <main className="main">
        <header className="topbar">
          <div className="crumb">
            <button className="mobile-menu" onClick={() => setCollapsed(!collapsed)}><Menu size={18} /></button>
            <span>HMN Smart Office</span>
            <span className="slash">/</span>
            <b>{t(page)}</b>
          </div>
          <div className="top-actions">
            <span className="connected"><span className="pulse" /> Live Backend</span>
            <button className="icon-btn" onClick={() => { void refreshCoreData(); void refreshPageData(); notify('Đã đồng bộ dữ liệu') }} title="Làm mới">
              <RefreshCw size={16} className={loading ? 'animate-spin' : ''} />
            </button>
            <button className="icon-btn" onClick={() => setPage('Alerts')} title={t('Notifications')}>
              <Bell size={17} />
              {alarms.length > 0 && <i className="dot" />}
            </button>
            <div className="language-picker">
              <button className="icon-btn language-trigger" onClick={() => setLanguageOpen(!languageOpen)}>
                <Globe size={16} /><span>{i18n.language.toUpperCase()}</span><ChevronDown size={11} />
              </button>
              {languageOpen && (
                <div className="language-menu" role="menu">
                  <button role="menuitem" className={i18n.language === 'vi' ? 'selected' : ''} onClick={() => { void i18n.changeLanguage('vi'); setLanguageOpen(false) }}>Tiếng Việt {i18n.language === 'vi' && <Check size={14} />}</button>
                  <button role="menuitem" className={i18n.language === 'en' ? 'selected' : ''} onClick={() => { void i18n.changeLanguage('en'); setLanguageOpen(false) }}>English {i18n.language === 'en' && <Check size={14} />}</button>
                </div>
              )}
            </div>
            <button className="icon-btn" onClick={() => setDark(!dark)} title={t('Toggle theme')}>
              {dark ? <Sun size={17} /> : <Moon size={17} />}
            </button>
          </div>
        </header>

        <div className="content">
          <div className="page-heading">
            <div>
              <div className="eyebrow">HMN SMART OFFICE <span className="heading-dot">·</span> {roleInfo.label} <span className="heading-dot">·</span> {user.email}</div>
              <h1>{page === 'Overview' ? `Xin chào, ${displayName}` : t(page)}</h1>
              <p>{page === 'Overview' ? `Phạm vi quyền: ${roleInfo.scope}` : `Quản lý ${t(page)} đồng bộ trực tiếp với máy chủ.`}</p>
            </div>
            <div className="heading-actions">
              {isAdmin && (
                <button
                  className="secondary"
                  style={{ color: '#dc2626', borderColor: '#fca5a5' }}
                  onClick={async () => {
                    try {
                      const res = await hmnApi.emergencyUnlockAll()
                      notify(`Đã mở khóa khẩn cấp ${res.unlockedRooms} phòng!`)
                    } catch {
                      notify('Không thể thực hiện mở khóa khẩn cấp')
                    }
                  }}
                >
                  <ShieldAlert size={15} /> Mở khóa khẩn cấp
                </button>
              )}
              {page === 'Users' && isAdmin && (
                <button className="primary" onClick={() => setCreateUserModal(true)}><Plus size={15} /> Tạo tài khoản</button>
              )}
              {page === 'Schedules' && canManageOps && (
                <button className="primary" onClick={() => setCreateScheduleModal(true)}><Plus size={15} /> Tạo lịch tự động</button>
              )}
              {page === 'PIN & Access' && canCreateGuestPin && (
                <>
                  <button className="secondary" onClick={() => setCreatePinModal('guest')}><Plus size={15} /> PIN khách</button>
                  {canCreatePermanentPin && (
                    <button className="primary" onClick={() => setCreatePinModal('permanent')}><Plus size={15} /> PIN nhân viên</button>
                  )}
                </>
              )}
              {page === 'Bookings & Desks' && (
                <button className="primary" onClick={() => setCreateBookingModal(true)}><Plus size={15} /> Đặt phòng họp</button>
              )}
              {page === 'Reports' && canViewPowerReport && (
                <button className="primary" onClick={() => void hmnApi.downloadPowerCsv()}><Download size={15} /> Tải CSV</button>
              )}
            </div>
          </div>

          {page === 'Overview' && (
            <>
              <section className="metrics">
                <article className="metric">
                  <div className="metric-top"><span>Thiết bị Online</span><span className="metric-icon mint"><Wifi size={16} /></span></div>
                  <div className="metric-value">{deviceSummary.online}<span className="unit">/ {deviceSummary.total}</span></div>
                  <div className="metric-foot"><span className="trend">{deviceSummary.total ? Math.round((deviceSummary.online / deviceSummary.total) * 100) : 0}%</span> đang kết nối MQTT</div>
                </article>
                <article className="metric">
                  <div className="metric-top"><span>Phòng & Khu vực</span><span className="metric-icon blue"><Building2 size={16} /></span></div>
                  <div className="metric-value">{rooms.length}</div>
                  <div className="metric-foot"><span className="neutral">Floor 1</span> · HMN Smart Office</div>
                </article>
                <article className="metric">
                  <div className="metric-top"><span>Cảnh báo đang mở</span><span className="metric-icon amber"><AlertTriangle size={16} /></span></div>
                  <div className="metric-value">{alarms.length}</div>
                  <div className="metric-foot"><span className={alarms.length > 0 ? 'urgent' : 'trend'}>{alarms.length > 0 ? 'Cần xử lý ngay' : 'Ổn định'}</span></div>
                </article>
                <article className="metric">
                  <div className="metric-top"><span>Vai trò hiện tại</span><span className="metric-icon violet"><ShieldCheck size={16} /></span></div>
                  <div className="metric-value" style={{ fontSize: 20 }}>{userRole}</div>
                  <div className="metric-foot"><span>{user.authority}</span></div>
                </article>
              </section>

              <section className="dashboard-grid">
                <article className="panel chart-panel">
                  <div className="panel-head">
                    <div>
                      <span className="eyebrow">ENVIRONMENT · {tempHistory.length > 0 ? 'LIVE ESP32 TELEMETRY' : 'DỮ LIỆU MẪU'}</span>
                      <h2>Nhiệt độ văn phòng theo thời gian</h2>
                    </div>
                  </div>
                  <div className="chart-wrap">
                    <ResponsiveContainer width="100%" height="100%">
                      <AreaChart data={tempHistory.length > 0 ? tempHistory : chartSample} margin={{ top: 8, right: 8, left: -22, bottom: 0 }}>
                        <defs>
                          <linearGradient id="tempFill" x1="0" y1="0" x2="0" y2="1">
                            <stop offset="0%" stopColor="#0f766e" stopOpacity={0.2} />
                            <stop offset="100%" stopColor="#0f766e" stopOpacity={0} />
                          </linearGradient>
                        </defs>
                        <CartesianGrid vertical={false} stroke="var(--grid)" strokeDasharray="3 5" />
                        <XAxis dataKey="t" axisLine={false} tickLine={false} tick={{ fill: 'var(--muted)', fontSize: 11 }} />
                        <YAxis domain={['auto', 'auto']} axisLine={false} tickLine={false} tick={{ fill: 'var(--muted)', fontSize: 11 }} tickFormatter={(v) => `${v}°`} />
                        <Tooltip />
                        <Area type="monotone" dataKey="v" stroke="#0f766e" strokeWidth={2.5} fill="url(#tempFill)" name="°C" />
                      </AreaChart>
                    </ResponsiveContainer>
                  </div>
                </article>

                <article className="panel alerts-panel">
                  <div className="panel-head">
                    <div>
                      <span className="eyebrow">ALERTS</span>
                      <h2>Cảnh báo mới nhất <span className="count-badge">{alarms.length}</span></h2>
                    </div>
                  </div>
                  <div className="alert-list">
                    {alarms.length === 0 ? (
                      <p className="muted" style={{ padding: '16px 0' }}>Không có cảnh báo đang hoạt động.</p>
                    ) : (
                      alarms.slice(0, 5).map((a) => (
                        <div className="alert-row" key={a.id.id}>
                          <span className="alert-icon critical"><AlertTriangle size={15} /></span>
                          <span className="alert-copy"><b>{a.type}</b><small>{a.originatorName || 'ESP32'} · {a.severity}</small></span>
                          <span className="alert-time">{new Date(a.createdTime).toLocaleTimeString()}</span>
                        </div>
                      ))
                    )}
                  </div>
                  <button className="all-alerts" onClick={() => setPage('Alerts')}>Xem tất cả cảnh báo <ChevronRight size={14} /></button>
                </article>
              </section>

              {aiInsights && (
                <section className="panel" style={{ marginTop: 18, padding: 18 }}>
                  <div className="panel-head" style={{ marginBottom: 10 }}>
                    <div>
                      <span className="eyebrow">AI AUTO-DIGEST</span>
                      <h2 style={{ display: 'flex', alignItems: 'center', gap: 8 }}><Sparkles size={18} color="#0f766e" /> Tóm tắt thông minh hôm nay</h2>
                    </div>
                    <button className="secondary" onClick={() => setPage('AI Insights')}>Mở AI Insights <ChevronRight size={14} /></button>
                  </div>
                  <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
                    {aiInsights.executiveDigest.slice(0, 3).map((line, idx) => (
                      <div key={idx} style={{ fontSize: 13.5, display: 'flex', alignItems: 'center', gap: 8 }}>
                        <span className="good-dot" />
                        <span>{line}</span>
                      </div>
                    ))}
                  </div>
                </section>
              )}
            </>
          )}

          {page === 'AI Insights' && (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
              <section className="panel page-panel">
                <div className="panel-head">
                  <div>
                    <span className="eyebrow">EXECUTIVE AUTO-DIGEST</span>
                    <h2 style={{ display: 'flex', alignItems: 'center', gap: 8 }}><Sparkles size={18} color="#0f766e" /> Phân tích vận hành tự động</h2>
                  </div>
                  {aiInsights && <span className="muted" style={{ fontSize: 12 }}>Cập nhật: {new Date(aiInsights.generatedAt).toLocaleTimeString()}</span>}
                </div>
                <div style={{ display: 'flex', flexDirection: 'column', gap: 8, marginTop: 10 }}>
                  {!aiInsights ? <p className="muted">Đang tổng hợp dữ liệu AI từ Backend...</p> : aiInsights.executiveDigest.map((item, i) => (
                    <div key={i} className="control-row" style={{ padding: '10px 14px' }}>
                      <span className="metric-icon mint"><Sparkles size={15} /></span>
                      <span style={{ flex: 1 }}>{item}</span>
                    </div>
                  ))}
                </div>
              </section>

              {aiInsights?.energyForecast && (
                <section className="panel page-panel">
                  <div className="panel-head">
                    <div>
                      <span className="eyebrow">ENERGY WASTE &amp; FORECAST</span>
                      <h2 style={{ display: 'flex', alignItems: 'center', gap: 8 }}><Zap size={18} color="#d97706" /> Dự báo điện năng &amp; Khuyến nghị tiết kiệm</h2>
                    </div>
                    {canManageOps && (
                      <button className="primary" onClick={() => void handleApplyAiSchedule()}>
                        <Sparkles size={14} /> Áp dụng lịch tiết kiệm ({aiInsights.energyForecast.recommendedCronHhmm})
                      </button>
                    )}
                  </div>
                  <div className="metrics" style={{ marginTop: 12 }}>
                    <article className="metric">
                      <div className="metric-top"><span>7 ngày qua</span><span className="metric-icon mint"><Zap size={15} /></span></div>
                      <div className="metric-value">{aiInsights.energyForecast.estimated7DayKwh.toFixed(1)}<span className="unit">kWh</span></div>
                    </article>
                    <article className="metric">
                      <div className="metric-top"><span>Dự báo tháng này</span><span className="metric-icon blue"><Activity size={15} /></span></div>
                      <div className="metric-value">{aiInsights.energyForecast.projectedMonthlyKwh.toFixed(1)}<span className="unit">kWh</span></div>
                    </article>
                    <article className="metric">
                      <div className="metric-top"><span>Chi phí dự kiến</span><span className="metric-icon amber"><FileBarChart size={15} /></span></div>
                      <div className="metric-value" style={{ fontSize: 20 }}>{aiInsights.energyForecast.projectedMonthlyCostVnd.toLocaleString('vi-VN')}<span className="unit">₫</span></div>
                    </article>
                    <article className="metric">
                      <div className="metric-top"><span>Đề xuất lịch tắt</span><span className="metric-icon violet"><Clock3 size={15} /></span></div>
                      <div className="metric-value" style={{ fontSize: 20 }}>{aiInsights.energyForecast.recommendedCronHhmm}</div>
                      <div className="metric-foot"><span>{aiInsights.energyForecast.recommendedZoneType}</span></div>
                    </article>
                  </div>
                  <p className="muted" style={{ marginTop: 12, fontSize: 13.5 }}>{aiInsights.energyForecast.wasteFinding}</p>
                </section>
              )}

              <section className="panel page-panel">
                <div className="panel-head">
                  <div>
                    <span className="eyebrow">EARLY ANOMALY DETECTION</span>
                    <h2>Điểm sức khỏe môi trường 8 phòng (Room Health Score)</h2>
                  </div>
                </div>
                <div className="room-grid room-page" style={{ marginTop: 12 }}>
                  {(aiInsights?.roomHealth || []).map((rh) => (
                    <article className="room-card" key={rh.deviceId}>
                      <div className="room-top">
                        <span className={`severity ${rh.status === 'CRITICAL' ? 'critical' : rh.status === 'WARNING' ? 'major' : 'normal'}`}>{rh.status}</span>
                        <b>{rh.healthScore}/100</b>
                      </div>
                      <div className="room-name">{rh.deviceName}</div>
                      <div className="room-floor">{rh.roomLabel}</div>
                      <div className="room-stats">
                        <span><Thermometer size={14} /><b>{rh.latestTemp != null ? `${rh.latestTemp}°C` : '—'}</b></span>
                        <span><Activity size={14} /><b>Gas: {rh.latestGas != null ? rh.latestGas : '—'}</b></span>
                      </div>
                      <p className="muted" style={{ fontSize: 12, marginTop: 8 }}>{rh.anomalyMessage}</p>
                    </article>
                  ))}
                </div>
              </section>

              <section className="panel page-panel">
                <div className="panel-head">
                  <div>
                    <span className="eyebrow">PREDICTIVE MAINTENANCE (RUL)</span>
                    <h2 style={{ display: 'flex', alignItems: 'center', gap: 8 }}><Wrench size={18} color="#0f766e" /> Dự đoán bảo trì thiết bị</h2>
                  </div>
                </div>
                <div className="table-scroll" style={{ marginTop: 10 }}>
                  <table>
                    <thead>
                      <tr><th>THIẾT BỊ</th><th>GIỜ CHẠY</th><th>RỦI RO</th><th>CÒN LẠI</th><th>ƯU TIÊN</th><th>KHUYẾN NGHỊ</th></tr>
                    </thead>
                    <tbody>
                      {(aiInsights?.maintenanceRisks || []).map((m) => (
                        <tr key={m.deviceId}>
                          <td><b>{m.deviceName}</b></td>
                          <td>{m.runtimeHours.toFixed(1)}h</td>
                          <td><b>{m.riskPct}%</b></td>
                          <td>~{m.remainingDays} ngày</td>
                          <td><span className={`severity ${m.priority === 'HIGH' ? 'critical' : m.priority === 'MEDIUM' ? 'major' : 'normal'}`}>{m.priority}</span></td>
                          <td>{m.recommendation}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </section>

              <section className="panel page-panel">
                <div className="panel-head">
                  <div>
                    <span className="eyebrow">ACCESS SECURITY ANOMALIES</span>
                    <h2 style={{ display: 'flex', alignItems: 'center', gap: 8 }}><Shield size={18} color="#dc2626" /> Phát hiện bất thường ra/vào Keypad</h2>
                  </div>
                </div>
                <div className="automation-list" style={{ marginTop: 10 }}>
                  {(!aiInsights?.securityAnomalies || aiInsights.securityAnomalies.length === 0) ? (
                    <p className="muted">Không phát hiện bất thường truy cập cửa trong 24 giờ qua.</p>
                  ) : aiInsights.securityAnomalies.map((sa, idx) => (
                    <div className="control-row" key={idx}>
                      <span className={`severity ${sa.severity === 'HIGH' ? 'critical' : 'major'}`}>{sa.severity}</span>
                      <span style={{ flex: 1 }}><b>{sa.label}</b><small>{sa.reason} · {new Date(sa.detectedAt).toLocaleString()}</small></span>
                      {isAdmin && sa.pinId && (
                        <button className="secondary" onClick={async () => { await hmnApi.revokePin(sa.pinId!, false); notify('Đã thu hồi PIN nghi ngờ'); void refreshPageData() }}>Thu hồi PIN</button>
                      )}
                    </div>
                  ))}
                </div>
              </section>
            </div>
          )}

          {page === 'Rooms' && (
            <section className="panel page-panel">
              <div className="room-grid room-page">
                {rooms.map((r) => (
                  <article className="room-card" key={r.id}>
                    <div className="room-top">
                      <span className="room-symbol mint"><Building2 size={16} /></span>
                      <span className="room-health"><i /> {r.attributes?.critical_zone_247 ? '24/7 Critical' : 'Normal'}</span>
                    </div>
                    <div className="room-name">{r.name}</div>
                    <div className="room-floor">{r.label || 'HMN Smart Office'}</div>
                    <div className="room-stats">
                      <span><Thermometer size={14} /><b>{String(r.attributes?.temp_threshold ?? 30)}°C max</b></span>
                      <span><Command size={14} /><b>{r.children?.length || 0} thiết bị</b></span>
                    </div>
                  </article>
                ))}
              </div>
            </section>
          )}

          {page === 'Devices' && (
            <section className="panel page-panel">
              <div className="device-kpis">
                <span><b>{deviceSummary.total}</b> Tổng thiết bị</span>
                <span><i className="good-dot" /><b>{deviceSummary.online}</b> Online</span>
                <span><i className="bad-dot" /><b>{deviceSummary.offline}</b> Offline</span>
              </div>
              <div className="table-tools">
                <label className="search">
                  <Search size={15} />
                  <input placeholder="Tìm thiết bị theo tên hoặc trạng thái..." value={query} onChange={(e) => setQuery(e.target.value)} />
                </label>
              </div>
              <div className="table-scroll">
                <table>
                  <thead>
                    <tr><th>THIẾT BỊ</th><th>PHÒNG / NHÃN</th><th>TRẠNG THÁI</th><th>HOẠT ĐỘNG GẦN NHẤT</th></tr>
                  </thead>
                  <tbody>
                    {filteredDevices.map((d) => (
                      <tr key={d.deviceId}>
                        <td><span className="device-name"><span className="device-glyph"><Activity size={15} /></span><span><b>{d.name}</b><small>{d.deviceId.slice(0, 8)}</small></span></span></td>
                        <td>{d.label || '—'}</td>
                        <td><span className={`status ${d.online ? 'online' : 'offline'}`}><i />{d.status}</span></td>
                        <td>{d.secondsSinceLastSeen != null ? `${d.secondsSinceLastSeen}s trước` : 'Chưa có dữ liệu'}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </section>
          )}

          {page === 'Control' && canControlAny && (
            <section className="panel page-panel">
              <p className="muted" style={{ marginBottom: 14, fontSize: 13 }}>
                Vai trò <b>{roleInfo.label}</b> được phép điều khiển <b>{controllableRooms.length}/{rooms.length}</b> phòng.
              </p>
              <div className="control-list">
                {controllableRooms.map((r) => (
                  <div className="control-row" key={r.id} style={{ flexWrap: 'wrap', gap: 10 }}>
                    <span className="room-symbol mint"><SlidersHorizontal size={17} /></span>
                    <span style={{ flex: 1, minWidth: 160 }}><b>{r.name}</b><small>{r.label || 'Room Node'}</small></span>
                    <button className="secondary" onClick={() => void handleRoomControl(r.id, 'setLight', { state: true, brightness: 85 }, `Bật đèn ${r.name}`)}><Lightbulb size={14} /> Bật đèn</button>
                    <button className="secondary" onClick={() => void handleRoomControl(r.id, 'setLight', { state: false }, `Tắt đèn ${r.name}`)}>Tắt đèn</button>
                    <button className="secondary" onClick={() => void handleRoomControl(r.id, 'setFan', { state: true }, `Bật quạt ${r.name}`)}><Fan size={14} /> Quạt ON</button>
                    <button className="secondary" onClick={() => void handleRoomControl(r.id, 'unlockDoor', { unlockSec: 5 }, `Mở cửa ${r.name}`)}><LockKeyhole size={14} /> Mở cửa 5s</button>
                    <button className="secondary" onClick={() => void handleRoomControl(r.id, 'setScene', { scene: 'PRESENTATION' }, `Scene Thuyết trình ${r.name}`)}><Wind size={14} /> Thuyết trình</button>
                    <button className="secondary" onClick={() => void handleRoomControl(r.id, 'setScene', { scene: 'PRIVACY' }, `Chế độ Riêng tư ${r.name}`)}><Lock size={14} /> Riêng tư</button>
                    <button className="secondary" onClick={async () => { try { await hmnApi.setManualOverride(r.id, true, 60); notify(`Đã bật Manual Override 1h cho ${r.name}`) } catch { notify('Không đủ quyền bật Override') } }}><Clock3 size={14} /> Override 1h</button>
                  </div>
                ))}
              </div>
            </section>
          )}

          {page === 'Alerts' && canViewAlerts && (
            <section className="panel page-panel">
              <div className="alert-page-list">
                {alarms.length === 0 ? <p className="muted">Không có cảnh báo nào đang mở.</p> : alarms.map((a) => (
                  <article className="alert-page-row" key={a.id.id}>
                    <span className={`severity ${a.severity.toLowerCase()}`}>{a.severity}</span>
                    <span><b>{a.type}</b><small>{a.originatorName || 'ESP32'} · {a.status}</small></span>
                    <span className="muted">{new Date(a.createdTime).toLocaleString()}</span>
                    {canAckAlerts && (
                      <button className="secondary" onClick={async () => { await hmnApi.acknowledgeAlarm(a.id.id); notify('Đã xác nhận cảnh báo'); void refreshLiveStatus() }}>Xác nhận</button>
                    )}
                  </article>
                ))}
              </div>
            </section>
          )}

          {page === 'Schedules' && canViewSchedules && (
            <section className="panel page-panel">
              <div className="automation-list">
                {schedules.length === 0 ? <p className="muted">Chưa có lịch tự động nào.</p> : schedules.map((s) => (
                  <div className="control-row" key={s.id}>
                    <span className="metric-icon amber"><Clock3 size={16} /></span>
                    <span><b>{s.name} ({s.cronHhmm})</b><small>Khu vực: {s.targetZoneType} · Lệnh: {s.commandMethod}</small></span>
                    <span className={`status ${s.enabled ? 'online' : 'offline'}`}><i />{s.enabled ? 'Bật' : 'Tắt'}</span>
                    {canManageOps && <button className="secondary" onClick={async () => { await hmnApi.deleteSchedule(s.id); notify('Đã xóa lịch'); void refreshPageData() }}>Xóa</button>}
                  </div>
                ))}
              </div>
            </section>
          )}

          {page === 'PIN & Access' && canViewPinAccess && (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
              {isAdmin && (
                <section className="panel page-panel">
                  <h3 style={{ marginBottom: 12 }}>Danh sách mã PIN ({pins.length})</h3>
                  <div className="automation-list">
                    {pins.length === 0 ? <p className="muted">Chưa có mã PIN nào được cấp.</p> : pins.map((p) => (
                      <div className="control-row" key={p.id}>
                        <span className="metric-icon mint"><KeyRound size={16} /></span>
                        <span><b>{p.label} (****{p.pinLast2})</b><small>{p.pinType} · Cấp {p.accessLevel} · Đã dùng {p.usedCount}{p.maxUses ? `/${p.maxUses}` : ''}</small></span>
                        <span className={`status ${p.revoked ? 'offline' : 'online'}`}><i />{p.revoked ? 'Thu hồi' : 'Hiệu lực'}</span>
                        {!p.revoked && <button className="secondary" onClick={async () => { await hmnApi.revokePin(p.id, p.pinType === 'GUEST_TEMP'); notify('Đã thu hồi PIN'); void refreshPageData() }}>Thu hồi</button>}
                      </div>
                    ))}
                  </div>
                </section>
              )}

              <section className="panel page-panel">
                <h3 style={{ marginBottom: 12 }}>Nhật ký ra/vào Keypad ({pinLogs.length})</h3>
                <div className="table-scroll">
                  <table>
                    <thead>
                      <tr><th>THỜI GIAN</th><th>KẾT QUẢ</th><th>LÝ DO</th><th>CẤP TRUY CẬP</th><th>PHÒNG</th></tr>
                    </thead>
                    <tbody>
                      {pinLogs.length === 0 ? (
                        <tr><td colSpan={5} className="muted">Chưa có lượt nhập PIN nào.</td></tr>
                      ) : pinLogs.map((l) => (
                        <tr key={l.id}>
                          <td>{new Date(l.attemptedAt).toLocaleString()}</td>
                          <td><span className={`status ${l.granted ? 'online' : 'offline'}`}><i />{l.granted ? 'GRANTED' : 'DENIED'}</span></td>
                          <td>{l.reason}</td>
                          <td>{l.accessLevel != null ? `Level ${l.accessLevel}` : '—'}</td>
                          <td>{l.roomId.slice(0, 8)}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </section>
            </div>
          )}

          {page === 'Users' && isAdmin && (
            <section className="panel page-panel">
              <div className="user-grid">
                {users.map((u) => (
                  <div className="user-row" key={u.id}>
                    <span className="avatar">{(u.email[0] + (u.email[1] || '')).toUpperCase()}</span>
                    <span><b>{[u.firstName, u.lastName].filter(Boolean).join(' ') || u.email}</b><small>{u.email}</small></span>
                    <span className="role-badge">{u.role}</span>
                  </div>
                ))}
              </div>
            </section>
          )}

          {page === 'Reports' && (
            <section className="panel page-panel">
              <div style={{ display: 'flex', gap: 8, marginBottom: 16, flexWrap: 'wrap' }}>
                {canViewPowerReport && (
                  <button className={reportTab === 'power' ? 'primary' : 'secondary'} onClick={() => setReportTab('power')}>Điện năng (7 ngày)</button>
                )}
                <button className={reportTab === 'attendance' ? 'primary' : 'secondary'} onClick={() => setReportTab('attendance')}>Chấm công ({attendance.length})</button>
                {canViewAuditReport && (
                  <button className={reportTab === 'audit' ? 'primary' : 'secondary'} onClick={() => setReportTab('audit')}>Nhật ký điều khiển ({controlLogs.length})</button>
                )}
              </div>

              {reportTab === 'power' && (
                <div className="report-grid">
                  {powerReport.length === 0 ? <p className="muted">Chưa có dữ liệu tiêu thụ điện trong 7 ngày qua.</p> : powerReport.map((r) => (
                    <article className="report-card" key={r.roomId}>
                      <span className="metric-icon mint"><FileBarChart size={17} /></span>
                      <h3>{r.roomName}</h3>
                      <p>{r.estimatedKwh.toFixed(2)} kWh · Đèn {r.lightHours.toFixed(1)}h · Quạt {r.fanHours.toFixed(1)}h</p>
                    </article>
                  ))}
                </div>
              )}

              {reportTab === 'attendance' && (
                <div className="table-scroll">
                  <table>
                    <thead>
                      <tr><th>NHÂN VIÊN / MÃ PIN</th><th>NGÀY</th><th>VÀO ĐẦU TIÊN</th><th>RA CUỐI CÙNG</th><th>SỐ GIỜ LÀM</th><th>LƯỢT QUẸT</th></tr>
                    </thead>
                    <tbody>
                      {attendance.length === 0 ? (
                        <tr><td colSpan={6} className="muted">Chưa có dữ liệu chấm công từ Keypad.</td></tr>
                      ) : attendance.map((a, idx) => (
                        <tr key={`${a.label}-${a.date}-${idx}`}>
                          <td><b>{a.label}</b></td>
                          <td>{a.date}</td>
                          <td>{new Date(a.firstCheckIn).toLocaleTimeString()}</td>
                          <td>{new Date(a.lastCheckOut).toLocaleTimeString()}</td>
                          <td><b>{a.workedHours.toFixed(2)}h</b></td>
                          <td>{a.totalCheckIns}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}

              {reportTab === 'audit' && (
                <div className="table-scroll">
                  <table>
                    <thead>
                      <tr><th>THỜI GIAN</th><th>NGƯỜI THỰC HIỆN</th><th>LOẠI</th><th>LỆNH RPC</th><th>THAM SỐ</th></tr>
                    </thead>
                    <tbody>
                      {controlLogs.length === 0 ? (
                        <tr><td colSpan={5} className="muted">Chưa có nhật ký điều khiển nào.</td></tr>
                      ) : controlLogs.map((c) => (
                        <tr key={c.id}>
                          <td>{new Date(c.createdAt).toLocaleString()}</td>
                          <td><b>{c.actorName}</b></td>
                          <td>{c.actorType}</td>
                          <td><code>{c.commandMethod}</code></td>
                          <td><small>{JSON.stringify(c.commandParams)}</small></td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </section>
          )}

          {page === 'Bookings & Desks' && (
            <section className="panel page-panel" style={{ display: 'flex', flexDirection: 'column', gap: 20 }}>
              <div>
                <h3>Đặt phòng họp ({bookings.length})</h3>
                <div className="automation-list" style={{ marginTop: 10 }}>
                  {bookings.length === 0 ? <p className="muted">Chưa có lịch đặt phòng.</p> : bookings.map((b) => (
                    <div className="control-row" key={b.id}>
                      <span><b>{b.title}</b><small>{b.organizerEmail} · {new Date(b.startTime).toLocaleString()}</small></span>
                      <span className={`status ${b.status === 'CONFIRMED' ? 'online' : 'offline'}`}><i />{b.status}</span>
                      {b.status === 'CONFIRMED' && <button className="secondary" onClick={async () => { await hmnApi.cancelBooking(b.id); notify('Đã hủy lịch họp'); void refreshPageData() }}>Hủy</button>}
                    </div>
                  ))}
                </div>
              </div>
              <div>
                <h3>Hot-Desking (50 chỗ — Khu làm việc chung)</h3>
                <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(110px, 1fr))', gap: 8, marginTop: 10 }}>
                  {hotDesks.map((d) => (
                    <button
                      key={d.seatCode}
                      className={d.occupied ? 'secondary' : 'primary'}
                      style={{ justifyContent: 'center', fontSize: 12 }}
                      onClick={async () => {
                        try {
                          if (d.occupied) {
                            await hmnApi.releaseHotDesk(d.seatCode)
                            notify(`Đã trả chỗ ${d.seatCode}`)
                          } else {
                            await hmnApi.reserveHotDesk(d.seatCode, 4)
                            notify(`Đã giữ chỗ ${d.seatCode} (4 giờ)`)
                          }
                          void refreshPageData()
                        } catch {
                          notify('Không thể thay đổi trạng thái chỗ ngồi này')
                        }
                      }}
                    >
                      {d.seatCode} {d.occupied ? '●' : '○'}
                    </button>
                  ))}
                </div>
              </div>
            </section>
          )}
        </div>
      </main>

      {createUserModal && (
        <div className="modal-backdrop" onMouseDown={(e) => { if (e.target === e.currentTarget) setCreateUserModal(false) }}>
          <form className="modal" onSubmit={handleCreateUser}>
            <button type="button" className="modal-close" onClick={() => setCreateUserModal(false)}><X size={18} /></button>
            <span className="eyebrow">ADMIN USER MANAGEMENT</span>
            <h2>Tạo tài khoản mới</h2>
            <label>Email<input name="email" type="email" required placeholder="user@smartoffice.local" /></label>
            <label>Mật khẩu<input name="password" type="password" required minLength={6} placeholder="Tối thiểu 6 ký tự" /></label>
            <label>Họ<input name="firstName" required placeholder="Nguyễn" /></label>
            <label>Tên<input name="lastName" required placeholder="Văn A" /></label>
            <label>Vai trò
              <select name="role" defaultValue="EMPLOYEE">
                <option value="EMPLOYEE">EMPLOYEE</option>
                <option value="HR_RECEPTION">HR_RECEPTION</option>
                <option value="DIRECTOR">DIRECTOR</option>
                <option value="IT_ADMIN">IT_ADMIN</option>
              </select>
            </label>
            <div className="modal-actions">
              <button type="button" className="secondary" onClick={() => setCreateUserModal(false)}>Hủy</button>
              <button className="primary" type="submit"><Plus size={15} /> Tạo tài khoản</button>
            </div>
          </form>
        </div>
      )}

      {createPinModal && (
        <div className="modal-backdrop" onMouseDown={(e) => { if (e.target === e.currentTarget) setCreatePinModal(null) }}>
          <form className="modal" onSubmit={handleCreatePin}>
            <button type="button" className="modal-close" onClick={() => setCreatePinModal(null)}><X size={18} /></button>
            <span className="eyebrow">SMART DOOR PIN</span>
            <h2>{createPinModal === 'permanent' ? 'Cấp mã PIN nhân viên' : 'Cấp mã PIN khách tạm thời'}</h2>
            <label>Mã PIN (4–10 chữ số)<input name="pin" required pattern="[0-9]{4,10}" placeholder="123456" /></label>
            <label>Nhãn / Tên người dùng<input name="label" required placeholder="Nguyễn Văn A / Khách VIP" /></label>
            <label>Phòng áp dụng (bỏ trống = toàn văn phòng)
              <select name="roomId" defaultValue="">
                <option value="">Tất cả các phòng</option>
                {rooms.map((r) => <option key={r.id} value={r.id}>{r.name}</option>)}
              </select>
            </label>
            {createPinModal === 'permanent' ? (
              <label>Cấp truy cập (1: Chung, 2: Quản lý, 3: Server/Giám đốc)
                <select name="accessLevel" defaultValue="1">
                  <option value="1">Level 1 — Nhân viên</option>
                  <option value="2">Level 2 — Quản lý / Lễ tân</option>
                  <option value="3">Level 3 — IT Admin / Giám đốc</option>
                </select>
              </label>
            ) : (
              <>
                <label>Hiệu lực trong (giờ)<input name="expiresHours" type="number" min={1} max={168} defaultValue={4} required /></label>
                <label>Số lần sử dụng tối đa<input name="maxUses" type="number" min={1} max={50} defaultValue={3} required /></label>
              </>
            )}
            <div className="modal-actions">
              <button type="button" className="secondary" onClick={() => setCreatePinModal(null)}>Hủy</button>
              <button className="primary" type="submit"><Plus size={15} /> Cấp mã PIN</button>
            </div>
          </form>
        </div>
      )}

      {createScheduleModal && (
        <div className="modal-backdrop" onMouseDown={(e) => { if (e.target === e.currentTarget) setCreateScheduleModal(false) }}>
          <form className="modal" onSubmit={handleCreateSchedule}>
            <button type="button" className="modal-close" onClick={() => setCreateScheduleModal(false)}><X size={18} /></button>
            <span className="eyebrow">AUTOMATION SCHEDULE</span>
            <h2>Tạo lịch tự động</h2>
            <label>Tên lịch<input name="name" required placeholder="Tắt đèn cuối ngày" /></label>
            <label>Khu vực áp dụng
              <select name="targetZoneType" defaultValue="STANDARD_OFFICE">
                <option value="STANDARD_OFFICE">STANDARD_OFFICE (Trừ phòng Server 24/7)</option>
                <option value="ALL">ALL (Tất cả các phòng)</option>
                <option value="MEETING">MEETING (Phòng họp)</option>
              </select>
            </label>
            <label>Giờ thực thi (HH:mm)<input name="cronHhmm" type="time" defaultValue="18:00" required /></label>
            <label>Lệnh thiết bị
              <select name="commandMethod" defaultValue="setLight">
                <option value="setLight">Điều khiển Đèn (setLight)</option>
                <option value="setFan">Điều khiển Quạt/AC (setFan)</option>
                <option value="setDoorLock">Khóa/Mở cửa (setDoorLock)</option>
              </select>
            </label>
            <label>Trạng thái
              <select name="state" defaultValue="false">
                <option value="false">Tắt / Mở khóa (false)</option>
                <option value="true">Bật / Khóa cửa (true)</option>
              </select>
            </label>
            <div className="modal-actions">
              <button type="button" className="secondary" onClick={() => setCreateScheduleModal(false)}>Hủy</button>
              <button className="primary" type="submit"><Plus size={15} /> Lưu lịch</button>
            </div>
          </form>
        </div>
      )}

      {createBookingModal && (
        <div className="modal-backdrop" onMouseDown={(e) => { if (e.target === e.currentTarget) setCreateBookingModal(false) }}>
          <form className="modal" onSubmit={handleCreateBooking}>
            <button type="button" className="modal-close" onClick={() => setCreateBookingModal(false)}><X size={18} /></button>
            <span className="eyebrow">SMART ROOM BOOKING</span>
            <h2>Đặt phòng họp</h2>
            <label>Chọn phòng
              <select name="roomId" required defaultValue={rooms[0]?.id || ''}>
                {rooms.map((r) => <option key={r.id} value={r.id}>{r.name} ({r.label || 'Room'})</option>)}
              </select>
            </label>
            <label>Tiêu đề cuộc họp<input name="title" required placeholder="Họp Sprint Planning tuần 12" /></label>
            <label>Bắt đầu<input name="startTime" type="datetime-local" required /></label>
            <label>Kết thúc<input name="endTime" type="datetime-local" required /></label>
            <div className="modal-actions">
              <button type="button" className="secondary" onClick={() => setCreateBookingModal(false)}>Hủy</button>
              <button className="primary" type="submit"><Plus size={15} /> Xác nhận đặt phòng</button>
            </div>
          </form>
        </div>
      )}

      {toast && <div className="toast"><Check size={16} />{toast}</div>}
    </div>
  )
}

function LoginPage({ dark, onToggleTheme, onSuccess }: { dark: boolean; onToggleTheme: () => void; onSuccess: (u: AuthUser) => void }) {
  const { t, i18n } = useTranslation()
  const [passwordVisible, setPasswordVisible] = useState(false)
  const [submitting, setSubmitting] = useState(false)
  const [error, setError] = useState('')

  const submit = async (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    setError('')
    setSubmitting(true)
    const fd = new FormData(event.currentTarget)
    try {
      const user = await hmnApi.login(String(fd.get('email') || '').trim(), String(fd.get('password') || '').trim())
      onSuccess(user)
    } catch (err: unknown) {
      const e = err as { response?: { status?: number; data?: { message?: string } }; message?: string }
      const detail = e?.response?.data?.message || (e?.response?.status ? `HTTP ${e.response.status}` : e?.message)
      setError(`Đăng nhập thất bại${detail ? ` (${detail})` : ''} — kiểm tra lại email/mật khẩu hoặc Backend (:8080).`)
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <main className={`login-shell ${dark ? 'dark' : ''}`}>
      <section className="login-visual">
        <div className="login-brand">
          <span className="login-brand-mark"><Building2 size={21} /><i><Wifi size={10} /></i></span>
          <span><b>HMN Smart Office</b><small>SMART BUILDING PLATFORM</small></span>
        </div>
        <div className="login-visual-copy">
          <span className="login-kicker"><Activity size={14} /> CONNECTED BUILDINGS. BETTER WORKPLACES.</span>
          <h1>Quản lý văn phòng thông minh tập trung.</h1>
          <p>Giám sát 8 phòng, điều khiển thiết bị ESP32 realtime, phân quyền 4 vai trò và bảo mật cửa PIN.</p>
        </div>
        <div className="login-visual-footer"><span>HMN SMART OFFICE</span><span>LIVE BACKEND</span></div>
      </section>
      <section className="login-main">
        <div className="login-top-controls">
          <button type="button" className="login-locale" onClick={() => void i18n.changeLanguage(i18n.language === 'vi' ? 'en' : 'vi')}>
            {i18n.language === 'vi' ? 'VI' : 'EN'}<ChevronDown size={13} />
          </button>
          <button type="button" className="login-theme" onClick={onToggleTheme}>{dark ? <Sun size={17} /> : <Moon size={17} />}</button>
        </div>
        <div className="login-panel">
          <span className="login-welcome">Chào mừng trở lại</span>
          <h2>Đăng nhập HMN Smart Office</h2>
          <p className="login-intro">Nhập tài khoản của bạn (VD: tenant@thingsboard.org / tenant).</p>
          <form className="login-fields" onSubmit={submit}>
            <label htmlFor="login-email">{t('Email address')}</label>
            <div className="login-input-wrap">
              <Mail size={17} />
              <input id="login-email" name="email" type="email" defaultValue="tenant@thingsboard.org" required onChange={() => setError('')} />
            </div>
            <label htmlFor="login-password">{t('Password')}</label>
            <div className="login-input-wrap">
              <LockKeyhole size={17} />
              <input id="login-password" name="password" type={passwordVisible ? 'text' : 'password'} defaultValue="tenant" required onChange={() => setError('')} />
              <button className="password-visibility" type="button" onClick={() => setPasswordVisible((v) => !v)}>
                {passwordVisible ? <EyeOff size={17} /> : <Eye size={17} />}
              </button>
            </div>
            {error && <p className="login-message error" role="alert">{error}</p>}
            <button className="login-submit" type="submit" disabled={submitting}>
              {submitting ? 'Đang đăng nhập...' : 'Đăng nhập'}<ArrowRight size={17} />
            </button>
          </form>
          <div className="login-security"><ShieldCheck size={16} /><span>Kết nối bảo mật JWT tới HMN Backend (:8080)</span></div>
        </div>
        <footer className="login-legal">HMN Smart Office Platform</footer>
      </section>
    </main>
  )
}

export default App
