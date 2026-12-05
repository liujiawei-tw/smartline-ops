type WorkspaceEventKind = "NOTE" | "CHECK_RESULT";
export type PendingWorkspaceEvent = {
  id: string;
  incidentId: string;
  userId: string;
  clientEventId: string;
  kind: WorkspaceEventKind;
  payload: Record<string, unknown>;
  createdAt: string;
};

const DATABASE = "smartline-ops-workspace";
const STORE = "pending-events";
const DRAFT_STORE = "pending-drafts";
const memory = new Map<string, PendingWorkspaceEvent>();
const draftMemory = new Map<string, PendingReportDraft>();
let databasePromise: Promise<IDBDatabase> | null = null;

export type PendingReportDraft = {
  id: string;
  draftId: string;
  userId: string;
  incidentId: string;
  payload: Record<string, unknown>;
  baseVersion: number;
  // 舊版 IndexedDB 資料無共同基準時，不自動合併。
  basePayload?: Record<string, unknown>;
  baseAcknowledgements?: { resultAcknowledged: boolean; causeAcknowledged: boolean };
  acknowledgements: { resultAcknowledged: boolean; causeAcknowledged: boolean };
  updatedAt: string;
  submissionRecovery?: { version: number; startedAt: string } | null;
};

function database() {
  if (typeof indexedDB === "undefined") return Promise.reject(new Error("IndexedDB 無法使用"));
  if (!databasePromise) databasePromise = new Promise((resolve, reject) => {
    const open = indexedDB.open(DATABASE, 2);
    open.onupgradeneeded = () => {
      const db = open.result;
      if (!db.objectStoreNames.contains(STORE)) db.createObjectStore(STORE, { keyPath: "id" });
      if (!db.objectStoreNames.contains(DRAFT_STORE)) db.createObjectStore(DRAFT_STORE, { keyPath: "id" });
    };
    open.onsuccess = () => resolve(open.result);
    open.onerror = () => reject(open.error);
  });
  return databasePromise;
}

function readAllDrafts(db: IDBDatabase) {
  return new Promise<PendingReportDraft[]>((resolve, reject) => {
    const request = db.transaction(DRAFT_STORE, "readonly").objectStore(DRAFT_STORE).getAll();
    request.onsuccess = () => resolve(request.result as PendingReportDraft[]);
    request.onerror = () => reject(request.error);
  });
}

function writeDraft(item: PendingReportDraft) {
  return new Promise<void>(async (resolve, reject) => {
    try {
      const db = await database();
      const transaction = db.transaction(DRAFT_STORE, "readwrite");
      transaction.objectStore(DRAFT_STORE).put(item);
      transaction.oncomplete = () => resolve();
      transaction.onerror = () => reject(transaction.error);
      transaction.onabort = () => reject(transaction.error || new Error("草稿暫存失敗"));
    } catch (cause) { reject(cause); }
  });
}

export async function savePendingDraft(item: PendingReportDraft) {
  let values: PendingReportDraft[];
  try { values = await readAllDrafts(await database()); }
  catch { values = [...draftMemory.values()]; }
  const userEntries = values.filter((value) => value.userId === item.userId && value.id !== item.id);
  const bytes = new TextEncoder().encode(JSON.stringify(item)).byteLength;
  const currentBytes = userEntries.reduce((sum, value) => sum + new TextEncoder().encode(JSON.stringify(value)).byteLength, 0);
  if (userEntries.length >= 20 || currentBytes + bytes > 2 * 1024 * 1024) throw new Error("草稿暫存空間已滿，請保持頁面並同步或先複製文字。");
  try { await writeDraft(item); }
  catch {
    if (userEntries.length >= 20 || currentBytes + bytes > 2 * 1024 * 1024) throw new Error("草稿暫存空間已滿，請保持頁面並同步或先複製文字。");
    draftMemory.set(item.id, item);
    return "memory" as const;
  }
  draftMemory.delete(item.id);
  return "indexeddb" as const;
}

export async function listPendingDrafts(userId: string) {
  let values: PendingReportDraft[];
  try { values = await readAllDrafts(await database()); }
  catch { values = [...draftMemory.values()]; }
  // 曾失敗的 IndexedDB 寫入可能只存在記憶體；恢復讀取後仍應合併最新副本。
  const merged = new Map(values.map(item=>[item.id,item]));
  for(const item of draftMemory.values()) if(!merged.has(item.id)||merged.get(item.id)!.updatedAt<=item.updatedAt) merged.set(item.id,item);
  return [...merged.values()].filter((item) => item.userId === userId).sort((a, b) => a.updatedAt.localeCompare(b.updatedAt));
}

export async function removePendingDraft(id: string, requirePersistentRemoval = false) {
  draftMemory.delete(id);
  try {
    const db = await database();
    await new Promise<void>((resolve, reject) => {
      const transaction = db.transaction(DRAFT_STORE, "readwrite");
      transaction.objectStore(DRAFT_STORE).delete(id);
      transaction.oncomplete = () => resolve();
      transaction.onerror = () => reject(transaction.error);
      transaction.onabort = () => reject(transaction.error || new Error("草稿暫存更新失敗"));
    });
  } catch (cause) { if(requirePersistentRemoval)throw cause; /* IndexedDB 不可用時，工作階段暫存已移除。 */ }
}

function readAll(db: IDBDatabase) {
  return new Promise<PendingWorkspaceEvent[]>((resolve, reject) => {
    const request = db.transaction(STORE, "readonly").objectStore(STORE).getAll();
    request.onsuccess = () => resolve(request.result as PendingWorkspaceEvent[]);
    request.onerror = () => reject(request.error);
  });
}

export async function addPending(item: PendingWorkspaceEvent) {
  let values: PendingWorkspaceEvent[];
  try { values = await readAll(await database()); }
  catch { values = [...memory.values()]; }
  const userEntries = values.filter((value) => value.userId === item.userId && value.id !== item.id);
  const currentBytes = userEntries.reduce((sum, value) => sum + new TextEncoder().encode(JSON.stringify(value)).byteLength, 0);
  const itemBytes = new TextEncoder().encode(JSON.stringify(item)).byteLength;
  if (userEntries.length >= 100 || currentBytes + itemBytes > 2 * 1024 * 1024) throw new Error("暫存空間已滿");
  try {
    const db = await database();
    await new Promise<void>((resolve, reject) => {
      const transaction = db.transaction(STORE, "readwrite");
      transaction.objectStore(STORE).put(item);
      transaction.oncomplete = () => resolve();
      transaction.onerror = () => reject(transaction.error);
      transaction.onabort = () => reject(transaction.error || new Error("紀錄暫存未完成"));
    });
  } catch {
    // 工作紀錄只有 IndexedDB 交易完成才可清空輸入；記憶體暫存無法保證重載後仍在。
    throw new Error("裝置暫存不可用");
  }
}

export async function listPending(userId: string, incidentId: string) {
  let values: PendingWorkspaceEvent[];
  try { values = await readAll(await database()); }
  catch { values = [...memory.values()]; }
  return values.filter((item) => item.userId === userId && item.incidentId === incidentId).sort((a, b) => a.createdAt.localeCompare(b.createdAt));
}

export async function clearPending(id: string) {
  memory.delete(id);
  try {
    const db = await database();
    await new Promise<void>((resolve, reject) => {
      const request = db.transaction(STORE, "readwrite").objectStore(STORE).delete(id);
      request.onsuccess = () => resolve();
      request.onerror = () => reject(request.error);
    });
  } catch { /* IndexedDB 未能使用時，工作階段記憶體佇列已移除。 */ }
}
