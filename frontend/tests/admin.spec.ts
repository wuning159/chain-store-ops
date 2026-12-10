import { expect, test } from '@playwright/test'
import type { AdminDirectory } from '../src/api'

const admin = { id: 'hq', displayName: '账号管理员', username: 'hq', role: 'HQ', canManage: true }
const csrf = { token: 'test-csrf', headerName: 'X-CSRF-TOKEN' }
const workspace = { businessDate: '2026-12-08', stores: [], inspections: [], issues: [] }
const temporaryPassword = 'test-temporary'

test('建店配班后只能把店员分配到本店班次', async ({ page }) => {
  const directory: AdminDirectory = {
    stores: [{ id: 'north', name: '北街店', zoneId: 'Asia/Shanghai', businessDayStart: '06:00' }],
    shifts: [{ id: 'north-night', storeId: 'north', name: '北街晚班', startsAt: '17:00', endsAt: '00:30' }],
    users: [],
  }

  await page.route('**/api/**', async (route) => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    const reply = (json: object, status = 200) => route.fulfill({ json, status })
    if (path === '/api/csrf') return reply(csrf)
    if (path === '/api/session') return reply(admin)
    if (path === '/api/workspace') return reply(workspace)
    if (path === '/api/admin') return reply(directory)
    expect(request.headers()['x-csrf-token']).toBe(csrf.token)
    const body = request.postDataJSON()
    switch (path) {
      case '/api/admin/stores':
        expect(body).toEqual({ name: '南街店', zoneId: 'Asia/Shanghai', businessDayStart: '06:00' })
        directory.stores.push({ id: 'south', ...body })
        break
      case '/api/admin/stores/south/shifts':
        expect(body).toEqual({ name: '南街晚班', startsAt: '17:00', endsAt: '00:30' })
        directory.shifts.push({ id: 'south-night', storeId: 'south', ...body })
        break
      case '/api/admin/users':
        expect(body).toEqual({
          username: 'south.night', displayName: '张宁', role: 'STAFF', storeId: 'south',
          shiftIds: ['south-night'], canManage: false, password: temporaryPassword,
        })
        directory.users.push({
          id: 'new-staff', username: body.username, displayName: body.displayName, role: body.role,
          storeId: body.storeId, shiftIds: body.shiftIds, canManage: false, enabled: true,
        })
        break
      case '/api/admin/users/new-staff':
        expect(request.method()).toBe('PUT')
        expect(body).toMatchObject({ enabled: false, storeId: 'south', shiftIds: ['south-night'] })
        return reply({ message: '该员工还有未结异常，请先转派' }, 409)
      default:
        throw new Error('Unexpected API request ' + path)
    }
    return route.fulfill({ status: 204 })
  })

  await page.goto('/')
  await page.getByRole('link', { name: '门店与账号' }).click()
  await page.getByRole('button', { name: '新增门店' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('门店名称').fill('南街店')
  await dialog.getByRole('button', { name: '保存' }).click()
  await expect(page.getByRole('row', { name: /南街店/ })).toBeVisible()
  await page.getByRole('combobox', { name: '班次所属门店' }).selectOption('south')
  await page.getByRole('button', { name: '新增班次' }).click()
  await dialog.getByLabel('班次名称').fill('南街晚班')
  await dialog.getByLabel('开始时间').fill('17:00')
  await dialog.getByLabel('结束时间').fill('00:30')
  await dialog.getByRole('button', { name: '保存' }).click()
  await expect(page.getByRole('row', { name: /南街晚班/ })).toBeVisible()

  await page.getByRole('button', { name: '新增账号' }).click()
  await dialog.getByLabel('账号', { exact: true }).fill('south.night')
  await dialog.getByLabel('姓名').fill('张宁')
  await dialog.getByLabel('临时密码').fill(temporaryPassword)
  await expect(dialog.getByRole('checkbox', { name: '北街晚班' })).toHaveCount(0)
  await dialog.getByRole('button', { name: '保存' }).click()
  await expect(dialog.getByRole('alert')).toContainText('请给启用的店员分配至少一个班次')
  await dialog.getByRole('checkbox', { name: '南街晚班' }).check()
  await dialog.getByRole('button', { name: '保存' }).click()
  await expect(page.getByRole('row', { name: /张宁/ })).toBeVisible()

  await page.getByRole('button', { name: '编辑账号 south.night' }).click()
  await dialog.getByRole('checkbox', { name: '启用账号' }).uncheck()
  await dialog.getByRole('button', { name: '保存' }).click()
  await expect(dialog.getByRole('alert')).toContainText('请先转派')
})

test('临时密码会话只能修改密码，成功后回到登录', async ({ page }) => {
  let signedIn = true
  await page.route('**/api/**', async (route) => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    if (path === '/api/csrf') return route.fulfill({ json: csrf })
    if (path === '/api/session' && signedIn) {
      return route.fulfill({ json: { ...admin, mustChangePassword: true } })
    }
    expect(path).toBe('/api/session/password')
    expect(request.headers()['x-csrf-token']).toBe(csrf.token)
    expect(request.postDataJSON()).toEqual({ currentPassword: temporaryPassword, newPassword: 'new-test-password' })
    signedIn = false
    return route.fulfill({ status: 204 })
  })

  await page.goto('/admin')
  await expect(page.getByRole('heading', { name: '修改密码' })).toBeVisible()
  await expect(page.getByRole('link', { name: '门店与账号' })).toHaveCount(0)
  await page.getByLabel('当前密码').fill(temporaryPassword)
  await page.getByLabel('新密码', { exact: true }).fill('new-test-password')
  await page.getByLabel('确认新密码').fill('different-password')
  await page.getByRole('button', { name: '保存新密码' }).click()
  await expect(page.getByRole('alert')).toContainText('两次输入的新密码不一致')
  await page.getByLabel('确认新密码').fill('new-test-password')
  await page.getByRole('button', { name: '保存新密码' }).click()
  await expect(page.getByRole('heading', { name: '登录' })).toBeVisible()
  await expect(page.getByRole('status')).toContainText('密码已修改')
  await expect(page).toHaveURL('/')
})
