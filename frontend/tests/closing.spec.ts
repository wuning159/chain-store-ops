import { expect, test, type Page } from '@playwright/test'
import type { Account, InspectionDetail, IssueDetail, IssueSummary } from '../src/api'

const at = '2026-12-09T07:30:00+08:00'
const businessDate = '2026-12-08'
const store = { id: 'north', name: '北街店' }
const accounts = {
  night: { id: 'staff-night', username: 'night', displayName: '林晓', role: 'STAFF' },
  morning: { id: 'staff-morning', username: 'morning', displayName: '陈涛', role: 'STAFF' },
  manager: { id: 'store-manager', username: 'manager', displayName: '周明', role: 'MANAGER' },
  hq: { id: 'hq', username: 'hq', displayName: '运营总部', role: 'HQ' },
} satisfies Record<string, Account>

const photo = {
  name: 'evidence.png', mimeType: 'image/png',
  buffer: Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGMonrgAAAMfAaUr9mffAAAAAElFTkSuQmCC', 'base64'),
}

async function login(page: Page, username: keyof typeof accounts) {
  await page.getByLabel('账号').fill(username)
  await page.getByLabel('密码').fill('fixture-password')
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page.getByRole('button', { name: '退出登录' })).toBeVisible()
}

test('同一张异常单完成交接、退回、补改、关单与总部追溯', async ({ page }, testInfo) => {
  let user: keyof typeof accounts | null = null
  let csrfVersion = 1
  let uploaded = 0
  let issue: IssueDetail | null = null
  const inspection: InspectionDetail = {
    id: 'check-1', storeId: store.id, storeName: store.name, businessDate, shiftName: '晚班',
    title: '北街店闭店标准检查', inspectionType: 'CLOSING', dueAt: at, status: 'PENDING', submittedAt: null, allowedActions: [],
    items: [{
      id: 'mat', title: '后门门垫固定', area: '后门通道', createsIssue: true, requiresPhotoOnFailure: true,
      result: null, note: null, issueId: null, attachmentId: null,
    }],
  }

  function issueForUser(): IssueDetail | null {
    if (!issue) return null
    const allowedActions: IssueSummary['allowedActions'] = []
    if (issue.status === 'IN_PROGRESS' && user && accounts[user].id === issue.assignee.id) {
      allowedActions.push('HANDOVER', 'SUBMIT_FIX')
    }
    if (issue.status === 'AWAITING_ACCEPTANCE' && user === 'morning') allowedActions.push('ACCEPT')
    if (issue.status === 'AWAITING_REVIEW' && user === 'manager') allowedActions.push('REVIEW')
    return { ...issue, allowedActions }
  }

  await page.route('**/api/**', async (route) => {
    const request = route.request()
    const url = new URL(request.url())
    const path = url.pathname.slice(4)
    const method = request.method()
    const reply = (json: object, status = 200) => route.fulfill({ status, json })
    if (path === '/csrf') return reply({ token: `token-${csrfVersion}`, headerName: 'X-CSRF-TOKEN' })
    if (method !== 'GET') expect(request.headers()['x-csrf-token']).toBe(`token-${csrfVersion}`)
    if (path === '/session' && method === 'POST') {
      const form = new URLSearchParams(request.postData() ?? '')
      const username = form.get('username') as keyof typeof accounts
      if (!accounts[username] || form.get('password') !== 'fixture-password') return reply({ message: '账号或密码错误' }, 401)
      user = username
      csrfVersion++
      return route.fulfill({ status: 204 })
    }
    if (!user) return reply({ message: '请先登录' }, 401)
    if (path === '/session' && method === 'DELETE') {
      user = null
      csrfVersion++
      return route.fulfill({ status: 204 })
    }
    const actor = { id: accounts[user].id, displayName: accounts[user].displayName }
    const replyIssue = (type: IssueDetail['timeline'][number]['type'], note: string | null = null) => {
      issue!.timeline.push({ type, by: actor, at, note })
      return reply(issueForUser()!)
    }
    const canSubmit = user === 'night' && inspection.status === 'PENDING'
    inspection.allowedActions = canSubmit ? ['SUBMIT'] : []

    if (path === '/session') return reply(accounts[user])
    if (path === '/notifications/unread-count') return reply({ unreadCount: 0 })
    if (path === '/workspace') {
      const date = url.searchParams.get('businessDate') ?? businessDate
      const currentIssue = issueForUser()
      return reply({
        businessDate: date, stores: [store], inspections: date === businessDate ? [inspection] : [],
        issues: currentIssue && (date === businessDate || currentIssue.status !== 'CLOSED') ? [currentIssue] : [],
      })
    }
    if (path === '/attachments') {
      expect(request.headers()['content-type']).toContain('multipart/form-data')
      expect(request.postData()).toContain('name="storeId"')
      expect(request.postData()).toContain('north')
      return reply({ id: `photo-${++uploaded}`, fileName: photo.name, contentType: photo.mimeType, size: photo.buffer.length })
    }
    if (path.endsWith('/content')) return route.fulfill({ contentType: photo.mimeType, body: photo.buffer })
    if (path === '/inspections/check-1') return reply(inspection)
    if (path === '/inspections/check-1/submit') {
      expect(canSubmit).toBe(true)
      expect(request.postDataJSON()).toEqual({ items: [{ itemId: 'mat', result: 'FAIL', note: '门垫边缘翘起', attachmentId: 'photo-1' }] })
      Object.assign(inspection.items[0], { result: 'FAIL', note: '门垫边缘翘起', attachmentId: 'photo-1', issueId: 'issue-42' })
      Object.assign(inspection, { status: 'SUBMITTED', submittedAt: at, allowedActions: [] })
      issue = {
        id: 'issue-42', code: 'YC-0042', title: '后门门垫异常', storeId: store.id, storeName: store.name, businessDate,
        status: 'IN_PROGRESS', assignee: actor, reworkRequired: false, allowedActions: [],
        source: 'INSPECTION', area: null, inspection: { id: inspection.id, itemId: 'mat', itemTitle: '后门门垫固定' },
        found: { note: '门垫边缘翘起', attachmentId: 'photo-1', by: actor, at },
        handoverTargets: [{ id: 'early', name: '早班' }], handover: null, attempts: [],
        timeline: [{ type: 'CREATED', by: actor, at, note: null }],
      }
      return reply(inspection)
    }
    if (!issue) return reply({ message: '异常不存在' }, 404)
    if (path === '/issues/issue-42') return reply(issueForUser()!)
    if (path.endsWith('/handovers')) {
      const body = request.postDataJSON()
      expect(body).toEqual({ targetShiftId: 'early', done: '已放警示牌', next: '请贴防滑压边条' })
      issue.handover = { ...body, id: 'handover-1', targetShiftName: '早班', requestedBy: actor, requestedAt: at, acceptedBy: null, acceptedAt: null }
      issue.status = 'AWAITING_ACCEPTANCE'
      return replyIssue('HANDOVER_REQUESTED')
    }
    if (path.endsWith('/handovers/handover-1/accept')) {
      expect(user).toBe('morning')
      Object.assign(issue.handover!, { acceptedBy: actor, acceptedAt: at })
      issue.assignee = actor
      issue.status = 'IN_PROGRESS'
      return replyIssue('HANDOVER_ACCEPTED')
    }
    if (path.endsWith('/attempts')) {
      const sequence = issue.attempts.length + 1
      expect(request.postDataJSON()).toEqual({ note: sequence === 1 ? '已压平门垫' : '四边已固定', attachmentId: `photo-${sequence + 1}` })
      issue.attempts.push({ ...request.postDataJSON(), sequence, id: `attempt-${sequence}`, submittedBy: actor, submittedAt: at, review: null })
      issue.status = 'AWAITING_REVIEW'
      issue.reworkRequired = false
      return replyIssue(sequence === 1 ? 'FIX_SUBMITTED' : 'FIX_RESUBMITTED')
    }
    if (path.endsWith('/review')) {
      expect(user).toBe('manager')
      const latest = issue.attempts.at(-1)!
      expect(path).toBe(`/issues/issue-42/attempts/${latest.id}/review`)
      const { decision, reason } = request.postDataJSON()
      latest.review = { decision, reason, reviewedBy: actor, reviewedAt: at }
      issue.reworkRequired = decision === 'RETURN'
      issue.status = decision === 'RETURN' ? 'IN_PROGRESS' : 'CLOSED'
      return replyIssue(decision === 'RETURN' ? 'RETURNED' : 'CLOSED', reason)
    }
    return reply({ message: `${method} ${path}` }, 404)
  })

  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto('/')
  await page.getByLabel('账号').fill('night')
  await page.getByLabel('密码').fill('wrong')
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('账号或密码错误')
  await login(page, 'night')
  await page.getByRole('link', { name: '开始闭店检查' }).click()
  await page.getByRole('button', { name: '提交闭店检查' }).click()
  await expect(page.getByText('请选择检查结果。')).toBeVisible()
  await page.getByRole('radio', { name: '异常' }).check()
  await page.getByLabel('异常情况说明').fill('门垫边缘翘起')
  await page.locator('input[type=file]').setInputFiles(photo)
  await expect(page.getByText('本轮照片 · 未提交')).toBeVisible()
  await page.getByRole('button', { name: '提交闭店检查' }).click()
  await page.getByRole('link', { name: '查看关联异常' }).click()
  await page.getByRole('button', { name: '交给下一班' }).click()
  await page.getByLabel('接班班次').selectOption('early')
  await page.getByLabel('已处理事项').fill('已放警示牌')
  await page.getByLabel('下一步', { exact: true }).fill('请贴防滑压边条')
  await page.getByRole('button', { name: '确认交接' }).click()
  await expect(page.getByText('待接手', { exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '确认接手' })).toHaveCount(0)
  await page.getByRole('button', { name: '退出登录' }).click()

  await login(page, 'morning')
  await page.getByRole('link', { name: '查看交接并接手' }).click()
  await page.getByRole('button', { name: '确认接手' }).click()
  await page.getByLabel('整改说明').fill('已压平门垫')
  await page.locator('input[type=file]').setInputFiles(photo)
  await page.getByRole('button', { name: '提交整改，待店长复核' }).click()
  await expect(page.getByRole('img', { name: '第 1 轮整改照片' })).toBeVisible()
  await page.getByRole('button', { name: '退出登录' }).click()

  await login(page, 'manager')
  await page.getByRole('link', { name: '打开对比照片并复核' }).click()
  await page.getByRole('button', { name: '退回补改' }).click()
  await page.getByLabel('退回原因', { exact: true }).fill('四个边都要固定')
  await page.getByRole('button', { name: '确认退回' }).click()
  await expect(page.getByText('上次被退回')).toBeVisible()
  await page.getByRole('button', { name: '退出登录' }).click()

  await login(page, 'morning')
  await page.getByRole('link', { name: '查看退回原因并补改' }).click()
  await expect(page.getByLabel('整改说明')).toHaveValue('')
  await expect(page.getByText('本轮尚未添加照片')).toBeVisible()
  await expect(page.getByRole('img', { name: '第 1 轮整改照片' })).toBeVisible()
  await page.getByLabel('整改说明').fill('四边已固定')
  await page.locator('input[type=file]').setInputFiles(photo)
  await expect(page.getByText('本轮照片 · 未提交')).toBeVisible()
  await page.getByRole('button', { name: '提交补改，待店长复核' }).click()
  await expect(page.getByRole('img', { name: '第 2 轮整改照片' })).toBeVisible()
  await page.screenshot({ path: testInfo.outputPath('mobile-issue.png'), fullPage: true })
  await page.getByRole('button', { name: '退出登录' }).click()

  await login(page, 'manager')
  await page.getByRole('link', { name: '打开对比照片并复核' }).click()
  await page.getByRole('button', { name: '通过并关单' }).click()
  await expect(page.getByText('已关闭', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '退出登录' }).click()

  await page.setViewportSize({ width: 1280, height: 900 })
  await login(page, 'hq')
  await page.getByLabel('营业日').fill('2026-12-07')
  await expect(page.getByText('暂无检查任务', { exact: true })).toBeVisible()
  await page.getByLabel('营业日').fill(businessDate)
  await expect(page.getByRole('link', { name: /YC-0042/ })).toBeVisible()
  await page.screenshot({ path: testInfo.outputPath('hq-workspace.png'), fullPage: true })
  await page.getByRole('link', { name: /YC-0042/ }).click()
  await expect(page.locator('[data-event]')).toHaveCount(7)
  await expect(page.getByRole('button', { name: '通过并关单' })).toHaveCount(0)
  await page.getByText('第 1 轮整改（已退回）').click()
  await expect(page.getByText('第 1 轮历史整改照片', { exact: true })).toBeVisible()
  await page.getByRole('link', { name: /后门门垫固定/ }).click()
  await expect(page.getByRole('heading', { name: '北街店闭店标准检查' })).toBeVisible()
})

test('会话过期后立即登录会等待当前 CSRF 刷新', async ({ page }) => {
  let signedIn = true
  let expireOnRead = true
  let csrfReads = 0
  let allowRefresh!: () => void
  const pendingRefresh = new Promise<void>((resolve) => { allowRefresh = resolve })

  await page.route('**/api/**', async (route) => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    if (path === '/api/csrf') {
      const version = ++csrfReads
      if (!signedIn) await pendingRefresh
      return route.fulfill({ json: { token: `token-${version}`, headerName: 'X-CSRF-TOKEN' } })
    }
    if (path === '/api/session' && request.method() === 'POST') {
      expect(request.headers()['x-csrf-token']).toBe('token-2')
      signedIn = true
      return route.fulfill({ status: 204 })
    }
    if (path === '/api/session') return route.fulfill({ json: accounts.night })
    if (path === '/api/notifications/unread-count') return route.fulfill({ json: { unreadCount: 0 } })
    if (path === '/api/workspace') return route.fulfill({ json: { businessDate, stores: [], inspections: [], issues: [] } })
    if (expireOnRead) {
      expireOnRead = false
      signedIn = false
      return route.fulfill({ status: 401, json: { message: '请先登录' } })
    }
    return route.fulfill({ status: 404, json: { message: '检查单不存在' } })
  })

  await page.goto('/inspections/expired')
  await expect(page.getByRole('alert')).toContainText('登录已过期')
  await expect.poll(() => csrfReads).toBe(2)
  await page.getByLabel('账号').fill('night')
  await page.getByLabel('密码').fill('fixture-password')
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page.getByRole('button', { name: '正在登录…' })).toBeDisabled()
  allowRefresh()
  await expect(page.getByRole('button', { name: '退出登录' })).toBeVisible()
  await expect(page.getByRole('alert')).toContainText('检查单不存在')
  expect(csrfReads).toBe(3)
})

test('店长转派未结异常后可以回看原交接', async ({ page }) => {
  let issue: IssueDetail = {
    id: 'awaiting', code: 'YC-0051', title: '后门未锁', storeId: store.id, storeName: store.name, businessDate,
    status: 'AWAITING_ACCEPTANCE', assignee: accounts.night, reworkRequired: false, allowedActions: ['REASSIGN'],
    source: 'INSPECTION', area: null, inspection: { id: 'check-1', itemId: 'door', itemTitle: '检查后门' },
    found: { note: '后门门锁松动', attachmentId: null, by: accounts.night, at },
    handover: {
      id: 'handover-1', targetShiftId: 'morning', targetShiftName: '早班', done: '已通知店长', next: '联系维修',
      requestedBy: accounts.night, requestedAt: at, acceptedBy: null, acceptedAt: null,
    },
    handoverTargets: [],
    reassignmentTargets: [{ accountId: accounts.morning.id, displayName: accounts.morning.displayName, shiftId: 'morning', shiftName: '早班' }],
    attempts: [], timeline: [],
  }
  await page.route('**/api/**', async route => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    if (path === '/api/csrf') return route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'test-csrf' } })
    if (path === '/api/session') return route.fulfill({ json: accounts.manager })
    if (path === '/api/notifications/unread-count') return route.fulfill({ json: { unreadCount: 0 } })
    if (path === '/api/workspace') return route.fulfill({ json: { businessDate, stores: [store], inspections: [], issues: [issue] } })
    if (path === '/api/issues/awaiting/reassignments') {
      expect(request.headers()['x-csrf-token']).toBe('test-csrf')
      expect(request.postDataJSON()).toEqual({ accountId: accounts.morning.id, shiftId: 'morning', note: '原负责人调店' })
      issue = {
        ...issue, status: 'IN_PROGRESS', assignee: accounts.morning, allowedActions: [], reassignmentTargets: [],
        handover: issue.handover && { ...issue.handover, cancelledAt: at },
        timeline: [{ type: 'REASSIGNED', by: accounts.manager, at, note: '原负责人调店' }],
      }
    }
    return route.fulfill({ json: issue })
  })

  await page.goto('/')
  await page.getByRole('link', { name: '查看并转派' }).click()
  await page.getByRole('button', { name: '转派异常' }).click()
  await page.getByLabel('接手店员与班次').selectOption({ label: '陈涛 · 早班' })
  await page.getByLabel('转派原因').fill('原负责人调店')
  await page.getByRole('button', { name: '确认转派' }).click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await expect(page.getByText('陈涛', { exact: true })).toBeVisible()
  await expect(page.getByText(/原交接已因转派结束/)).toBeVisible()
  await expect(page.getByText('联系维修')).toBeVisible()
  await expect(page.getByText('店长转派', { exact: true })).toBeVisible()
})
