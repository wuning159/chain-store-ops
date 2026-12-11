import type { InspectionResult } from './api'

const DATABASE = 'chain-store-ops-drafts'
const STORE = 'inspectionDrafts'
const UPDATED_AT = 'updatedAt'
const RETENTION_MS = 7 * 24 * 60 * 60 * 1000

export interface InspectionDraftItem {
  id: string
  result: InspectionResult | null
  reading?: string | null
  note: string
  notApplicableNote?: string
  attachmentId: string | null
  localFile: File | null
}

interface InspectionDraft {
  key: string
  updatedAt: number
  items: InspectionDraftItem[]
}

let opening: Promise<IDBDatabase> | undefined

function openDatabase() {
  opening ??= new Promise<IDBDatabase>((resolve, reject) => {
    const request = indexedDB.open(DATABASE, 1)
    let blocked = false
    request.onupgradeneeded = () => {
      request.result.createObjectStore(STORE, { keyPath: 'key' }).createIndex(UPDATED_AT, UPDATED_AT)
    }
    request.onsuccess = () => {
      const database = request.result
      if (blocked) {
        database.close()
        return
      }
      database.onversionchange = () => {
        database.close()
        opening = undefined
      }
      database.onclose = () => { opening = undefined }
      resolve(database)
    }
    request.onerror = () => reject(request.error)
    request.onblocked = () => {
      blocked = true
      reject(new Error('草稿存储正被其他页面使用'))
    }
  }).catch((error: unknown) => {
    opening = undefined
    throw error
  })
  return opening
}

async function transact<T>(operation: (store: IDBObjectStore) => IDBRequest<T>): Promise<T> {
  const database = await openDatabase()
  return new Promise((resolve, reject) => {
    const transaction = database.transaction(STORE, 'readwrite')
    const request = operation(transaction.objectStore(STORE))
    transaction.oncomplete = () => resolve(request.result)
    transaction.onabort = () => reject(transaction.error)
  })
}

export function inspectionDraftKey(accountId: string, storeId: string, inspectionId: string): string {
  return JSON.stringify([accountId, storeId, inspectionId])
}

export async function readInspectionDraft(key: string): Promise<InspectionDraftItem[] | undefined> {
  const cutoff = Date.now() - RETENTION_MS
  const draft: InspectionDraft | undefined = await transact((store) => {
    // 只读取到期记录的键，避免载入其他检查单的照片。
    const expired = store.index(UPDATED_AT).openKeyCursor(IDBKeyRange.upperBound(cutoff))
    expired.onsuccess = () => {
      const cursor = expired.result
      if (!cursor) return
      store.delete(cursor.primaryKey)
      cursor.continue()
    }
    return store.get(key)
  })
  return draft && draft.updatedAt > cutoff ? draft.items : undefined
}

export async function saveInspectionDraft(key: string, items: InspectionDraftItem[]): Promise<void> {
  const record: InspectionDraft = { key, updatedAt: Date.now(), items }
  await transact((store) => store.put(record))
}

export async function clearInspectionDraft(key: string): Promise<void> {
  await transact((store) => store.delete(key))
}
