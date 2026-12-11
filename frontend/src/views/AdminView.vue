<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { api, messageFor, type AdminDirectory, type AdminShift, type AdminStore, type AdminUser, type Role, type StoreGroup } from '../api'

type Editor = 'store' | 'group' | 'shift' | 'user' | 'password'

const emit = defineEmits<{ changed: [] }>()
const roleNames: Record<Role, string> = { HQ: '总部', MANAGER: '店长', STAFF: '店员', SUPERVISOR: '区域督导' }
const MAX_GROUP_NAME_LENGTH = 100
const directory = ref<AdminDirectory>()
const selectedStoreId = ref('')
const loading = ref(false)
const saving = ref(false)
const loadError = ref('')
const saveError = ref('')
const feedback = ref('')
const dialog = ref<HTMLDialogElement>()
const editor = ref<Editor>('store')
const editingId = ref<string>()
const storeForm = ref({ name: '', zoneId: 'Asia/Shanghai', businessDayStart: '06:00' })
const groupForm = ref({ name: '', storeIds: [] as string[] })
const shiftForm = ref({ name: '', startsAt: '', endsAt: '' })
const userForm = ref({ username: '', displayName: '', role: 'STAFF' as Role, storeId: '', groupId: '', shiftIds: [] as string[], enabled: true, canManage: false })
const temporaryPassword = ref('')

const activeStore = computed(() => directory.value?.stores.find(store => store.id === selectedStoreId.value))
const activeShifts = computed(() => directory.value?.shifts.filter(shift => shift.storeId === selectedStoreId.value) ?? [])
const memberShifts = computed(() => directory.value?.shifts.filter(shift => shift.storeId === userForm.value.storeId) ?? [])
const groups = computed(() => directory.value?.groups ?? [])
const groupByStore = computed(() => new Map(groups.value.flatMap(group => group.storeIds.map(id => [id, group] as const))))
const dialogTitle = computed(() => {
  if (editor.value === 'password') return '重置密码'
  const nouns = { store: '门店', group: '片区', shift: '班次', user: '账号' }
  return (editingId.value ? '编辑' : '新增') + nouns[editor.value]
})

function storeName(id: string | null) {
  return directory.value?.stores.find(store => store.id === id)?.name ?? '—'
}

function shiftNames(ids: string[]) {
  return directory.value?.shifts.filter(shift => ids.includes(shift.id)).map(shift => shift.name).join('、') || '—'
}

function groupName(id: string | null | undefined) {
  return groups.value.find(group => group.id === id)?.name ?? '—'
}

function localTime(value: string) {
  return value.replace(/^(\d{2}:\d{2}):00$/, '$1')
}

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    directory.value = await api.directory()
    if (!activeStore.value) selectedStoreId.value = directory.value.stores[0]?.id ?? ''
  } catch (error) {
    loadError.value = messageFor(error)
  } finally {
    loading.value = false
  }
}

async function open(mode: Editor, id?: string) {
  editor.value = mode
  editingId.value = id
  saveError.value = ''
  feedback.value = ''
  temporaryPassword.value = ''
  await nextTick()
  dialog.value?.showModal()
}

function editStore(store?: AdminStore) {
  storeForm.value = store
    ? { name: store.name, zoneId: store.zoneId, businessDayStart: localTime(store.businessDayStart) }
    : { name: '', zoneId: 'Asia/Shanghai', businessDayStart: '06:00' }
  void open('store', store?.id)
}

function editGroup(group?: StoreGroup) {
  groupForm.value = group ? { name: group.name, storeIds: [...group.storeIds] } : { name: '', storeIds: [] }
  void open('group', group?.id)
}

function otherGroup(storeId: string) {
  const group = groupByStore.value.get(storeId)
  return group?.id === editingId.value ? undefined : group
}

function editShift(shift?: AdminShift) {
  shiftForm.value = shift
    ? { name: shift.name, startsAt: localTime(shift.startsAt), endsAt: localTime(shift.endsAt) }
    : { name: '', startsAt: '', endsAt: '' }
  void open('shift', shift?.id)
}

function editUser(user?: AdminUser) {
  userForm.value = user
    ? { ...user, storeId: user.storeId ?? '', groupId: user.groupId ?? '', shiftIds: [...user.shiftIds] }
    : { username: '', displayName: '', role: activeStore.value ? 'STAFF' : 'HQ', storeId: selectedStoreId.value,
      groupId: '', shiftIds: [], enabled: true, canManage: false }
  void open('user', user?.id)
}

function resetUserPassword(user: AdminUser) {
  userForm.value.username = user.username
  void open('password', user.id)
}

function resetRoleAssignment() {
  userForm.value.shiftIds = []
  if (userForm.value.role !== 'SUPERVISOR') userForm.value.groupId = ''
  if (userForm.value.role !== 'HQ') userForm.value.canManage = false
}

async function save() {
  if (saving.value) return
  const id = editingId.value
  saveError.value = ''
  if (editor.value === 'user' && userForm.value.enabled && userForm.value.role === 'STAFF' && !userForm.value.shiftIds.length) {
    saveError.value = '请给启用的店员分配至少一个班次。'
    return
  }
  if (editor.value === 'password' || (editor.value === 'user' && !id)) {
    if (new TextEncoder().encode(temporaryPassword.value).length > 72) {
      saveError.value = '临时密码不能超过 72 个字节。'
      return
    }
  }
  saving.value = true
  try {
    switch (editor.value) {
      case 'store':
        await api.saveStore(id, storeForm.value)
        break
      case 'group':
        await api.saveStoreGroup(id, groupForm.value)
        break
      case 'shift':
        await api.saveShift(selectedStoreId.value, id, shiftForm.value)
        break
      case 'user': {
        const { displayName, role, storeId, groupId, shiftIds, enabled, canManage, username } = userForm.value
        const member = {
          displayName, role,
          storeId: role === 'STAFF' || role === 'MANAGER' ? storeId : null,
          shiftIds: role === 'STAFF' ? shiftIds : [],
          canManage: role === 'HQ' && canManage,
          ...(role === 'SUPERVISOR' ? { groupId } : {}),
        }
        if (id) await api.updateUser(id, { ...member, enabled })
        else await api.createUser({ ...member, username, password: temporaryPassword.value })
        break
      }
      case 'password':
        if (id) await api.resetPassword(id, temporaryPassword.value)
        break
    }
    feedback.value = editor.value === 'password' ? '密码已重置。' : '已保存。'
    dialog.value?.close()
    emit('changed')
    await load()
  } catch (error) {
    saveError.value = messageFor(error)
  } finally {
    saving.value = false
  }
}

function preventCancelWhileSaving(event: Event) {
  if (saving.value) event.preventDefault()
}

onMounted(load)
</script>

<template>
  <div class="admin-view">
    <header class="page-heading">
      <h1>门店与账号</h1>
    </header>
    <div v-if="loadError" class="notice error" role="alert">
      <p>{{ loadError }}</p>
      <button class="btn" type="button" :disabled="loading" @click="load">重新读取</button>
    </div>
    <p v-if="loading" class="notice" role="status">正在读取门店与账号…</p>
    <p v-else-if="feedback" class="notice" role="status">{{ feedback }}</p>

    <template v-if="directory">
      <section class="surface admin-panel" aria-labelledby="store-list-title">
        <div class="admin-heading">
          <h2 id="store-list-title">门店</h2>
          <button class="btn primary" type="button" :disabled="loading" @click="editStore()">新增门店</button>
        </div>
        <div v-if="directory.stores.length" class="table-wrap" role="region" aria-label="门店列表" tabindex="0">
          <table>
            <thead><tr><th scope="col">门店</th><th scope="col">片区</th><th scope="col">时区</th><th scope="col">营业日切换</th><th scope="col">操作</th></tr></thead>
            <tbody>
              <tr v-for="store in directory.stores" :key="store.id">
                <th scope="row">{{ store.name }}</th>
                <td>{{ groupByStore.get(store.id)?.name ?? '未归组' }}</td>
                <td>{{ store.zoneId }}</td>
                <td class="mono">{{ localTime(store.businessDayStart) }}</td>
                <td class="row-actions">
                  <button class="btn" type="button" :disabled="loading" :aria-label="'编辑门店 ' + store.name" @click="editStore(store)">编辑</button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-else class="empty">尚未添加门店。</p>
      </section>

      <section class="surface admin-panel" aria-labelledby="group-list-title">
        <div class="admin-heading">
          <h2 id="group-list-title">片区</h2>
          <button class="btn primary" type="button" :disabled="loading" @click="editGroup()">新增片区</button>
        </div>
        <div v-if="groups.length" class="table-wrap" role="region" aria-label="片区列表" tabindex="0">
          <table>
            <thead><tr><th scope="col">片区</th><th scope="col">所属门店</th><th scope="col">操作</th></tr></thead>
            <tbody>
              <tr v-for="group in groups" :key="group.id">
                <th scope="row">{{ group.name }}</th>
                <td>{{ group.storeIds.map(storeName).join('、') || '暂无门店' }}</td>
                <td><button type="button" class="btn" :disabled="loading" :aria-label="'编辑片区 ' + group.name" @click="editGroup(group)">编辑</button></td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-else class="empty">尚未创建片区。</p>
      </section>

      <section v-if="activeStore" class="surface admin-panel" aria-labelledby="shift-list-title">
        <div class="admin-heading">
          <h2 id="shift-list-title">班次</h2>
          <div class="row-actions">
            <select v-model="selectedStoreId" aria-label="班次所属门店" :disabled="loading">
              <option v-for="store in directory.stores" :key="store.id" :value="store.id">{{ store.name }}</option>
            </select>
            <button class="btn primary" type="button" :disabled="loading" @click="editShift()">新增班次</button>
          </div>
        </div>
        <div v-if="activeShifts.length" class="table-wrap" role="region" aria-label="班次列表" tabindex="0">
          <table>
            <thead><tr><th scope="col">班次</th><th scope="col">开始</th><th scope="col">结束</th><th scope="col">操作</th></tr></thead>
            <tbody>
              <tr v-for="shift in activeShifts" :key="shift.id">
                <th scope="row">{{ shift.name }}</th>
                <td class="mono">{{ localTime(shift.startsAt) }}</td>
                <td class="mono">{{ localTime(shift.endsAt) }}</td>
                <td><button class="btn" type="button" :disabled="loading" :aria-label="'编辑班次 ' + shift.name" @click="editShift(shift)">编辑</button></td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-else class="empty">本店尚未配置班次。</p>
      </section>

      <section class="surface admin-panel" aria-labelledby="user-list-title">
        <div class="admin-heading">
          <h2 id="user-list-title">账号</h2>
          <button class="btn primary" type="button" :disabled="loading" @click="editUser()">新增账号</button>
        </div>
        <div v-if="directory.users.length" class="table-wrap" role="region" aria-label="账号列表" tabindex="0">
          <table>
            <thead><tr><th scope="col">姓名与账号</th><th scope="col">角色</th><th scope="col">门店或片区</th><th scope="col">班次</th><th scope="col">状态</th><th scope="col">操作</th></tr></thead>
            <tbody>
              <tr v-for="user in directory.users" :key="user.id">
                <th scope="row">{{ user.displayName }}<small class="mono account-name">{{ user.username }}</small></th>
                <td>{{ roleNames[user.role] }} <span v-if="user.canManage" class="badge">账号管理员</span></td>
                <td>{{ user.role === 'SUPERVISOR' ? groupName(user.groupId) : storeName(user.storeId) }}</td>
                <td>{{ shiftNames(user.shiftIds) }}</td>
                <td><span class="badge" :class="{ active: user.enabled }">{{ user.enabled ? '启用' : '停用' }}</span></td>
                <td>
                  <div class="row-actions">
                    <button class="btn" type="button" :disabled="loading" :aria-label="'编辑账号 ' + user.username" @click="editUser(user)">编辑</button>
                    <button class="btn" type="button" :disabled="loading" :aria-label="'重置密码 ' + user.username" @click="resetUserPassword(user)">重置密码</button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-else class="empty">尚未添加账号。</p>
      </section>
    </template>

    <dialog ref="dialog" class="surface admin-dialog" aria-labelledby="admin-dialog-title" @cancel="preventCancelWhileSaving" @close="temporaryPassword = ''">
      <form @submit.prevent="save">
        <h2 id="admin-dialog-title">{{ dialogTitle }}</h2>
        <fieldset class="admin-fields" :disabled="saving">
          <template v-if="editor === 'store'">
            <label for="admin-store-name">门店名称</label>
            <input id="admin-store-name" v-model.trim="storeForm.name" required>
            <label for="admin-store-zone">时区</label>
            <input id="admin-store-zone" v-model.trim="storeForm.zoneId" required placeholder="Asia/Shanghai">
            <label for="admin-business-start">营业日切换时间</label>
            <input id="admin-business-start" v-model="storeForm.businessDayStart" required type="time" step="1">
          </template>
          <template v-else-if="editor === 'group'">
            <label for="admin-group-name">片区名称</label>
            <input id="admin-group-name" v-model.trim="groupForm.name" :maxlength="MAX_GROUP_NAME_LENGTH" required>
            <fieldset class="member-shifts">
              <legend>片区门店</legend>
              <p v-if="!directory?.stores.length" class="field-hint">尚未添加门店。</p>
              <label v-for="store in directory?.stores" :key="store.id" class="checkbox-row">
                <input v-model="groupForm.storeIds" type="checkbox" :value="store.id" :disabled="!!otherGroup(store.id)">
                {{ store.name }}<small v-if="otherGroup(store.id)">已归属{{ otherGroup(store.id)?.name }}</small>
              </label>
            </fieldset>
            <p class="field-hint">取消勾选会将门店移出该片区。</p>
          </template>
          <template v-else-if="editor === 'shift'">
            <p class="field-hint">{{ activeStore?.name }}</p>
            <label for="admin-shift-name">班次名称</label>
            <input id="admin-shift-name" v-model.trim="shiftForm.name" required>
            <label for="admin-shift-start">开始时间</label>
            <input id="admin-shift-start" v-model="shiftForm.startsAt" required type="time" step="1">
            <label for="admin-shift-end">结束时间</label>
            <input id="admin-shift-end" v-model="shiftForm.endsAt" required type="time" step="1">
            <p class="field-hint">结束时间早于开始时间时，班次跨午夜。</p>
          </template>
          <template v-else-if="editor === 'user'">
            <label for="admin-username">账号</label>
            <input id="admin-username" v-model.trim="userForm.username" required :readonly="!!editingId"
              autocomplete="off" pattern="[A-Za-z0-9_.\-]{3,40}" title="3–40 个字母、数字、点、下划线或连字符">
            <label for="admin-display-name">姓名</label>
            <input id="admin-display-name" v-model.trim="userForm.displayName" required>
            <label for="admin-role">角色</label>
            <select id="admin-role" v-model="userForm.role" @change="resetRoleAssignment">
              <option v-for="(label, role) in roleNames" :key="role" :value="role">{{ label }}</option>
            </select>
            <template v-if="userForm.role === 'MANAGER' || userForm.role === 'STAFF'">
              <label for="admin-member-store">所属门店</label>
              <select id="admin-member-store" v-model="userForm.storeId" required @change="userForm.shiftIds = []">
                <option disabled value="">选择门店</option>
                <option v-for="store in directory?.stores" :key="store.id" :value="store.id">{{ store.name }}</option>
              </select>
            </template>
            <template v-else-if="userForm.role === 'SUPERVISOR'">
              <label for="admin-member-group">所属片区</label>
              <select id="admin-member-group" v-model="userForm.groupId" required>
                <option disabled value="">选择片区</option>
                <option v-for="group in groups" :key="group.id" :value="group.id">{{ group.name }}</option>
              </select>
              <p v-if="!groups.length" class="field-hint">请先新增片区。</p>
            </template>
            <fieldset v-if="userForm.role === 'STAFF'" class="member-shifts">
              <legend>分配班次</legend>
              <p v-if="!memberShifts.length" class="field-hint">所选门店暂无班次。</p>
              <label v-for="shift in memberShifts" :key="shift.id" class="checkbox-row">
                <input v-model="userForm.shiftIds" type="checkbox" :value="shift.id"> {{ shift.name }}
              </label>
            </fieldset>
            <label v-if="userForm.role === 'HQ'" class="checkbox-row"><input v-model="userForm.canManage" type="checkbox"> 可以管理门店与账号</label>
            <label v-if="editingId" class="checkbox-row"><input v-model="userForm.enabled" type="checkbox"> 启用账号</label>
          </template>
          <p v-else class="field-hint">重置 {{ userForm.username }} 的密码后，原会话将失效。</p>
          <template v-if="editor === 'password' || (editor === 'user' && !editingId)">
            <label for="admin-temp-password">临时密码</label>
            <input id="admin-temp-password" v-model="temporaryPassword" type="password" autocomplete="new-password" minlength="10" required>
            <p class="field-hint">至少 10 个字符。账号持有人使用临时密码登录后需要修改密码。</p>
          </template>
        </fieldset>
        <p v-if="saveError" class="notice error" role="alert">{{ saveError }}</p>
        <div class="row-actions dialog-actions">
          <button class="btn" type="button" :disabled="saving" @click="dialog?.close()">取消</button>
          <button class="btn primary" type="submit" :disabled="saving">{{ saving ? '正在保存…' : '保存' }}</button>
        </div>
      </form>
    </dialog>
  </div>
</template>

<style scoped>
.admin-view { display: grid; gap: 14px; }
.admin-view .page-heading, .admin-view .notice { margin-bottom: 0; }
.admin-panel { min-width: 0; overflow: hidden; }
.admin-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
  padding: 12px 16px;
}
.admin-heading h2, .admin-dialog h2 { margin: 0; font-size: 17px; }
.table-wrap { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; }
thead { background: var(--bg-subtle); }
th, td { text-align: start; padding: 9px 16px; border-top: 1px solid var(--border-subtle); }
th { font-weight: 650; }
td, small { color: var(--ink-secondary); }
.account-name { display: block; font-weight: 400; }
.active { color: var(--status-ok-fg); background: var(--status-ok-bg); border-color: var(--status-ok-bd); }
.row-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.row-actions .btn { white-space: nowrap; }
.admin-dialog { width: min(450px, 100% - 24px); padding: 18px; max-height: calc(100% - 24px); }
.admin-dialog::backdrop { background: #18212b8c; }
.admin-dialog form { display: grid; gap: 12px; }
.admin-fields, .member-shifts { min-width: 0; display: grid; gap: 8px; margin: 0; padding: 0; border: 0; }
.admin-fields label, .member-shifts legend { font-weight: 650; }
.checkbox-row { display: flex; align-items: center; gap: 6px; min-height: 32px; }
.field-hint { margin: 0; color: var(--ink-secondary); font-size: 13px; }
.dialog-actions { justify-content: flex-end; }
</style>
