import type { InspectionStatus, InspectionSummary, InspectionType, IssueSummary } from './api'

const DEFAULT_ZONE = 'Asia/Shanghai'
const dateTimeOptions = {
  year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit',
  hourCycle: 'h23',
} as const
const defaultDateTime = new Intl.DateTimeFormat('zh-CN', { ...dateTimeOptions, timeZone: DEFAULT_ZONE })
const dateTimeFormats = new Map([[DEFAULT_ZONE, defaultDateTime]])
export const INSPECTION_REFRESH_MS = 30_000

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
  return { OPENING: '开店检查', CLOSING: '闭店检查', ROUTINE: '营业中巡检' }[type]
}

export function inspectionStatus(status: InspectionStatus) {
  return { UPCOMING: '待开始', PENDING: '未提交', OVERDUE: '逾期未交', SUBMITTED: '已提交' }[status]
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
