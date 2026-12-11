import { expect, test, type Page } from '@playwright/test'
import type { Account, api, InspectionDetail, IssueDetail } from '../src/api'

const businessDate = '2026-12-11'
const at = `${businessDate}T21:00:00+08:00`
const store = { id: 'north', name: '北街店' }
const night = { id: 'staff-night', username: 'night', displayName: '夜班员工', role: 'STAFF' } satisfies Account
const morning = { id: 'staff-morning', username: 'morning', displayName: '早班员工', role: 'STAFF' } satisfies Account
const saved = '草稿已保存到此设备'

function inspection(id: string): InspectionDetail {
  return {
    id, storeId: store.id, storeName: store.name, businessDate, shiftName: '晚班',
    title: '晚班闭店检查', inspectionType: 'CLOSING', dueAt: at, status: 'PENDING', submittedAt: null,
    allowedActions: ['SUBMIT'], items: [{
      id: 'mat', title: '后门门垫', area: '后门通道', createsIssue: true, requiresPhotoOnFailure: true,
      result: null, note: null, issueId: null, attachmentId: null,
    }],
  }
}

async function fixture(page: Page, submit?: (detail: InspectionDetail, items: Parameters<typeof api.submitInspection>[1]['items']) => void) {
  const primary = inspection('check-1')
  const second = inspection('check-2')
  const issue: IssueDetail = {
    id: 'fix-1', code: 'YC-0042', title: '后门门垫异常', storeId: store.id, storeName: store.name, businessDate,
    status: 'IN_PROGRESS', assignee: night, allowedActions: ['SUBMIT_FIX'], reworkRequired: false,
    source: 'INSPECTION', area: null, inspection: { id: primary.id, itemId: 'mat', itemTitle: '后门门垫' },
    found: { note: '边缘翘起', at, attachmentId: null, by: night }, handover: null, handoverTargets: [], attempts: [], timeline: [],
  }
  const uploads: { id: string; name: string; type: string; bytes: Buffer }[] = []
  const state = { account: night as Account, failUpload: false, failSubmit: false, submitCalls: 0, holdSubmit: Promise.resolve() }

  await page.route('**/api/**', async route => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    const reply = (json: object, status = 200) => route.fulfill({ status, json })
    if (path === '/api/csrf') return reply({ token: 'test-csrf', headerName: 'X-CSRF-TOKEN' })
    if (path === '/api/session') return reply(state.account)
    if (path === '/api/notifications/unread-count') return reply({ unreadCount: 0 })
    if (path === '/api/workspace') return reply({ businessDate, stores: [store], inspections: [primary], issues: [issue] })
    if (path === `/api/inspections/${primary.id}`) return reply(primary)
    if (path === `/api/inspections/${second.id}`) return reply(second)
    if (path === `/api/issues/${issue.id}`) return reply(issue)
    if (path === '/api/attachments' && request.method() === 'POST') {
      expect(request.headers()['x-csrf-token']).toBe('test-csrf')
      const form = await new Request(request.url(), {
        method: 'POST', headers: { 'content-type': request.headers()['content-type']! },
        body: Uint8Array.from(request.postDataBuffer()!),
      }).formData()
      expect(form.get('storeId')).toBe(store.id)
      const file = form.get('file')
      if (!(file instanceof File)) throw new Error('上传请求缺少照片文件')
      uploads.push({ id: `photo-${uploads.length + 1}`, name: file.name, type: file.type, bytes: Buffer.from(await file.arrayBuffer()) })
      if (state.failUpload) return reply({ message: '照片暂时无法上传' }, 503)
      return reply({ id: uploads.at(-1)!.id, fileName: file.name, contentType: file.type, size: file.size })
    }
    if (path.endsWith('/content')) {
      const photo = uploads.find(({ id }) => path === `/api/attachments/${id}/content`)
      if (photo) return route.fulfill({ contentType: photo.type, body: photo.bytes })
    }
    if (path === `/api/inspections/${primary.id}/submit`) {
      state.submitCalls++
      await state.holdSubmit
      if (state.failSubmit) return reply({ message: '提交失败' }, 503)
      const { items } = request.postDataJSON()
      if (submit) submit(primary, items)
      else {
        const [item] = items
        expect(item).toEqual({ itemId: 'mat', result: 'FAIL', note: '门垫边缘翘起', attachmentId: 'photo-1' })
        Object.assign(primary.items[0]!, item)
      }
      Object.assign(primary, { allowedActions: [], status: 'SUBMITTED', submittedAt: at })
      return reply(primary)
    }
    throw new Error('Unexpected API request ' + path)
  })
  return { primary, state, uploads }
}

async function photo(page: Page, mimeType = 'image/png', width = 16, height = 16) {
  const dataUrl = await page.evaluate(({ mimeType, width, height }) => {
    const canvas = document.createElement('canvas')
    canvas.width = width
    canvas.height = height
    const context = canvas.getContext('2d')!
    const pixels = context.createImageData(width, height)
    let seed = 37
    for (let offset = 0; offset < pixels.data.length; offset += 4) {
      seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0
      pixels.data[offset] = seed >>> 24
      pixels.data[offset + 1] = (seed >>> 16) & 255
      pixels.data[offset + 2] = (seed >>> 8) & 255
      pixels.data[offset + 3] = 255
    }
    context.putImageData(pixels, 0, 0)
    return canvas.toDataURL(mimeType)
  }, { mimeType, width, height })
  expect(dataUrl.startsWith(`data:${mimeType};base64,`)).toBe(true)
  return { name: `photo.${mimeType.split('/')[1]}`, mimeType, buffer: Buffer.from(dataUrl.split(',')[1]!, 'base64') }
}

async function enterFailure(page: Page, note: string) {
  await page.getByRole('radio', { name: '异常', exact: true }).check()
  await page.getByLabel('异常情况说明').fill(note)
  await expect(page.getByText(saved, { exact: true })).toBeVisible()
}

test('断网选图和填写后刷新可恢复，联网上传后附件 ID 随草稿恢复', async ({ page, context }) => {
  const { state, uploads } = await fixture(page)
  await page.goto('/inspections/check-1')
  const selected = await photo(page)
  const note = page.getByLabel('异常情况说明')
  const upload = page.getByRole('button', { name: '上传照片', exact: true })

  await expect(page.getByRole('radio', { name: '异常', exact: true })).toBeEnabled()
  await context.setOffline(true)
  try {
    await enterFailure(page, '门垫边缘翘起')
    await page.locator('input[type=file]').setInputFiles(selected)
    await expect(page.getByText('照片待上传', { exact: true })).toBeVisible()
    await expect(page.getByText(saved, { exact: true })).toBeVisible()
    expect(uploads).toHaveLength(0)
    await page.reload({ timeout: 5_000 }).catch(() => {})
  } finally {
    await context.setOffline(false)
  }

  await page.goto('/inspections/check-1')
  await expect(note).toHaveValue('门垫边缘翘起')
  await expect(page.getByRole('radio', { name: '异常', exact: true })).toBeChecked()
  await expect(upload).toBeVisible()
  await upload.click()
  await expect(page.getByRole('button', { name: '重新上传照片', exact: true })).toBeVisible()
  await expect(page.getByText(saved, { exact: true })).toBeVisible()
  expect(uploads[0]?.bytes.equals(selected.buffer)).toBe(true)

  await page.getByRole('link', { name: /返回工作台/ }).click()
  await page.getByRole('link', { name: '开始闭店检查' }).click()
  await page.reload()
  await expect(note).toHaveValue('门垫边缘翘起')
  await expect(page.getByRole('button', { name: '重新上传照片', exact: true })).toBeVisible()
  await page.getByRole('button', { name: '提交闭店检查' }).click()
  await expect(page.getByText('已提交', { exact: true })).toBeVisible()
  expect(state.submitCalls).toBe(1)
  expect(uploads).toHaveLength(1)
})

test('填报数值边界和不适用原因，恢复草稿后保留原读数与历史结果', async ({ page }) => {
  const { primary, state } = await fixture(page, (detail, items) => {
    expect(items).toEqual([
      { itemId: 'freezer', reading: '-17.999', note: '复测仍高于上限', attachmentId: 'photo-1' },
      { itemId: 'fridge', result: 'NOT_APPLICABLE', note: '本班停用此冷柜', attachmentId: null },
      { itemId: 'cooler', reading: '8', note: null, attachmentId: null },
    ])
    Object.assign(detail.items[0]!, items[0], { result: 'FAIL' })
    Object.assign(detail.items[1]!, items[1])
    Object.assign(detail.items[2]!, items[2], { result: 'PASS' })
  })
  const item = {
    ...primary.items[0]!, inputType: 'NUMERIC' as const, reading: null, unit: '°C', minValue: '-25', maxValue: '-18',
  }
  primary.items = [
    { ...item, id: 'freezer', title: '冷冻柜温度' },
    { ...item, id: 'fridge', title: '备用冷柜温度', allowNotApplicable: true },
    { ...item, id: 'cooler', title: '冷藏柜温度', minValue: null, maxValue: '8' },
  ]
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto('/inspections/check-1')
  const freezer = page.getByRole('article').filter({ hasText: '冷冻柜温度' })
  const fridge = page.getByRole('article').filter({ hasText: '备用冷柜温度' })
  const cooler = page.getByRole('article').filter({ hasText: '冷藏柜温度' })
  const reading = freezer.getByLabel('读数（°C）')
  const notApplicable = fridge.getByRole('checkbox', { name: '不适用', exact: true })
  const reason = fridge.getByLabel('不适用原因')
  const submit = page.getByRole('button', { name: '提交闭店检查' })
  await expect(freezer.getByText('合格范围 -25 至 -18 °C')).toBeVisible()
  await expect(freezer.getByRole('checkbox')).toHaveCount(0)
  await reading.fill('-18')
  await expect(freezer.getByText('在合格范围内')).toBeVisible()
  await expect(freezer.getByLabel('异常情况说明')).toHaveCount(0)
  await reading.fill('-17.9999')
  await submit.click()
  await expect(freezer.getByText(/读数最多 9 位整数和 3 位小数/)).toBeVisible()
  await reading.fill('-17.999')
  await expect(freezer.getByText('超出合格范围')).toBeVisible()
  await freezer.getByLabel('异常情况说明').fill('复测仍高于上限')

  await fridge.getByLabel('读数（°C）').fill('-17')
  await fridge.getByLabel('异常情况说明').fill('异常备注与不适用原因独立')
  await notApplicable.check()
  await expect(reason).toHaveValue('')
  await reason.fill('本班停用此冷柜')
  await cooler.getByLabel('读数（°C）').fill('8')
  await expect(cooler.getByText('合格范围 ≤ 8 °C')).toBeVisible()
  await expect(page.getByText(saved, { exact: true })).toBeVisible()
  await page.reload()
  await expect(reading).toHaveValue('-17.999')
  await expect(notApplicable).toBeChecked()
  await expect(reason).toHaveValue('本班停用此冷柜')
  await expect(fridge.getByLabel('读数（°C）')).toHaveCount(0)
  await expect(fridge.getByLabel('异常情况说明')).toHaveCount(0)

  await submit.click()
  await expect(freezer.getByText('冷冻柜温度 · 请上传现场照片。')).toBeVisible()
  expect(state.submitCalls).toBe(0)
  await freezer.locator('input[type=file]').setInputFiles(await photo(page))
  await expect(freezer.getByRole('button', { name: '重新上传照片', exact: true })).toBeVisible()
  await submit.click()
  await expect(page.getByText('已提交', { exact: true })).toBeVisible()
  await expect(freezer.getByText('原读数 -17.999 °C')).toBeVisible()
  await expect(fridge.getByText('不适用原因 本班停用此冷柜')).toBeVisible()
})

test('草稿按账号、门店和检查单隔离，失去填报权限时不显示草稿', async ({ page }) => {
  const { primary, state } = await fixture(page)
  await page.goto('/inspections/check-1')
  await enterFailure(page, '仅夜班北街店草稿')
  const abnormal = page.getByRole('radio', { name: '异常', exact: true })
  const note = page.getByLabel('异常情况说明')

  await page.goto('/inspections/check-2')
  await expect(abnormal).toBeEnabled()
  await expect(abnormal).not.toBeChecked()
  await page.goto('/inspections/check-1')
  await expect(note).toHaveValue('仅夜班北街店草稿')
  state.account = morning
  await page.reload()
  await expect(abnormal).toBeEnabled()
  await expect(abnormal).not.toBeChecked()
  await enterFailure(page, '早班自己的草稿')

  state.account = night
  primary.storeId = 'south'
  await page.reload()
  await expect(abnormal).toBeEnabled()
  await expect(abnormal).not.toBeChecked()
  primary.storeId = store.id
  primary.allowedActions = []
  await page.reload()
  await expect(page.getByRole('heading', { name: primary.title })).toBeVisible()
  await expect(abnormal).toHaveCount(0)
  await expect(page.getByText('仅夜班北街店草稿')).toHaveCount(0)
  primary.allowedActions = ['SUBMIT']
  await page.reload()
  await expect(note).toHaveValue('仅夜班北街店草稿')
})

test('另一页切换会话后，原页不能用新账号上传照片或提交草稿', async ({ page }) => {
  const { state, uploads } = await fixture(page)
  await page.goto('/inspections/check-1')
  const selected = await photo(page)
  await enterFailure(page, '门垫边缘翘起')
  await page.locator('input[type=file]').setInputFiles(selected)
  await expect(page.getByRole('button', { name: '重新上传照片', exact: true })).toBeVisible()
  await expect(page.getByText(saved, { exact: true })).toBeVisible()

  state.account = morning
  await page.getByRole('button', { name: '提交闭店检查' }).click()
  await expect(page.getByText('登录已过期，请重新登录。')).toBeVisible()
  expect(state.submitCalls).toBe(0)
  expect(uploads).toHaveLength(1)

  state.account = night
  await page.reload()
  await expect(page.getByLabel('异常情况说明')).toHaveValue('门垫边缘翘起')
  await expect(page.getByRole('button', { name: '重新上传照片', exact: true })).toBeVisible()
  state.account = morning
  await page.locator('input[type=file]').setInputFiles(selected)
  await expect(page.getByText('登录已过期，请重新登录。')).toBeVisible()
  expect(uploads).toHaveLength(1)
})

test('照片上传可以重试，提交失败保留草稿，成功后清除且同次提交不重复', async ({ page }) => {
  const { primary, state, uploads } = await fixture(page)
  await page.goto('/inspections/check-1')
  await enterFailure(page, '门垫边缘翘起')
  const selected = await photo(page, 'image/webp')
  state.failUpload = true
  await page.locator('input[type=file]').setInputFiles(selected)
  await expect(page.getByRole('alert')).toBeVisible()
  await expect(page.getByText(saved, { exact: true })).toBeVisible()
  await page.reload()
  await expect(page.getByLabel('异常情况说明')).toHaveValue('门垫边缘翘起')
  await expect(page.getByText('照片待上传', { exact: true })).toBeVisible()
  state.failUpload = false
  uploads.length = 0
  await page.getByRole('button', { name: '上传照片', exact: true }).click()
  await expect(page.getByRole('button', { name: '重新上传照片', exact: true })).toBeVisible()
  expect(uploads[0]?.bytes.equals(selected.buffer)).toBe(true)
  await expect(page.getByText(saved, { exact: true })).toBeVisible()

  const submit = page.getByRole('button', { name: '提交闭店检查' })
  state.failSubmit = true
  await submit.click()
  await expect(page.getByRole('alert')).toBeVisible()
  await page.reload()
  await expect(page.getByLabel('异常情况说明')).toHaveValue('门垫边缘翘起')
  await expect(page.getByRole('button', { name: '重新上传照片', exact: true })).toBeVisible()

  state.failSubmit = false
  const request = Promise.withResolvers<void>()
  state.holdSubmit = request.promise
  await submit.click()
  await expect(page.getByRole('button', { name: '正在提交…' })).toBeDisabled()
  await page.locator('form.inspection-form').evaluate((form: HTMLFormElement) => form.requestSubmit())
  request.resolve()
  await expect(page.getByText('已提交', { exact: true })).toBeVisible()
  expect(state.submitCalls).toBe(2)
  Object.assign(primary, inspection(primary.id))
  await page.reload()
  const abnormal = page.getByRole('radio', { name: '异常', exact: true })
  await expect(abnormal).toBeEnabled()
  await expect(abnormal).not.toBeChecked()
  await expect(page.getByText(saved, { exact: true })).toHaveCount(0)
})

test('整改照片上传会压缩真实大图，失败更换保留原先已上传的照片', async ({ page }) => {
  const { state, uploads } = await fixture(page)
  await page.goto('/issues/fix-1')
  const picker = page.locator('input[type=file]')
  const large = await photo(page, 'image/png', 2300, 1200)
  expect(large.buffer.length).toBeGreaterThan(2 * 1024 * 1024)
  await picker.setInputFiles(large)
  await expect(page.getByRole('button', { name: '移除照片' })).toBeVisible()
  const compressed = uploads[0]!
  expect(compressed.type).toBe('image/jpeg')
  expect(compressed.bytes.length).toBeLessThanOrEqual(2 * 1024 * 1024)
  const dimensions = await page.evaluate(async ({ base64, type }) => {
    const blob = new Blob([Uint8Array.from(atob(base64), (byte) => byte.charCodeAt(0))], { type })
    const bitmap = await createImageBitmap(blob)
    const size = { width: bitmap.width, height: bitmap.height }
    bitmap.close()
    return size
  }, { base64: compressed.bytes.toString('base64'), type: compressed.type })
  expect(dimensions.width).toBe(1920)
  expect(dimensions.height).toBeCloseTo(1200 * 1920 / 2300, 0)

  await picker.setInputFiles({ name: 'broken.png', mimeType: 'image/png', buffer: large.buffer.subarray(0, 24) })
  await expect(page.getByRole('alert')).toContainText(/图片|照片/)
  expect(uploads).toHaveLength(1)
  await picker.setInputFiles({ name: 'file.gif', mimeType: 'image/gif', buffer: Buffer.from('GIF89a') })
  await expect(page.getByRole('alert')).toContainText(/JPEG|PNG|WebP|格式/)
  expect(uploads).toHaveLength(1)
  const small = await photo(page, 'image/jpeg')
  state.failUpload = true
  await picker.setInputFiles(small)
  await expect(page.getByRole('alert')).toContainText('已保留原先选中的照片')
  expect(uploads[1]?.bytes.equals(small.buffer)).toBe(true)
  const current = page.getByRole('link', { name: '在新标签页查看本轮照片 · 未提交' })
  await expect(current).toHaveAttribute('href', '/api/attachments/photo-1/content')
  await page.getByRole('button', { name: '移除照片' }).click()
  await expect(current).toHaveCount(0)
})

test('超过保留期限的检查草稿不恢复', async ({ page }) => {
  await fixture(page)
  const now = Date.now()
  await page.clock.setFixedTime(now)
  await page.goto('/inspections/check-1')
  await enterFailure(page, '只保留七日')
  await page.clock.setFixedTime(now + 7 * 24 * 60 * 60 * 1000 + 1)
  await page.reload()
  const abnormal = page.getByRole('radio', { name: '异常', exact: true })
  await expect(abnormal).toBeEnabled()
  await expect(abnormal).not.toBeChecked()
  await expect(page.getByText(saved, { exact: true })).toHaveCount(0)
})

test('IndexedDB 被拒绝时提示保存失败，当前检查还可以填写', async ({ page }) => {
  await fixture(page)
  await page.addInitScript(() => {
    IDBFactory.prototype.open = () => { throw new DOMException('Blocked', 'SecurityError') }
  })
  await page.goto('/inspections/check-1')
  await page.getByRole('radio', { name: '异常', exact: true }).check()
  await page.getByLabel('异常情况说明').fill('当前输入仍可使用')
  await expect(page.getByText(/草稿.*(?:无法|失败|未能)|无法.*草稿/)).toBeVisible()
  await expect(page.getByLabel('异常情况说明')).toHaveValue('当前输入仍可使用')
})
