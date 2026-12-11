import { expect, test, type Page } from '@playwright/test'
import type { Account, IssueDetail, IssueNotification, NotificationPage } from '../src/api'

const at = '2026-12-10T14:00:00Z'
const businessDate = '2026-12-10'
const staff: Account = { id: 'staff', username: 'staff', displayName: '林晓', role: 'STAFF' }
const issue: IssueDetail = {
  id: 'back-door', code: 'YC-0042', title: '后门未锁', storeId: 'north', storeName: '北街店',
  storeZoneId: 'Asia/Shanghai', businessDate, status: 'AWAITING_ACCEPTANCE', assignee: staff,
  reworkRequired: false, allowedActions: [],
  source: 'INSPECTION', area: null, inspection: { id: 'check-1', itemId: 'door', itemTitle: '确认后门已锁' },
  found: { note: '后门未锁', attachmentId: null, by: staff, at },
  handover: null, handoverTargets: [], attempts: [], timeline: [],
}
const first: IssueNotification = {
  id: '1', kind: 'HANDOVER_REQUESTED', issueId: issue.id, issueCode: issue.code, issueTitle: issue.title,
  storeName: issue.storeName, storeZoneId: 'Asia/Shanghai', createdAt: at, readAt: null,
}
const second: IssueNotification = {
  ...first, id: '2', issueId: 'floor', issueCode: 'YC-0041', issueTitle: '地面有积水', kind: 'FIX_RETURNED',
}
const csrf = { headerName: 'X-CSRF-TOKEN', token: 'fixture-csrf' }

async function mockInbox(page: Page, account: Account, notices: IssueNotification[]) {
  const unreadCount = () => notices.filter(notice => !notice.readAt).length

  await page.route('**/api/**', async route => {
    const request = route.request()
    const url = new URL(request.url())
    switch (url.pathname) {
      case '/api/csrf': return route.fulfill({ json: csrf })
      case '/api/session': return route.fulfill({ json: account })
      case '/api/workspace': return route.fulfill({ json: { businessDate, stores: [], inspections: [], issues: [] } })
      case '/api/issues/back-door': return route.fulfill({ json: issue })
    }
    expect(account.role).not.toBe('HQ')
    if (url.pathname === '/api/notifications/unread-count') return route.fulfill({ json: { unreadCount: unreadCount() } })
    if (url.pathname === '/api/notifications') {
      const unreadOnly = url.searchParams.get('unreadOnly') === 'true'
      const pageNumber = Number(url.searchParams.get('page'))
      const pageSize = 30
      const filtered = unreadOnly ? notices.filter(notice => !notice.readAt) : notices
      const result: NotificationPage = {
        items: filtered.slice((pageNumber - 1) * pageSize, pageNumber * pageSize),
        total: filtered.length, unreadCount: unreadCount(), page: pageNumber, pageSize,
      }
      return route.fulfill({ json: result })
    }
    expect(request.method()).toBe('POST')
    expect(request.headers()['x-csrf-token']).toBe(csrf.token)
    if (url.pathname === '/api/notifications/read-all') {
      notices.forEach(notice => { notice.readAt ??= at })
    } else {
      const notice = notices.find(notice => url.pathname === `/api/notifications/${notice.id}/read`)
      if (!notice) throw new Error('Unexpected API request ' + url.pathname)
      notice.readAt ??= at
    }
    return route.fulfill({ status: 204 })
  })
}

test.use({ timezoneId: 'America/Los_Angeles' })

test('店员能在消息中辨认随手报指派', async ({ page }) => {
  await mockInbox(page, staff, [{ ...first, kind: 'REPORT_ASSIGNED' }])
  await page.goto('/notifications')
  await expect(page.getByRole('heading', { name: '随手报待处理 · 后门未锁' })).toBeVisible()
})

test('店员从消息打开原单后已读，返回时保留未读筛选并可全部标为已读', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await mockInbox(page, staff, [{ ...first }, { ...second }])
  await page.goto('/')
  await page.getByRole('link', { name: '消息，未读 2 条', exact: true }).click()
  const firstRow = page.getByRole('listitem').filter({ hasText: first.issueTitle })
  await expect(firstRow).toContainText('待接手')
  await expect(firstRow).toContainText('2026/12/10 22:00')
  await page.getByLabel('仅看未读').check()
  await expect(page).toHaveURL(/unreadOnly=true/)
  await firstRow.getByRole('link', { name: '查看异常' }).click()
  await expect(page.getByRole('heading', { name: issue.title, level: 1 })).toBeVisible()
  await expect(page.getByRole('link', { name: '消息，未读 1 条', exact: true })).toBeVisible()
  await page.getByRole('link', { name: '返回消息' }).click()
  await expect(page.getByLabel('仅看未读')).toBeChecked()
  await expect(page.getByRole('heading', { name: `退回补改 · ${second.issueTitle}` })).toBeVisible()
  await expect(firstRow).toHaveCount(0)
  await page.getByRole('button', { name: '全部标为已读' }).click()
  await expect(page.getByText('暂无未读消息。')).toBeVisible()
  await expect(page.getByRole('link', { name: '消息', exact: true })).toBeVisible()
})

test('店长按页查看消息，标记最后一页后自动回到有消息的页', async ({ page }) => {
  await mockInbox(page, { ...staff, id: 'manager', role: 'MANAGER' }, [
    ...Array.from({ length: 30 }, (_, index) => ({
      ...first, id: String(index + 1), issueTitle: `后门异常 ${index + 1}`, kind: 'REVIEW_REQUESTED' as const,
    })),
    { ...first, id: '31', issueTitle: '储物柜漏水', kind: 'ISSUE_OVERDUE' },
  ])
  await page.goto('/notifications?unreadOnly=true')
  await expect(page.getByRole('link', { name: '消息，未读 31 条', exact: true })).toBeVisible()
  await page.getByRole('button', { name: '下一页' }).click()
  await expect(page.getByText('第 2 / 2 页')).toBeVisible()
  await expect(page.getByRole('heading', { name: '异常逾期 · 储物柜漏水' })).toBeVisible()
  await page.getByRole('button', { name: '标为已读', exact: true }).click()
  await expect(page.getByRole('link', { name: '消息，未读 30 条', exact: true })).toBeVisible()
  await expect(page.getByRole('heading', { name: '待复核 · 后门异常 1', exact: true })).toBeVisible()
  await expect(page).toHaveURL(/\/notifications\?unreadOnly=true$/)
})

test('店长从超时升级消息查看异常原单', async ({ page }) => {
  await mockInbox(page, { ...staff, id: 'manager', role: 'MANAGER' }, [{ ...first, kind: 'ISSUE_ESCALATED' }])
  await page.goto('/notifications?unreadOnly=true')
  const heading = page.getByRole('heading', { name: '超时升级 · 后门未锁' })
  await expect(heading).toBeVisible()
  const row = page.getByRole('listitem').filter({ has: heading })
  await expect(row).toContainText(issue.code)
  await row.getByRole('link', { name: '查看异常' }).click()
  await expect(page).toHaveURL(/\/issues\/back-door\?/)
  await expect(page.getByRole('heading', { name: issue.title, level: 1 })).toBeVisible()
  await page.getByRole('link', { name: '返回消息' }).click()
  await expect(page.getByText('暂无未读消息。')).toBeVisible()
})

test('总部直接打开消息页会看到权限提示且不读取站内消息', async ({ page }) => {
  const inboxRequests: string[] = []
  page.on('request', request => {
    if (new URL(request.url()).pathname.startsWith('/api/notifications')) inboxRequests.push(request.url())
  })
  await mockInbox(page, { ...staff, id: 'hq', role: 'HQ' }, [])
  await page.goto('/notifications')
  await expect(page.getByRole('alert')).toContainText('店员和店长可以查看站内消息')
  await expect(page.getByRole('link', { name: /消息/ })).toHaveCount(0)
  expect(inboxRequests).toEqual([])
})
