import { expect, test, type Page } from '@playwright/test'
import type { Account, IssueDetail, ReassignmentTarget } from '../src/api'

const staff: Account = { id: 'night', role: 'STAFF', username: 'night', displayName: '林晓' }
const manager: Account = { id: 'manager', role: 'MANAGER', username: 'manager', displayName: '周明' }
const hq: Account = { id: 'hq', role: 'HQ', username: 'hq', displayName: '总部' }
const target: ReassignmentTarget = { accountId: staff.id, displayName: staff.displayName, shiftId: 'night-shift', shiftName: '晚班' }
const store = { id: 'north', name: '北街店' }
const businessDate = '2026-12-11'
const at = businessDate + 'T19:00:00+08:00'
const title = '冷柜渗水'
const area = '后厨'
const note = '冷柜底部持续渗水，已放置警示牌。'
const photo = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGMonrgAAAMfAaUr9mffAAAAAElFTkSuQmCC', 'base64')

async function fixture(page: Page, account: Account, targets = [target]) {
  const state = { account, attempts: [] as Record<string, string | null>[], loseResponse: false, targetsReads: 0, rejectPhoto: false }
  let issue: IssueDetail | undefined
  await page.route('**/api/**', async route => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    if (path === '/api/csrf') return route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'csrf' } })
    if (path === '/api/session') return route.fulfill({ json: state.account })
    if (path === '/api/notifications/unread-count') return route.fulfill({ json: { unreadCount: 0 } })
    if (path === '/api/workspace') return route.fulfill({ json: { businessDate, stores: [store], issues: issue ? [issue] : [], inspections: [] } })
    if (path === '/api/issues/report-targets') {
      state.targetsReads++
      return route.fulfill({ json: { storeId: store.id, targets } })
    }
    if (path === '/api/attachments') {
      expect(request.headers()['x-csrf-token']).toBe('csrf')
      return route.fulfill({ json: { id: 'photo', size: photo.length, fileName: 'photo.png', contentType: 'image/png' } })
    }
    if (path === '/api/attachments/photo/content') return route.fulfill({ body: photo, contentType: 'image/png' })
    if (path === '/api/issues/reports') {
      expect(request.method()).toBe('POST')
      expect(request.headers()['x-csrf-token']).toBe('csrf')
      const body = request.postDataJSON()
      state.attempts.push(body)
      if (state.rejectPhoto && body.attachmentId) return route.fulfill({ status: 409, json: { message: '照片已绑定' } })
      issue ??= {
        id: 'ad-hoc', code: 'YC-0072', source: 'AD_HOC', title, area, storeId: store.id, storeName: store.name, businessDate,
        status: 'IN_PROGRESS', reworkRequired: false, allowedActions: [], assignee: staff, inspection: null,
        found: { note, by: account, at, attachmentId: body.attachmentId }, handover: null, handoverTargets: [], attempts: [], timeline: [],
      }
      if (state.loseResponse && state.attempts.length === 1) return route.abort('connectionreset')
      return route.fulfill({ json: issue })
    }
    if (path === '/api/issues/ad-hoc') return route.fulfill({ json: issue })
    throw new Error('Unexpected API request ' + path)
  })
  return state
}

async function fillForm(page: Page) {
  await page.getByLabel('异常标题').fill(title)
  await page.getByLabel('发现区域').fill(area)
  await page.getByLabel('现场说明').fill(note)
}

test('店员在无计划的工作台带照片随手报，丢失响应后沿用同一次上报', async ({ page }) => {
  const state = await fixture(page, staff)
  state.loseResponse = true
  await page.addInitScript(() => Object.defineProperty(crypto, 'randomUUID', { value: undefined }))
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto('/')
  await page.getByRole('link', { name: '随手报异常' }).click()
  await fillForm(page)
  await page.getByLabel('现场照片').setInputFiles({ name: 'photo.png', mimeType: 'image/png', buffer: photo })
  await expect(page.getByText('本轮照片 · 未提交')).toBeVisible()
  await page.getByRole('button', { name: '提交上报' }).click()
  await expect(page.getByRole('alert')).toContainText('连接服务失败')
  for (const label of ['异常标题', '发现区域', '现场说明', '执行班次', '现场照片']) {
    await expect(page.getByLabel(label)).toBeDisabled()
  }
  await expect(page.getByRole('button', { name: '重新上传照片' })).toBeDisabled()
  await expect(page.getByRole('button', { name: '移除照片' })).toBeDisabled()
  await page.getByRole('button', { name: '重试确认原单' }).click()
  await expect(page.getByRole('heading', { name: title })).toBeVisible()
  await expect(page.getByText('随手报', { exact: true })).toBeVisible()
  await expect(page.getByText(area, { exact: true })).toBeVisible()
  await expect(page.getByText(note, { exact: true })).toBeVisible()
  await expect(page.locator('a[href^="/inspections/"]')).toHaveCount(0)
  await expect(page.getByRole('img', { name: '发现异常时的现场照片' })).toBeVisible()
  expect(state.attempts).toHaveLength(2)
  expect(state.attempts[1]).toEqual(state.attempts[0])
  expect(state.attempts[0]).toEqual({
    requestId: expect.stringMatching(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i),
    title, area, note, attachmentId: 'photo', accountId: staff.id, shiftId: target.shiftId,
  })
})

test('明确拒绝建单后允许改说明、移除照片并重提', async ({ page }) => {
  const state = await fixture(page, staff)
  state.rejectPhoto = true
  await page.goto('/issues/report')
  await fillForm(page)
  await page.getByLabel('现场照片').setInputFiles({ name: 'photo.png', mimeType: 'image/png', buffer: photo })
  await expect(page.getByText('本轮照片 · 未提交')).toBeVisible()
  await page.getByRole('button', { name: '提交上报' }).click()
  await expect(page.getByRole('alert')).toContainText('照片已绑定')
  await page.getByLabel('现场说明').fill('漏点在左侧排水管。')
  await page.getByRole('button', { name: '移除照片' }).click()
  await page.getByRole('button', { name: '提交上报' }).click()
  await expect(page.getByRole('heading', { name: title })).toBeVisible()
  expect(state.attempts[1]).toEqual({ ...state.attempts[0], attachmentId: null, note: '漏点在左侧排水管。' })
})

test('发单前断网可继续编辑，发单后超时以及后续确认受阻始终保留原文', async ({ page }) => {
  await fixture(page, staff)
  await page.goto('/issues/report')
  await fillForm(page)
  const submit = page.getByRole('button', { name: '提交上报' })
  await page.route('**/api/session', route => route.abort(), { times: 1 })
  await submit.click()
  await expect(page.getByRole('alert')).toContainText('连接服务失败')
  const newNote = '现场复查后发现仍有积水。'
  await page.getByLabel('现场说明').fill(newNote)
  const requests: string[] = []
  await page.route('**/api/issues/reports', async route => {
    requests.push(route.request().postData()!)
    if (requests.length === 1) return route.fulfill({ status: 504 })
    if (requests.length === 2) return route.fulfill({ contentType: 'application/json', body: '{' })
    if (requests.length === 3) return route.fulfill({ status: 403, json: { message: '安全校验失败' } })
    if (requests.length === 4) return route.fulfill({ status: 429 })
    return route.fallback()
  })
  await submit.click()
  const retry = page.getByRole('button', { name: '重试确认原单' })
  for (const message of ['服务暂时不可用', '连接服务失败', '安全校验失败', '服务暂时不可用']) {
    await expect(page.getByRole('alert')).toContainText(message)
    await expect(page.getByLabel('现场说明')).toBeDisabled()
    if (requests.length < 4) await retry.click()
  }
  await retry.click()
  await expect(page.getByRole('heading', { name: title })).toBeVisible()
  expect(requests).toHaveLength(5)
  expect(new Set(requests).size).toBe(1)
  expect(JSON.parse(requests[0]!).note).toBe(newNote)
})

test('店长选择具体店员及班次后可仅用文字上报', async ({ page }) => {
  const other = { accountId: 'morning', displayName: '陈涛', shiftId: 'early', shiftName: '早班' }
  const state = await fixture(page, manager, [other, target])
  await page.goto('/')
  await page.getByRole('link', { name: '随手报异常' }).click()
  await fillForm(page)
  await page.getByLabel('负责人和班次').selectOption({ label: '林晓 · 晚班' })
  await page.getByRole('button', { name: '提交上报' }).click()
  await expect(page.getByRole('heading', { name: title })).toBeVisible()
  expect(state.attempts[0]).toMatchObject({ title, area, note, accountId: staff.id, shiftId: target.shiftId, attachmentId: null })
})

test('无合格人选时提示配置人员，总部直达不能读取上报候选', async ({ page }) => {
  const state = await fixture(page, manager, [])
  await page.goto('/issues/report')
  await expect(page.getByRole('status')).toContainText('配置')
  await expect(page.getByRole('button', { name: '提交上报' })).toHaveCount(0)
  state.account = hq
  await page.reload()
  await expect(page.getByRole('alert')).toContainText('店员和店长')
  expect(state.targetsReads).toBe(1)
  await page.goto('/')
  await expect(page.getByRole('link', { name: '随手报异常' })).toHaveCount(0)
})

test('工作台已换账号时原上报页不能发单', async ({ page }) => {
  const state = await fixture(page, staff)
  await page.goto('/issues/report')
  await fillForm(page)
  state.account = manager
  await page.getByRole('button', { name: '提交上报' }).click()
  await expect(page.getByRole('heading', { name: '登录' })).toBeVisible()
  expect(state.attempts).toHaveLength(0)
})
