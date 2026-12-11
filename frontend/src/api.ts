export type Role = 'HQ' | 'MANAGER' | 'STAFF' | 'SUPERVISOR'
export type InspectionType = 'OPENING' | 'CLOSING' | 'ROUTINE' | 'SPOT'
export type InspectionStatus = 'UPCOMING' | 'PENDING' | 'OVERDUE' | 'SUBMITTED'
export type InspectionResult = 'PASS' | 'FAIL' | 'NOT_APPLICABLE'
export type IssueSeverity = 'NORMAL' | 'HIGH' | 'CRITICAL'
export type IssueStatus = 'IN_PROGRESS' | 'AWAITING_ACCEPTANCE' | 'AWAITING_REVIEW' | 'CLOSED'
export type IssueAction = 'HANDOVER' | 'ACCEPT' | 'SUBMIT_FIX' | 'REVIEW' | 'REASSIGN' | 'FOLLOW_UP'
export type Decision = 'APPROVE' | 'RETURN'
export type EventType = 'CREATED' | 'HANDOVER_REQUESTED' | 'HANDOVER_ACCEPTED' | 'FIX_SUBMITTED' | 'FIX_RESUBMITTED' | 'RETURNED' | 'CLOSED' | 'REASSIGNED' | 'FOLLOW_UP_NOTED'

export interface Actor { id: string; displayName: string }
export interface Account extends Actor {
  username: string
  role: Role
  canManage?: boolean
  mustChangePassword?: boolean
}
export interface Store { id: string; name: string }
export interface StoreGroup { id: string; name: string; storeIds: string[] }
export interface Attachment { id: string; fileName: string; contentType: string; size: number }

export interface StoreFields { name: string; zoneId: string; businessDayStart: string }
export interface ShiftFields { name: string; startsAt: string; endsAt: string }
export interface AdminStore extends StoreFields { id: string }
export interface AdminShift extends ShiftFields { id: string; storeId: string }
export interface MemberFields {
  displayName: string
  role: Role
  storeId: string | null
  groupId?: string | null
  shiftIds: string[]
  canManage: boolean
}
export interface AdminUser extends MemberFields { id: string; username: string; enabled: boolean }
export interface AdminDirectory { stores: AdminStore[]; shifts: AdminShift[]; users: AdminUser[]; groups?: StoreGroup[] }

export interface ChecklistItem {
  title: string
  area: string
  createsIssue: boolean
  requiresPhotoOnFailure: boolean
  inputType?: 'PASS_FAIL' | 'NUMERIC'
  unit?: string | null
  minValue?: string | null
  maxValue?: string | null
  allowNotApplicable?: boolean
  severity?: IssueSeverity
  issueSlaHours?: number | null
}
export interface ChecklistFields { title: string; items: ChecklistItem[] }
export interface ChecklistTemplate extends ChecklistFields { id: string; version: number }
export interface RoutineRound { name: string; startsAt: string; endsAt: string }
export type PlanFrequency = 'DAILY' | 'WEEKLY' | 'MONTHLY'
export interface PlanFields {
  templateId: string
  templateVersion: number
  storeId: string
  shiftId: string
  startsOn: string
  inspectionType: Exclude<InspectionType, 'SPOT'>
  frequency: PlanFrequency
  weekdays: number[]
  monthDay: number | null
  rounds?: RoutineRound[]
}
export interface ChecklistPlan extends Omit<PlanFields, 'templateId' | 'templateVersion'> {
  id: string
  templateId: string | null
  title: string
  version: number
  revisionStartsOn: string
  endsBefore: string | null
}
export interface StoreExemption {
  storeId: string
  businessDate: string
  kind: 'CLOSED' | 'EXEMPT'
}
export interface PlanningWorkspace {
  stores: (Store & { businessDate: string })[]
  shifts: { id: string; storeId: string; name: string }[]
  templates: ChecklistTemplate[]
  plans: ChecklistPlan[]
  exemptions: StoreExemption[]
  groups?: StoreGroup[]
}

export interface PlanBatchResult { plans: { planId: string; storeId: string; effectiveOn: string }[] }
export interface PlanVersionTarget { planId: string; expectedVersion: number; expectedRevisionStartsOn: string }

export interface InspectionSummary {
  id: string
  storeId: string
  storeName: string
  storeZoneId?: string
  businessDate: string
  shiftName: string
  title: string
  inspectionType: InspectionType
  roundNumber?: number
  roundName?: string | null
  availableAt?: string | null
  dueAt: string
  status: InspectionStatus
  submittedAt: string | null
  allowedActions: 'SUBMIT'[]
}

export interface InspectionItem extends ChecklistItem {
  id: string
  result: InspectionResult | null
  reading?: string | null
  note: string | null
  attachmentId: string | null
  issueId: string | null
}

export interface InspectionDetail extends InspectionSummary { items: InspectionItem[] }

export interface IssueSummary {
  id: string
  source: 'INSPECTION' | 'AD_HOC'
  code: string
  title: string
  storeId: string
  storeName: string
  storeZoneId?: string
  businessDate: string
  status: IssueStatus
  severity?: IssueSeverity
  assignee: Actor
  reworkRequired: boolean
  allowedActions: IssueAction[]
  dueAt?: string
  overdue?: boolean
  overdueMinutes?: number
}

export type OpenIssueStatus = Exclude<IssueStatus, 'CLOSED'>

export interface FollowUpStore {
  storeId: string
  storeName: string
  storeZoneId: string
  openCount: number
  overdueCount: number
  awaitingAcceptance: number
  inProgress: number
  awaitingReview: number
  maxOverdueMinutes: number
}

export interface FollowUpIssue extends Pick<IssueSummary, 'id' | 'source' | 'code' | 'title' | 'storeId' | 'storeName' | 'businessDate' | 'assignee' | 'severity'> {
  storeZoneId: string
  status: OpenIssueStatus
  dueAt: string
  overdue: boolean
  overdueMinutes: number
}

export interface FollowUpQueue {
  asOf: string
  stores: FollowUpStore[]
  issues: FollowUpIssue[]
  total: number
  page: number
  pageSize: number
}

export interface WeeklyStats {
  onTimeCount: number
  lateCount: number
  missedCount: number
  pendingCount: number
  issueCount: number
  openIssueCount: number
  adHocIssueCount: number
  openAdHocIssueCount: number
}

export interface WeeklyReport {
  weekStart: string
  weekEnd: string
  asOf: string
  stores: Store[]
  summary: WeeklyStats
  byStore: { storeId: string; storeName: string; stats: WeeklyStats }[]
  daily: { date: string; stats: WeeklyStats }[]
  recurring: { title: string; area: string; occurrences: number; affectedStores: number; openCount: number; latestIssueId: string }[]
}

export type NotificationKind =
  | 'HANDOVER_REQUESTED' | 'REVIEW_REQUESTED' | 'FIX_RETURNED' | 'ISSUE_CLOSED' | 'REASSIGNED' | 'ISSUE_OVERDUE' | 'REPORT_ASSIGNED'
  | 'ISSUE_ESCALATED'

export interface IssueNotification {
  id: string
  kind: NotificationKind
  issueId: string
  issueCode: string
  issueTitle: string
  storeName: string
  storeZoneId: string
  createdAt: string
  readAt: string | null
}

export interface NotificationPage {
  items: IssueNotification[]
  unreadCount: number
  total: number
  page: number
  pageSize: number
}

export interface Attempt {
  id: string
  sequence: number
  note: string
  attachmentId: string
  submittedBy: Actor
  submittedAt: string
  review: { decision: Decision; reason: string | null; reviewedBy: Actor; reviewedAt: string } | null
}

export interface Handover {
  id: string
  targetShiftId: string
  targetShiftName: string
  done: string
  next: string
  requestedBy: Actor
  requestedAt: string
  acceptedBy: Actor | null
  acceptedAt: string | null
  cancelledAt?: string | null
}

export interface ReassignmentTarget { accountId: string; displayName: string; shiftId: string; shiftName: string }

export interface ReportTargets { storeId: string; targets: ReassignmentTarget[] }
export interface SpotInspectionRequest {
  requestId: string; storeId: string; templateId: string; templateVersion: number; accountId: string; shiftId: string
}
export interface IssueReport {
  requestId: string; title: string; area: string; note: string; attachmentId: string | null; accountId: string; shiftId: string
}
export interface IssueDetail extends IssueSummary {
  area: string | null
  inspection: ({ id: string; itemId: string; itemTitle: string } & Pick<InspectionItem, 'reading' | 'unit' | 'minValue' | 'maxValue'>) | null
  found: { note: string; attachmentId: string | null; by: Actor; at: string }
  handover: Handover | null
  handoverTargets: { id: string; name: string }[]
  reassignmentTargets?: ReassignmentTarget[]
  attempts: Attempt[]
  timeline: { type: EventType; by: Actor; at: string; note: string | null }[]
}

export interface IssueArchiveEntry extends Pick<IssueSummary, 'id' | 'code' | 'title' | 'storeId' | 'storeName' | 'businessDate' | 'status' | 'source'> {
  storeZoneId: string
  area: string
  foundAt: string
  severity: IssueSeverity
}

export interface IssueArchive {
  stores: Store[]
  issues: IssueArchiveEntry[]
  total: number
  page: number
  pageSize: number
}

export interface IssuePrintReport { asOf: string; issues: IssueDetail[] }
export const ISSUE_PRINT_REPORT_LIMIT = 10

export interface Workspace {
  businessDate: string
  stores: Store[]
  inspections: InspectionSummary[]
  issues: IssueSummary[]
}

interface InspectionSubmission {
  items: { itemId: string; result?: InspectionResult; reading?: string; note: string | null; attachmentId: string | null }[]
}

interface Csrf { headerName: string; token: string }
let csrf: Csrf | undefined
let csrfRefresh: Promise<Csrf> | undefined

const responses: Record<number, string> = {
  400: '填写内容有误，请检查后重试。',
  401: '请检查账号和密码，或重新登录。',
  403: '当前账户无权执行此操作。',
  404: '找不到这条记录，或当前账户无权查看。',
  409: '记录已更新，请刷新后重试。',
}

export class ApiError extends Error {
  constructor(public readonly status: number, message: string, public readonly hasResponseMessage = false) {
    super(message)
  }
}

export function messageFor(error: unknown) {
  return error instanceof ApiError ? error.message : '连接服务失败，请稍后重试。'
}

async function request<T>(path: string, options: RequestInit = {}, decode: (response: Response) => Promise<T> = response => response.json()): Promise<T> {
  const headers = new Headers(options.headers)
  if (!headers.has('Accept')) headers.set('Accept', 'application/json')
  const response = await fetch(`/api${path}`, { ...options, headers, credentials: 'same-origin' })
  if (!response.ok) {
    if (response.status === 401 && !options.signal?.aborted) window.dispatchEvent(new Event('session-expired'))
    const body = await response.json().catch(() => null)
    const message = response.status < 500 && typeof body?.message === 'string' && body.message.trim()
    throw new ApiError(response.status, message || responses[response.status] || '服务暂时不可用，请稍后重试。', !!message)
  }
  if (response.status === 204) return undefined as T
  return decode(response)
}

function renewCsrf() {
  if (csrfRefresh) return csrfRefresh
  csrf = undefined
  csrfRefresh = request<Csrf>('/csrf').then((token) => {
    csrf = token
    return token
  }).finally(() => { csrfRefresh = undefined })
  return csrfRefresh
}

async function confirmAccount(expectedAccountId: string) {
  const current = await request<Account>('/session', { cache: 'no-store' })
  if (current.id !== expectedAccountId) {
    window.dispatchEvent(new Event('session-expired'))
    throw new ApiError(401, '登录账号已变化，请重新打开页面。')
  }
}

async function write<T>(path: string, method: 'POST' | 'PUT' | 'DELETE', body?: BodyInit | object,
  expectedAccountId?: string, onSend?: () => void, signal?: AbortSignal): Promise<T> {
  const token = csrf ?? await renewCsrf()
  // 先取得当前会话的令牌，再确认填写表单的账号，避免换号后的旧页面用新令牌提交。
  if (expectedAccountId !== undefined) await confirmAccount(expectedAccountId)
  const headers = new Headers({ [token.headerName]: token.token })
  let payload: BodyInit | undefined
  if (body instanceof FormData || body instanceof URLSearchParams) {
    payload = body
  } else if (body !== undefined) {
    headers.set('Content-Type', 'application/json')
    payload = JSON.stringify(body)
  }
  try {
    onSend?.()
    return await request<T>(path, { method, headers, body: payload, signal })
  } catch (error) {
    if (error instanceof ApiError && error.status === 403 && csrf === token) csrf = undefined
    throw error
  }
}

const inspectionPath = (id: string) => `/inspections/${encodeURIComponent(id)}`
const issuePath = (id: string) => `/issues/${encodeURIComponent(id)}`
const storePath = (id: string) => `/admin/stores/${encodeURIComponent(id)}`
const userPath = (id: string) => `/admin/users/${encodeURIComponent(id)}`
const exemptionPath = ({ storeId, businessDate }: StoreExemption) =>
  `/planning/stores/${encodeURIComponent(storeId)}/exemptions/${encodeURIComponent(businessDate)}`

export const attachmentUrl = (id: string) => `/api/attachments/${encodeURIComponent(id)}/content`

export function createRequestId() {
  if (crypto.randomUUID) return crypto.randomUUID()
  // 局域网 HTTP 下没有 randomUUID，仍可用浏览器安全随机数生成 v4 UUID。
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 0x0f) | 0x40
  bytes[8] = (bytes[8] & 0x3f) | 0x80
  const hex = Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('')
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-')
}

export const api = {
  csrf: renewCsrf,
  session: () => request<Account>('/session'),
  confirmAccount,
  login: (username: string, password: string) =>
    write<void>('/session', 'POST', new URLSearchParams({ username, password })),
  logout: () => write<void>('/session', 'DELETE'),
  changePassword: (body: { currentPassword: string; newPassword: string }) =>
    write<void>('/session/password', 'POST', body),
  directory: () => request<AdminDirectory>('/admin'),
  saveStore: (id: string | undefined, body: StoreFields) =>
    id ? write<void>(storePath(id), 'PUT', body) : write<void>('/admin/stores', 'POST', body),
  saveStoreGroup: (id: string | undefined, body: Omit<StoreGroup, 'id'>) => id
    ? write<void>(`/admin/store-groups/${encodeURIComponent(id)}`, 'PUT', body)
    : write<void>('/admin/store-groups', 'POST', body),
  saveShift: (storeId: string, id: string | undefined, body: ShiftFields) => {
    const path = `${storePath(storeId)}/shifts`
    return id ? write<void>(`${path}/${encodeURIComponent(id)}`, 'PUT', body) : write<void>(path, 'POST', body)
  },
  createUser: (body: MemberFields & { username: string; password: string }) =>
    write<void>('/admin/users', 'POST', body),
  updateUser: (id: string, body: MemberFields & { enabled: boolean }) =>
    write<void>(userPath(id), 'PUT', body),
  resetPassword: (id: string, password: string) =>
    write<void>(`${userPath(id)}/password`, 'POST', { password }),
  planning: (signal?: AbortSignal) => request<PlanningWorkspace>('/planning', { signal }),
  createChecklist: (body: ChecklistFields) => write<void>('/planning/templates', 'POST', body),
  reviseChecklist: (id: string, body: ChecklistFields & { expectedVersion: number }) =>
    write<void>(`/planning/templates/${encodeURIComponent(id)}`, 'PUT', body),
  publishPlan: (body: PlanFields) => write<void>('/planning/plans', 'POST', body),
  publishPlanBatch: (body: { groupId: string; plans: PlanFields[] }) =>
    write<PlanBatchResult>('/planning/plans/batch', 'POST', body),
  updatePlanVersionBatch: (body: { groupId: string; templateId: string; templateVersion: number; targets: PlanVersionTarget[] }) =>
    write<PlanBatchResult>('/planning/plans/batch/version', 'PUT', body),
  updatePlanVersion: (id: string, templateVersion: number) =>
    write<void>(`/planning/plans/${encodeURIComponent(id)}/version`, 'PUT', { templateVersion }),
  stopPlan: (id: string) => write<void>(`/planning/plans/${encodeURIComponent(id)}/stop`, 'POST'),
  saveExemption: (entry: StoreExemption) => write<void>(exemptionPath(entry), 'PUT', { kind: entry.kind }),
  removeExemption: (entry: StoreExemption) => write<void>(exemptionPath(entry), 'DELETE'),
  workspace: (businessDate: string, signal: AbortSignal) => request<Workspace>(
    businessDate ? `/workspace?${new URLSearchParams({ businessDate })}` : '/workspace', { signal },
  ),
  followUp: (filters: { storeId: string; status: OpenIssueStatus | ''; overdueOnly: boolean; page: number }, signal: AbortSignal) => {
    const params = new URLSearchParams({ overdueOnly: String(filters.overdueOnly), page: String(filters.page) })
    if (filters.storeId) params.set('storeId', filters.storeId)
    if (filters.status) params.set('status', filters.status)
    return request<FollowUpQueue>(`/follow-up?${params}`, { signal })
  },
  weeklyReport: (filters: { weekStart: string; storeId: string }, signal: AbortSignal) => {
    const params = new URLSearchParams()
    if (filters.weekStart) params.set('weekStart', filters.weekStart)
    if (filters.storeId) params.set('storeId', filters.storeId)
    return request<WeeklyReport>(params.size ? `/reports/weekly?${params}` : '/reports/weekly', { signal })
  },
  downloadWeeklyReport: (filters: { weekStart: string; storeId: string }, format: 'csv' | 'xlsx', signal?: AbortSignal) => {
    const params = new URLSearchParams({ format })
    if (filters.weekStart) params.set('weekStart', filters.weekStart)
    if (filters.storeId) params.set('storeId', filters.storeId)
    const mime = format === 'csv' ? 'text/csv' : 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'
    return request<Blob>(`/reports/weekly/export?${params}`, { signal, headers: { Accept: `${mime}, application/json` } }, response => response.blob())
  },
  notifications: (unreadOnly: boolean, page: number, signal: AbortSignal) =>
    request<NotificationPage>(
      `/notifications?${new URLSearchParams({ unreadOnly: String(unreadOnly), page: String(page) })}`, { signal },
    ),
  notificationUnreadCount: (signal: AbortSignal) =>
    request<{ unreadCount: number }>('/notifications/unread-count', { signal }),
  readNotification: (id: string) => write<void>(`/notifications/${encodeURIComponent(id)}/read`, 'POST'),
  readAllNotifications: () => write<void>('/notifications/read-all', 'POST'),
  inspection: (id: string) => request<InspectionDetail>(inspectionPath(id)),
  spotInspectionOptions: (storeId: string, signal: AbortSignal) => request<Pick<ReportTargets, 'targets'>>(
    `/spot-inspections/options?${new URLSearchParams({ storeId })}`, { signal },
  ),
  startSpotInspection: (body: SpotInspectionRequest, accountId: string, onSend: () => void) =>
    write<InspectionDetail>('/spot-inspections', 'POST', body, accountId, onSend),
  submitInspection: (id: string, body: InspectionSubmission, accountId: string) =>
    write<InspectionDetail>(`${inspectionPath(id)}/submit`, 'POST', body, accountId),
  upload: (storeId: string, file: File, accountId?: string) => {
    const body = new FormData()
    body.set('storeId', storeId)
    body.set('file', file)
    return write<Attachment>('/attachments', 'POST', body, accountId)
  },
  issue: (id: string) => request<IssueDetail>(issuePath(id)),
  issueArchive: (filters: Record<string, string>, signal: AbortSignal) =>
    request<IssueArchive>(`/issue-archive?${new URLSearchParams(filters)}`, { signal }),
  issuePrintReport: (issueIds: string[], signal: AbortSignal) =>
    write<IssuePrintReport>('/issue-archive/report', 'POST', { issueIds }, undefined, undefined, signal),
  reportTargets: (signal: AbortSignal) => request<ReportTargets>('/issues/report-targets', { signal }),
  reportIssue: (body: IssueReport, accountId: string, onSend: () => void) =>
    write<IssueDetail>('/issues/reports', 'POST', body, accountId, onSend),
  handover: (id: string, body: { targetShiftId: string; done: string; next: string }) =>
    write<IssueDetail>(`${issuePath(id)}/handovers`, 'POST', body),
  accept: (id: string, handoverId: string) =>
    write<IssueDetail>(`${issuePath(id)}/handovers/${encodeURIComponent(handoverId)}/accept`, 'POST'),
  submitFix: (id: string, body: { note: string; attachmentId: string }) =>
    write<IssueDetail>(`${issuePath(id)}/attempts`, 'POST', body),
  review: (id: string, attemptId: string, body: { decision: Decision; reason: string | null }) =>
    write<IssueDetail>(`${issuePath(id)}/attempts/${encodeURIComponent(attemptId)}/review`, 'POST', body),
  reassign: (id: string, body: { accountId: string; shiftId: string; note: string }) =>
    write<IssueDetail>(`${issuePath(id)}/reassignments`, 'POST', body),
  noteFollowUp: (id: string, note: string) => write<IssueDetail>(`${issuePath(id)}/follow-ups`, 'POST', { note }),
}
