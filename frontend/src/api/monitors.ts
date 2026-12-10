import { request } from './client'
import type {
  CheckResult,
  Dashboard,
  Incident,
  Monitor,
  MonitorRequest,
  PageResponse,
  RangeLabel,
  ResponseTimes,
  TestNotificationResult,
  Uptime,
} from './types'

// 백엔드 API 한 개 = 함수 한 개. 주소는 /api/... 로 시작한다(개발 서버가 8080으로 넘겨 줌).

export const getDashboard = () => request<Dashboard>('GET', '/api/dashboard')

export const getMonitor = (id: number) => request<Monitor>('GET', `/api/monitors/${id}`)

export const createMonitor = (body: MonitorRequest) => request<Monitor>('POST', '/api/monitors', body)

export const updateMonitor = (id: number, body: MonitorRequest) => request<Monitor>('PUT', `/api/monitors/${id}`, body)

export const deleteMonitor = (id: number) => request<void>('DELETE', `/api/monitors/${id}`)

export const pauseMonitor = (id: number) => request<Monitor>('PATCH', `/api/monitors/${id}/pause`)

export const resumeMonitor = (id: number) => request<Monitor>('PATCH', `/api/monitors/${id}/resume`)

export const sendTestNotification = (id: number) =>
  request<TestNotificationResult>('POST', `/api/monitors/${id}/test-notification`)

export const getUptime = (id: number) => request<Uptime>('GET', `/api/monitors/${id}/uptime`)

export const getResponseTimes = (id: number, range: RangeLabel) =>
  request<ResponseTimes>('GET', `/api/monitors/${id}/response-times?range=${range}`)

export const getChecks = (id: number, page: number, failuresOnly: boolean) =>
  request<PageResponse<CheckResult>>(
    'GET',
    `/api/monitors/${id}/checks?page=${page}&size=20${failuresOnly ? '&success=false' : ''}`,
  )

export const getMonitorIncidents = (id: number, page: number) =>
  request<PageResponse<Incident>>('GET', `/api/monitors/${id}/incidents?page=${page}&size=10`)

export const getIncidents = (page: number, openOnly: boolean) =>
  request<PageResponse<Incident>>('GET', `/api/incidents?page=${page}&size=20${openOnly ? '&status=OPEN' : ''}`)
