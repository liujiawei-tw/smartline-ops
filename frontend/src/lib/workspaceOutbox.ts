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
const memory = new Map<string, PendingWorkspaceEvent>();
let databasePromise: Promise<IDBDatabase> | null = null;

function database() {
  if (typeof indexedDB === "undefined") return Promise.reject(new Error("IndexedDB 無法使用"));
  if (!databasePromise) databasePromise = new Promise((resolve, reject) => {
    const open = indexedDB.open(DATABASE, 1);
    open.onupgradeneeded = () => open.result.createObjectStore(STORE, { keyPath: "id" });
    open.onsuccess = () => resolve(open.result);
    open.onerror = () => reject(open.error);
  });
  return databasePromise;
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
      const request = db.transaction(STORE, "readwrite").objectStore(STORE).put(item);
      request.onsuccess = () => resolve();
      request.onerror = () => reject(request.error);
    });
  } catch {
    if (userEntries.length >= 100 || currentBytes + itemBytes > 2 * 1024 * 1024) throw new Error("裝置暫存不可用");
    memory.set(item.id, item);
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
