import type {
  ApiErrorBody,
  AlarmClearPreview,
  AlarmClearResult,
  ChatMessage,
  ChatReply,
  ChatSession,
  EquipmentDetails,
  Incident,
  IncidentActivity,
  IncidentAlarm,
  IncidentSummary,
  IncidentSummaryCounts,
  IncidentStatusGroup,
  KnowledgeDocument,
  LinesResponse,
  MaintenanceDraft,
  MaintenanceConfirmation,
  MaintenanceDraftAlternate,
  MaintenanceRecord,
  MaintenanceRequestResponse,
  ManagedUser,
  Page,
  TelemetryItem,
  User,
  WorkflowSnapshot,
  ReportIntent,
} from "./types";

export class ApiError extends Error {
  status: number;
  code?: string;
  requestId?: string;
  fieldErrors?: Record<string, string>;
  candidateIncidents?: import("./types").MaintenanceRequestCandidate[];
  newActiveAlarms?: import("./types").IncidentAlarm[];

  constructor(status: number, body: ApiErrorBody) {
    super(body.message || `伺服器回應 ${status}`);
    this.status = status;
    this.code = body.code;
    this.requestId = body.requestId;
    this.fieldErrors = body.fieldErrors;
    this.candidateIncidents = body.candidateIncidents;
    this.newActiveAlarms = body.newActiveAlarms;
  }
}

let csrf: { token: string; headerName: string } | undefined;
export const AUTH_EXPIRED_EVENT = "smartlineops:auth-expired";

async function readResponse<T>(response: Response): Promise<T> {
  if (response.status === 204) return undefined as T;
  const text = await response.text();
  let body: ApiErrorBody | null;
  try { body = (text ? JSON.parse(text) : null) as ApiErrorBody; }
  catch {
    if (!response.ok) throw new ApiError(response.status, { message: "伺服器暫時無法提供資料，請稍後重試。" } as ApiErrorBody);
    throw new Error("伺服器回傳了無法辨識的資料，請重新載入。");
  }
  if (!response.ok) throw new ApiError(response.status, body || {});
  return body as T;
}

async function csrfHeaders(): Promise<Record<string, string>> {
  if (!csrf) {
    csrf = await request<NonNullable<typeof csrf>>("/api/auth/csrf", { method: "GET" }, false);
  }
  return { [csrf.headerName || "X-CSRF-TOKEN"]: csrf.token };
}

async function request<T>(path: string, init: RequestInit = {}, addCsrf = true): Promise<T> {
  const method = (init.method || "GET").toUpperCase();
  let headers = new Headers(init.headers);
  if (addCsrf && !["GET", "HEAD", "OPTIONS"].includes(method)) {
    Object.entries(await csrfHeaders()).forEach(([key, value]) => headers.set(key, value));
  }
  if (init.body && !(init.body instanceof FormData) && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }
  const readOnly = ["GET", "HEAD", "OPTIONS"].includes(method);
  const slow = init.body instanceof FormData || /\/chat\/sessions\/[^/]+\/messages$|\/workspace-report$|\/speech\/transcribe$/.test(path);
  const controller = new AbortController();
  const abort = () => controller.abort();
  if (init.signal?.aborted) abort();
  else init.signal?.addEventListener("abort", abort, { once: true });
  // 包含讀取回應內容；避免網路中斷時永久鎖住畫面，AI 與上傳保留較長期限。
  const timeout = window.setTimeout(abort, readOnly ? 12000 : slow ? 120000 : 45000);
  try {
    const response = await fetch(path, { ...init, headers, signal: controller.signal, credentials: "same-origin" });
    if (response.status === 401) {
      csrf = undefined;
      if (!["/api/auth/login", "/api/auth/csrf", "/api/auth/me", "/api/auth/logout"].includes(path)) window.dispatchEvent(new Event(AUTH_EXPIRED_EVENT));
    }
    return await readResponse<T>(response);
  } catch (cause) {
    if (cause instanceof ApiError) throw cause;
    if (controller.signal.aborted || cause instanceof TypeError) {
      // 取消 HTTP 等待不代表後端交易已撤銷，不自動重送任何寫入操作。
      throw new ApiError(0, { code: "CONNECTION_UNCERTAIN", message: readOnly ? "暫時無法取得最新資料，請稍後重新整理。" : "連線中斷或回應逾時，操作結果尚未確認；請先查看最新狀態，再決定是否重試。" });
    }
    throw cause;
  } finally {
    window.clearTimeout(timeout);
    init.signal?.removeEventListener("abort", abort);
  }
}

const json = (body: unknown): string => JSON.stringify(body);

export const api = {
  users: {
    list: (page = 0, q = "") => {
      const query = new URLSearchParams({ page: String(page), size: "20" });
      if (q) query.set("q", q);
      return request<Page<ManagedUser>>(`/api/admin/users?${query}`);
    },
    create: (input: { username: string; password: string; role: User["role"] }) =>
      request<ManagedUser>("/api/admin/users", { method: "POST", body: json(input) }),
    update: (id: string, input: { version: number; role: User["role"]; enabled: boolean }) =>
      request<ManagedUser>(`/api/admin/users/${encodeURIComponent(id)}`, { method: "PATCH", body: json(input) }),
    delete: (id: string, version: number, usernameConfirmation: string) => request<void>(`/api/admin/users/${encodeURIComponent(id)}`, { method: "DELETE", body: json({ version, usernameConfirmation }) }),
    resetPassword: (id: string, version: number, newPassword: string) =>
      request<ManagedUser>(`/api/admin/users/${encodeURIComponent(id)}/password`, { method: "POST", body: json({ version, newPassword }) }),
  },
  auth: {
    me: () => request<User>("/api/auth/me"),
    changePassword: (currentPassword: string, newPassword: string) => request<void>("/api/auth/password", {
      method: "POST", body: json({ currentPassword, newPassword }),
    }),
    login: async (username: string, password: string) => {
      csrf = undefined;
      const headers = await csrfHeaders();
      const result = await request<User>("/api/auth/login", { method: "POST", headers, body: json({ username, password }) }, false);
      csrf = undefined;
      return result;
    },
    logout: async () => {
      await request<void>("/api/auth/logout", { method: "POST" });
      csrf = undefined;
    },
  },
  lines: () => request<LinesResponse>("/api/lines"),
  equipment: (code: string) => request<EquipmentDetails>(`/api/equipment/${encodeURIComponent(code)}`),
  telemetry: (code: string, minutes = 60) =>
    request<{ equipmentCode: string; items: TelemetryItem[]; stale: boolean }>(
      `/api/equipment/${encodeURIComponent(code)}/telemetry?minutes=${minutes}`,
    ),
  alarms: (lineCode?: string, page = 0) => {
    const query = new URLSearchParams({ status: "ACTIVE", page: String(page), size: "100" });
    if (lineCode) query.set("lineCode", lineCode);
    return request<Page<import("./types").Alarm>>(`/api/alarms?${query}`);
  },
  simulation: (command: Record<string, unknown>) =>
    request<{ commandId: string; accepted: boolean }>("/api/simulation/commands", {
      method: "POST",
      body: json(command),
    }),
  chat: {
    draft: (id: string) => request<MaintenanceDraft | null>(`/api/chat/sessions/${encodeURIComponent(id)}/draft`).then(value => value?.id ? value : null),
    sessions: (page = 0) => request<Page<ChatSession>>(`/api/chat/sessions?page=${page}&size=100`),
    createSession: (input: { equipmentCode?: string; incidentId?: string; alarmOccurrenceIds?: string[] }) =>
      request<ChatSession>("/api/chat/sessions", { method: "POST", body: json(input) }),
    messages: async (id: string, page = 0) => {
      const result = await request<Page<ChatMessage>>(`/api/chat/sessions/${encodeURIComponent(id)}/messages?page=${page}&size=100&order=desc`);
      return { ...result, items: [...result.items].reverse() };
    },
    send: (id: string, input: { text: string; equipmentCode?: string; alarmOccurrenceIds?: string[]; clientRequestId?: string }) =>
      request<ChatReply>(`/api/chat/sessions/${encodeURIComponent(id)}/messages`, { method: "POST", body: json(input) }),
    updateDraft: (id: string, version: number, payload: MaintenanceDraft["payload"], acknowledgements?: { resultAcknowledged?: boolean; causeAcknowledged?: boolean }) =>
      request<MaintenanceDraft>(`/api/maintenance/drafts/${encodeURIComponent(id)}`, {
        method: "PATCH",
        body: json({ version, payload, acknowledgements }),
      }),
    confirmDraft: (id: string, version: number, confirmStart = false) =>
      request<MaintenanceRecord & { confirmation?: MaintenanceConfirmation }>(`/api/maintenance/drafts/${encodeURIComponent(id)}/confirm`, {
        method: "POST",
        body: json({ version, confirmStart }),
      }),
  },
  transcribe: async (blob: Blob) => {
    const form = new FormData();
    const extension = blob.type.includes("mp4") || blob.type.includes("aac") ? "m4a" : "webm";
    form.append("audio", blob, `recording.${extension}`);
    return request<{ text: string; language: string; warnings: string[] }>("/api/speech/transcribe", {
      method: "POST",
      body: form,
    });
  },
  incidents: (equipmentCode?: string) => {
    const query = new URLSearchParams({ page: "0", size: "100" });
    if (equipmentCode) query.set("equipmentCode", equipmentCode);
    return request<Page<Incident>>("/api/incidents?" + query);
  },
  activeIncidents: async (equipmentCode?: string): Promise<IncidentSummary[]> => {
    const fetchGroup = async (statusGroup: "ACTIVE" | "PENDING_CLOSE") => {
      const items: IncidentSummary[] = [];
      for (let page = 0; ; page++) {
        const query = new URLSearchParams({ page: String(page), size: "100", statusGroup, sort: "updatedDesc" });
        if (equipmentCode) query.set("equipmentCode", equipmentCode);
        const result = await request<Page<IncidentSummary>>("/api/incidents?" + query);
        items.push(...result.items);
        if (page + 1 >= result.totalPages) return items;
      }
    };
    const groups = await Promise.all([fetchGroup("ACTIVE"), fetchGroup("PENDING_CLOSE")]);
    return [...new Map(groups.flat().map(item => [item.id, item])).values()];
  },
  splitNewAlarms: (id: string, input: {version:number;clientRequestId:string;occurrenceIds:string[];expectedNewOccurrenceIds:string[];targetIncidentId?:string;targetVersion?:number}) =>
    request<WorkflowSnapshot>(`/api/incidents/${encodeURIComponent(id)}/split-new-alarms`, {method:"POST",body:json(input)}),
  reviewNewAlarms: (id: string, input: { version: number; clientRequestId: string; occurrenceIds: string[] }) =>
    request<WorkflowSnapshot>(`/api/incidents/${encodeURIComponent(id)}/review-new-alarms`, { method: "POST", body: json(input) }),
  workflow: (id: string) => request<WorkflowSnapshot>(`/api/incidents/${encodeURIComponent(id)}/workflow`),
  pendingReports: () => request<import("./types").PendingEquipmentReport[]>("/api/maintenance/pending-reports"),
  resolvePendingReport: (id: string, input: { incidentId: string; version: number } | { createNew: true }) =>
    request<MaintenanceRequestResponse>(`/api/maintenance/pending-reports/${encodeURIComponent(id)}/resolve`, { method: "POST", body: json(input) }),
  requestMaintenance: (input: { equipmentCode: string; description?: string; clientRequestId: string; incidentId?: string }) =>
    request<MaintenanceRequestResponse>("/api/maintenance/requests", { method: "POST", body: json(input) }),
  acceptIncident: (id: string, input: { version: number; clientRequestId: string }) =>
    request<WorkflowSnapshot>(`/api/incidents/${encodeURIComponent(id)}/accept`, { method: "POST", body: json(input) }),
  acceptMaintenanceRequest: (input: { equipmentCode: string; clientRequestId: string; incidentId?: string }) =>
    request<WorkflowSnapshot>("/api/maintenance/requests/accept", { method: "POST", body: json(input) }),
  previewAlarmClear: (id: string, input: { occurrenceIds: string[]; clientRequestId: string }) =>
    request<AlarmClearPreview>(`/api/incidents/${encodeURIComponent(id)}/alarm-clear/preview`, { method: "POST", body: json(input) }),
  confirmAlarmClear: (id: string, input: { previewId: string; clientRequestId: string }) =>
    request<AlarmClearResult>(`/api/incidents/${encodeURIComponent(id)}/alarm-clear/confirm`, { method: "POST", body: json(input) }),
  reportOrigin: (id: string) => request<IncidentActivity | undefined>(`/api/incidents/${encodeURIComponent(id)}/report-origin`).then(result=>result??null),
  incident: (id: string) => request<Incident>(`/api/incidents/${encodeURIComponent(id)}`),
  incidentActivities: (id: string, page = 0, size = 50, order: "asc" | "desc" = "asc") =>
    request<Page<IncidentActivity>>(`/api/incidents/${encodeURIComponent(id)}/activities?page=${page}&size=${size}&order=${order}`),
  createIncidentActivity: (id: string, input: { clientEventId: string; kind: "NOTE" | "CHECK_RESULT"; payload: Record<string, unknown> }) =>
    request<IncidentActivity>(`/api/incidents/${encodeURIComponent(id)}/activities`, { method: "POST", body: json(input) }),
  workspaceReportSources: (id: string) =>
    request<IncidentActivity[]>(`/api/incidents/${encodeURIComponent(id)}/workspace-report-sources`),
  composeWorkspaceReport: (id: string, actionTaken: string) => request<{ actionTaken: string; suggestedCause?: string | null }>(`/api/incidents/${encodeURIComponent(id)}/workspace-report`, { method: "POST", body: json({ actionTaken }) }),
  restoreOperation: (id: string, input: { clientRequestId: string; confirmed: true }) =>
    request<AlarmClearResult>(`/api/incidents/${encodeURIComponent(id)}/restore-operation`, { method: "POST", body: json(input) }),
  resumeRepair: (id: string, input: { version: number; clientRequestId: string }) =>
    request<WorkflowSnapshot>(`/api/incidents/${encodeURIComponent(id)}/resume-repair`, { method: "POST", body: json(input) }),
  unavailableOwnerSubmission: (incidentId:string) => request<MaintenanceRecord|null>(`/api/incidents/${encodeURIComponent(incidentId)}/unavailable-owner-submission`),
  recoverUnavailableOwnerSubmission: (incidentId:string,recordId:string) => request<MaintenanceRecord>(`/api/incidents/${encodeURIComponent(incidentId)}/unavailable-owner-submission/${encodeURIComponent(recordId)}`,{method:"POST",body:json({})}),
  workspaceDraft: (incidentId: string) =>
    request<MaintenanceDraft | null>(`/api/incidents/${encodeURIComponent(incidentId)}/workspace-draft`),
  createWorkspaceDraft: (incidentId: string) =>
    request<MaintenanceDraft>(`/api/incidents/${encodeURIComponent(incidentId)}/workspace-draft`, { method: "POST", body: json({}) }),
  records: (equipmentCode?: string) => {
    const query = new URLSearchParams({ page: "0", size: "100" });
    if (equipmentCode) query.set("equipmentCode", equipmentCode);
    return request<Page<MaintenanceRecord>>(`/api/maintenance/records?${query}`);
  },
  searchIncidents: (filters: { page: number; size: number; equipmentCode?: string; statusGroup: IncidentStatusGroup; q?: string; sort?: "updatedDesc"; mine?: boolean }) => {
    const query = new URLSearchParams({ page: String(filters.page), size: String(filters.size), statusGroup: filters.statusGroup, sort: filters.sort || "updatedDesc" });
    if (filters.equipmentCode) query.set("equipmentCode", filters.equipmentCode);
    if (filters.q?.trim()) query.set("q", filters.q.trim());
    if (filters.mine) query.set("mine", "true");
    return request<Page<IncidentSummary>>(`/api/incidents?${query}`);
  },
  incidentSummaryCounts: (mine = false) => request<IncidentSummaryCounts>(`/api/incidents/summary-counts${mine ? "?mine=true" : ""}`),
  resolveMaintenance: (input: { incident?: string; record?: string }) => {
    const query = new URLSearchParams();
    if (input.incident) query.set("incident", input.incident);
    if (input.record) query.set("record", input.record);
    return request<{ incidentId: string; recordId?: string }>(`/api/maintenance/resolve?${query}`);
  },
  incidentAlarms: (id: string) => request<IncidentAlarm[]>(`/api/incidents/${encodeURIComponent(id)}/alarms`),
  maintenanceRecordsByIncident: (id: string, page = 0, size = 20) =>
    request<Page<MaintenanceRecord>>(`/api/maintenance/records?incidentId=${encodeURIComponent(id)}&page=${page}&size=${size}`),
  draft: (id: string) => request<MaintenanceDraft>(`/api/maintenance/drafts/${encodeURIComponent(id)}`),
  confirmMaintenanceDraft: (id: string, input: { version: number; intent: ReportIntent; clientRequestId: string; incidentVersion: number; finalReportAcknowledged: true; deliveryConfirmation?: { confirmed: true } }) =>
    request<MaintenanceRecord & { confirmation?: MaintenanceConfirmation }>(`/api/maintenance/drafts/${encodeURIComponent(id)}/confirm`, { method: "POST", body: json(input) }),
  completeDelivery: (id: string, input: { recordId: string; version: number; clientRequestId: string; deliveryConfirmation: { confirmed: true } }) =>
    request<WorkflowSnapshot>(`/api/incidents/${encodeURIComponent(id)}/complete-delivery`, { method: "POST", body: json(input) }),
  confirmation: (id: string) => request<MaintenanceConfirmation>(`/api/maintenance/drafts/${encodeURIComponent(id)}/confirmation`),
  draftAlternates: (id: string) => request<MaintenanceDraftAlternate[]>(`/api/maintenance/drafts/${encodeURIComponent(id)}/alternates`),
  bindDraftIncident: (id: string, version: number, incidentId: string) =>
    request<MaintenanceDraft>(`/api/maintenance/drafts/${encodeURIComponent(id)}/bind-incident`, { method: "POST", body: json({ version, incidentId }) }),
  reconcileDraft: (id: string, input: { version: number; alternateDraftId: string; alternateVersion: number; payload: MaintenanceDraft["payload"]; acknowledgements: { resultAcknowledged: boolean; causeAcknowledged: boolean } }) =>
    request<MaintenanceDraft>(`/api/maintenance/drafts/${encodeURIComponent(id)}/reconcile`, { method: "POST", body: json(input) }),
  createIncident: (input: { equipmentCode: string; alarmOccurrenceIds: string[] }) =>
    request<Incident>("/api/incidents", { method: "POST", body: json(input) }),
  updateIncident: (id: string, input: { version: number; status?: Incident["status"]; causeStatus?: Incident["causeStatus"]; confirmedCause?: string }) =>
    request<Incident>(`/api/incidents/${encodeURIComponent(id)}`, { method: "PATCH", body: json(input) }),
  knowledge: {
    document: (id: string) => request<KnowledgeDocument>(`/api/knowledge/documents/${encodeURIComponent(id)}`),
    documents: (page = 0, q = "", documentType = "") => request<Page<KnowledgeDocument>>(`/api/knowledge/documents?${new URLSearchParams({page:String(page),size:"100",q,documentType}).toString()}`),
    upload: async (file: File, title: string, documentType: string, modelCode: string, logicalDocumentId?: string) => {
      const form = new FormData();
      form.append("file", file);
      form.append("title", title);
      form.append("documentType", documentType);
      if (modelCode) form.append("modelCode", modelCode);
      if (logicalDocumentId) form.append("logicalDocumentId", logicalDocumentId);
      return request<{ documentId: string; status: string }>("/api/knowledge/documents", {
        method: "POST",
        body: form,
      });
    },
    reindex: (id: string) => request<void>(`/api/knowledge/documents/${encodeURIComponent(id)}/reindex`, { method: "POST" }),
    deactivate: (id: string) => request<void>(`/api/knowledge/documents/${encodeURIComponent(id)}`, { method: "DELETE" }),
    downloadUrl: (id: string) => `/api/knowledge/documents/${encodeURIComponent(id)}/download`,
  },
};

export type MonitoringUpdate = { type: "snapshot" | "equipment.updated" | "alarm.changed" | "maintenance.changed"; equipmentCodes?: string[] };
export function openMonitoringStream(onUpdate: (event: MonitoringUpdate) => void, onState: (connected: boolean) => void): () => void {
  const source = new EventSource("/api/monitoring/stream", { withCredentials: true });
  source.addEventListener("open", () => onState(true));
  for (const type of ["snapshot","equipment.updated","alarm.changed","maintenance.changed"] as const) {
    source.addEventListener(type, (event: MessageEvent) => {
      let equipmentCodes: string[] | undefined;
      if (type !== "snapshot") { try { const data=JSON.parse(event.data); if (Array.isArray(data.equipmentCodes)) equipmentCodes=data.equipmentCodes; } catch { /* 舊版事件保守重讀。 */ } }
      onUpdate({type,equipmentCodes});
    });
  }
  source.addEventListener("heartbeat", () => onState(true));
  source.addEventListener("error", () => onState(false));
  return () => source.close();
}
