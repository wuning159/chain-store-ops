import type { InspectionStatus, InspectionType, IssueSummary } from './api'

const dateTime = new Intl.DateTimeFormat('zh-CN', {
  year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit',
  hourCycle: 'h23', timeZone: 'Asia/Shanghai',
})

export function formatDateTime(value: string | null | undefined) {
  return value ? dateTime.format(new Date(value)) : '—'
}

export function inspectionTypeName(type: InspectionType) {
  return type === 'OPENING' ? '开店检查' : '闭店检查'
}

export function inspectionStatus(status: InspectionStatus) {
  return { PENDING: '未提交', OVERDUE: '逾期未交', SUBMITTED: '已提交' }[status]
}

export function issueStatus(issue: Pick<IssueSummary, 'status' | 'reworkRequired'>) {
  if (issue.status === 'IN_PROGRESS' && issue.reworkRequired) return '退回待补改'
  if (issue.status === 'AWAITING_ACCEPTANCE' && issue.reworkRequired) return '待接手 · 待补改'
  return {
    IN_PROGRESS: '处理中', AWAITING_ACCEPTANCE: '待接手', AWAITING_REVIEW: '待复核', CLOSED: '已关闭',
  }[issue.status]
}
