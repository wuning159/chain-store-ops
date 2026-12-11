import type { ChecklistItem, EventType, InspectionResult, InspectionStatus, InspectionSummary, InspectionType, IssueSeverity, IssueSummary } from './api'

const DEFAULT_ZONE = 'Asia/Shanghai'
const dateTimeOptions = {
  year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit',
  hourCycle: 'h23',
} as const
const defaultDateTime = new Intl.DateTimeFormat('zh-CN', { ...dateTimeOptions, timeZone: DEFAULT_ZONE })
const dateTimeFormats = new Map([[DEFAULT_ZONE, defaultDateTime]])
export const INSPECTION_REFRESH_MS = 30_000
export const INSPECTION_DECIMAL_PATTERN = '-?[0-9]{1,9}(?:\\.[0-9]{1,3})?'
const inspectionDecimal = new RegExp(`^${INSPECTION_DECIMAL_PATTERN}$`)
export const ISSUE_SEVERITY_NAMES: Record<IssueSeverity, string> = { NORMAL: '一般', HIGH: '较高', CRITICAL: '严重' }
export const ISSUE_SOURCE_NAMES: Record<IssueSummary['source'], string> = { INSPECTION: '检查发现', AD_HOC: '随手报' }
export const ISSUE_EVENT_NAMES: Record<EventType, string> = {
  CREATED: '发现异常',
  HANDOVER_REQUESTED: '发起交接',
  HANDOVER_ACCEPTED: '确认接手',
  FIX_SUBMITTED: '提交整改',
  FIX_RESUBMITTED: '补改重提',
  RETURNED: '退回补改',
  CLOSED: '通过并关单',
  REASSIGNED: '店长转派',
  FOLLOW_UP_NOTED: '店长跟进',
}

export function formatDateTime(value: string | null | undefined, timeZone = DEFAULT_ZONE) {
  if (!value) return '—'
  let formatter = dateTimeFormats.get(timeZone)
  if (!formatter) {
    try {
      formatter = new Intl.DateTimeFormat('zh-CN', { ...dateTimeOptions, timeZone })
    } catch {
      formatter = defaultDateTime
    }
    dateTimeFormats.set(timeZone, formatter)
  }
  return formatter.format(new Date(value))
}

export function inspectionTypeName(type: InspectionType) {
  return { OPENING: '开店检查', CLOSING: '闭店检查', ROUTINE: '营业中巡检', SPOT: '专项抽检' }[type]
}

export function inspectionStatus(status: InspectionStatus) {
  return { UPCOMING: '待开始', PENDING: '未提交', OVERDUE: '逾期未交', SUBMITTED: '已提交' }[status]
}

export function inspectionResultName(result: InspectionResult | null) {
  return result ? { PASS: '正常', FAIL: '异常', NOT_APPLICABLE: '不适用' }[result] : '未填报'
}

export function isInspectionDecimal(value: string) {
  return inspectionDecimal.test(value)
}

export function inspectionRange({ minValue, maxValue, unit }: Pick<ChecklistItem, 'minValue' | 'maxValue' | 'unit'>) {
  if (minValue == null && maxValue == null) return '—'
  const bound = minValue == null ? `≤ ${maxValue}` : maxValue == null ? `≥ ${minValue}` : `${minValue} 至 ${maxValue}`
  return unit ? `${bound} ${unit}` : bound
}

export function inspectionWindow(item: InspectionSummary) {
  return `开始 ${formatDateTime(item.availableAt, item.storeZoneId)} · 截止 ${formatDateTime(item.dueAt, item.storeZoneId)}`
}

export function issueStatus(issue: Pick<IssueSummary, 'status'> & Partial<Pick<IssueSummary, 'reworkRequired'>>) {
  if (issue.status === 'IN_PROGRESS' && issue.reworkRequired) return '退回待补改'
  if (issue.status === 'AWAITING_ACCEPTANCE' && issue.reworkRequired) return '待接手 · 待补改'
  return {
    IN_PROGRESS: '处理中', AWAITING_ACCEPTANCE: '待接手', AWAITING_REVIEW: '待复核', CLOSED: '已关闭',
  }[issue.status]
}

export function overdueDuration(totalMinutes: number) {
  if (totalMinutes < 1) return '不足 1 分钟'
  const hours = Math.floor(totalMinutes / 60)
  const days = Math.floor(hours / 24)
  if (days) return hours % 24 ? `${days} 天 ${hours % 24} 小时` : `${days} 天`
  const minutes = totalMinutes % 60
  return [hours && `${hours} 小时`, minutes && `${minutes} 分钟`].filter(Boolean).join(' ')
}
