import type {
  ApiErrorBody,
  ChatMessage,
  ChatReply,
  ChatSession,
  EquipmentDetails,
  Incident,
  IncidentActivity,
  KnowledgeDocument,
  LinesResponse,
  MaintenanceDraft,
  MaintenanceRecord,
  ManagedUser,
  Page,
  TelemetryItem,
  User,
} from "./types";

export class ApiError extends Error {
  status: number;
  code?: string;
  requestId?: string;
  fieldErrors?: Record<string, string>;

  constructor(status: number, body: ApiErrorBody) {
    super(body.message || `伺服器回應 ${status}`);
    this.status = status;
    this.code = body.code;
    this.requestId = body.requestId;
    this.fieldErrors = body.fieldErrors;
  }
}

let csrf: { token: string; headerName: string } | undefined;
export const AUTH_EXPIRED_EVENT = "smartlineops:auth-expired";

async function readResponse<T>(response: Response): Promise<T> {
  if (response.status === 204) return undefined as T;
  const text = await response.text();
  const body = (text ? JSON.parse(text) : null) as ApiErrorBody;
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
  const response = await fetch(path, { ...init, headers, credentials: "same-origin" });
  if (response.status === 401) {
    csrf = undefined;
    if (!["/api/auth/login", "/api/auth/csrf", "/api/auth/me", "/api/auth/logout"].includes(path)) window.dispatchEvent(new Event(AUTH_EXPIRED_EVENT));
  }
  return readResponse<T>(response);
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
  alarms: (lineCode?: string) => {
    const query = new URLSearchParams({ status: "ACTIVE", page: "0", size: "100" });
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
    sessions: () => request<Page<ChatSession>>("/api/chat/sessions?page=0&size=100"),
    createSession: (input: { equipmentCode?: string; incidentId?: string; alarmOccurrenceIds?: string[] }) =>
      request<ChatSession>("/api/chat/sessions", { method: "POST", body: json(input) }),
    messages: (id: string) => request<Page<ChatMessage>>(`/api/chat/sessions/${encodeURIComponent(id)}/messages?page=0&size=100`),
    send: (id: string, input: { text: string; equipmentCode?: string; alarmOccurrenceIds?: string[] }) =>
      request<ChatReply>(`/api/chat/sessions/${encodeURIComponent(id)}/messages`, { method: "POST", body: json(input) }),
    updateDraft: (id: string, version: number, payload: MaintenanceDraft["payload"]) =>
      request<MaintenanceDraft>(`/api/maintenance/drafts/${encodeURIComponent(id)}`, {
        method: "PATCH",
        body: json({ version, payload }),
      }),
    confirmDraft: (id: string, version: number) =>
      request<MaintenanceRecord>(`/api/maintenance/drafts/${encodeURIComponent(id)}/confirm`, {
        method: "POST",
        body: json({ version }),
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
  incident: (id: string) => request<Incident>(`/api/incidents/${encodeURIComponent(id)}`),
  incidentActivities: (id: string, page = 0) =>
    request<Page<IncidentActivity>>(`/api/incidents/${encodeURIComponent(id)}/activities?page=${page}&size=100`),
  createIncidentActivity: (id: string, input: { clientEventId: string; kind: "NOTE" | "CHECK_RESULT"; payload: Record<string, unknown> }) =>
    request<IncidentActivity>(`/api/incidents/${encodeURIComponent(id)}/activities`, { method: "POST", body: json(input) }),
  composeWorkspaceReport: (id: string) => request<{ actionTaken: string }>(`/api/incidents/${encodeURIComponent(id)}/workspace-report`, { method: "POST" }),
  restoreOperation: (id: string) => request<{ accepted: boolean; tool: string; data: unknown }>(`/api/incidents/${encodeURIComponent(id)}/restore-operation`, { method: "POST" }),
  workspaceDraft: (incidentId: string) =>
    request<MaintenanceDraft | null>(`/api/incidents/${encodeURIComponent(incidentId)}/workspace-draft`),
  createWorkspaceDraft: (incidentId: string) =>
    request<MaintenanceDraft>(`/api/incidents/${encodeURIComponent(incidentId)}/workspace-draft`, { method: "POST", body: json({}) }),
  records: (equipmentCode?: string) => {
    const query = new URLSearchParams({ page: "0", size: "100" });
    if (equipmentCode) query.set("equipmentCode", equipmentCode);
    return request<Page<MaintenanceRecord>>(`/api/maintenance/records?${query}`);
  },
  createIncident: (input: { equipmentCode: string; alarmOccurrenceIds: string[] }) =>
    request<Incident>("/api/incidents", { method: "POST", body: json(input) }),
  updateIncident: (id: string, input: { version: number; status?: Incident["status"]; causeStatus?: Incident["causeStatus"]; confirmedCause?: string }) =>
    request<Incident>(`/api/incidents/${encodeURIComponent(id)}`, { method: "PATCH", body: json(input) }),
  createRecord: (input: Record<string, unknown>) =>
    request<MaintenanceRecord>("/api/maintenance/records", {
      method: "POST",
      headers: { "Idempotency-Key": crypto.randomUUID() },
      body: json(input),
    }),
  knowledge: {
    documents: () => request<Page<KnowledgeDocument>>("/api/knowledge/documents?page=0&size=100"),
    upload: async (file: File, title: string, documentType: string, modelCode: string) => {
      const form = new FormData();
      form.append("file", file);
      form.append("title", title);
      form.append("documentType", documentType);
      if (modelCode) form.append("modelCode", modelCode);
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

export function openMonitoringStream(onUpdate: () => void, onState: (connected: boolean) => void): () => void {
  const source = new EventSource("/api/monitoring/stream", { withCredentials: true });
  const refresh = () => onUpdate();
  source.addEventListener("open", () => onState(true));
  source.addEventListener("snapshot", refresh);
  source.addEventListener("equipment.updated", refresh);
  source.addEventListener("alarm.changed", refresh);
  source.addEventListener("heartbeat", () => onState(true));
  source.addEventListener("error", () => onState(false));
  return () => source.close();
}
