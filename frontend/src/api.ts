export type Role = 'HQ' | 'MANAGER' | 'STAFF'
export type InspectionStatus = 'PENDING' | 'OVERDUE' | 'SUBMITTED'
export type InspectionResult = 'PASS' | 'FAIL'
export type IssueStatus = 'IN_PROGRESS' | 'AWAITING_ACCEPTANCE' | 'AWAITING_REVIEW' | 'CLOSED'
export type IssueAction = 'HANDOVER' | 'ACCEPT' | 'SUBMIT_FIX' | 'REVIEW'
export type Decision = 'APPROVE' | 'RETURN'
export type EventType = 'CREATED' | 'HANDOVER_REQUESTED' | 'HANDOVER_ACCEPTED' | 'FIX_SUBMITTED' | 'FIX_RESUBMITTED' | 'RETURNED' | 'CLOSED'

export interface Actor { id: string; displayName: string }
export interface Account extends Actor { username: string; role: Role }
export interface Store { id: string; name: string }
export interface Attachment { id: string; fileName: string; contentType: string; size: number }

export interface InspectionSummary {
  id: string
  storeId: string
  storeName: string
  businessDate: string
  shiftName: string
  title: string
  dueAt: string
  status: InspectionStatus
  submittedAt: string | null
  allowedActions: 'SUBMIT'[]
}

export interface InspectionItem {
  id: string
  title: string
  area: string
  createsIssue: boolean
  requiresPhotoOnFailure: boolean
  result: InspectionResult | null
  note: string | null
  attachmentId: string | null
  issueId: string | null
}

export interface InspectionDetail extends InspectionSummary { items: InspectionItem[] }

export interface IssueSummary {
  id: string
  code: string
  title: string
  storeId: string
  storeName: string
  businessDate: string
  status: IssueStatus
  assignee: Actor
  reworkRequired: boolean
  allowedActions: IssueAction[]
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
}

export interface IssueDetail extends IssueSummary {
  inspection: { id: string; itemId: string; itemTitle: string }
  found: { note: string; attachmentId: string | null; by: Actor; at: string }
  handover: Handover | null
  handoverTargets: { id: string; name: string }[]
  attempts: Attempt[]
  timeline: { type: EventType; by: Actor; at: string; note: string | null }[]
}

export interface Workspace {
  businessDate: string
  stores: Store[]
  inspections: InspectionSummary[]
  issues: IssueSummary[]
}

interface InspectionSubmission {
  items: { itemId: string; result: InspectionResult; note: string | null; attachmentId: string | null }[]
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
  constructor(public readonly status: number, message: string) {
    super(message)
  }
}

export function messageFor(error: unknown) {
  return error instanceof ApiError ? error.message : '连接服务失败，请稍后重试。'
}

async function request<T>(path: string, options: RequestInit = {}): Promise<T> {
  const headers = new Headers(options.headers)
  headers.set('Accept', 'application/json')
  const response = await fetch(`/api${path}`, { ...options, headers, credentials: 'same-origin' })
  if (!response.ok) {
    if (response.status === 401) window.dispatchEvent(new Event('session-expired'))
    const body = await response.json().catch(() => null)
    const message = response.status < 500 && typeof body?.message === 'string' && body.message.trim()
    throw new ApiError(response.status, message || responses[response.status] || '服务暂时不可用，请稍后重试。')
  }
  if (response.status === 204) return undefined as T
  return response.json()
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

async function write<T>(path: string, method: 'POST' | 'DELETE', body?: BodyInit | object): Promise<T> {
  const token = csrf ?? await renewCsrf()
  const headers = new Headers({ [token.headerName]: token.token })
  let payload: BodyInit | undefined
  if (body instanceof FormData || body instanceof URLSearchParams) {
    payload = body
  } else if (body !== undefined) {
    headers.set('Content-Type', 'application/json')
    payload = JSON.stringify(body)
  }
  try {
    return await request<T>(path, { method, headers, body: payload })
  } catch (error) {
    if (error instanceof ApiError && error.status === 403 && csrf === token) csrf = undefined
    throw error
  }
}

const inspectionPath = (id: string) => `/inspections/${encodeURIComponent(id)}`
const issuePath = (id: string) => `/issues/${encodeURIComponent(id)}`

export const attachmentUrl = (id: string) => `/api/attachments/${encodeURIComponent(id)}/content`

export const api = {
  csrf: renewCsrf,
  session: () => request<Account>('/session'),
  login: (username: string, password: string) =>
    write<void>('/session', 'POST', new URLSearchParams({ username, password })),
  logout: () => write<void>('/session', 'DELETE'),
  workspace: (businessDate: string, signal: AbortSignal) => request<Workspace>(
    businessDate ? `/workspace?${new URLSearchParams({ businessDate })}` : '/workspace', { signal },
  ),
  inspection: (id: string) => request<InspectionDetail>(inspectionPath(id)),
  submitInspection: (id: string, body: InspectionSubmission) =>
    write<InspectionDetail>(`${inspectionPath(id)}/submit`, 'POST', body),
  upload: (storeId: string, file: File) => {
    const body = new FormData()
    body.set('storeId', storeId)
    body.set('file', file)
    return write<Attachment>('/attachments', 'POST', body)
  },
  issue: (id: string) => request<IssueDetail>(issuePath(id)),
  handover: (id: string, body: { targetShiftId: string; done: string; next: string }) =>
    write<IssueDetail>(`${issuePath(id)}/handovers`, 'POST', body),
  accept: (id: string, handoverId: string) =>
    write<IssueDetail>(`${issuePath(id)}/handovers/${encodeURIComponent(handoverId)}/accept`, 'POST'),
  submitFix: (id: string, body: { note: string; attachmentId: string }) =>
    write<IssueDetail>(`${issuePath(id)}/attempts`, 'POST', body),
  review: (id: string, attemptId: string, body: { decision: Decision; reason: string | null }) =>
    write<IssueDetail>(`${issuePath(id)}/attempts/${encodeURIComponent(attemptId)}/review`, 'POST', body),
}
