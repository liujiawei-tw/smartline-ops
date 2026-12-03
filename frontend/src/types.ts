export type UserRole = "VIEWER" | "ENGINEER" | "ADMIN";
export type OperatingState = "RUNNING" | "IDLE" | "STOPPED" | "MAINTENANCE" | "OFFLINE";
export type AlarmLevel = "NONE" | "WARNING" | "FAULT";

export interface User {
  id: string;
  username: string;
  role: UserRole;
}

export interface ManagedUser extends User {
  enabled: boolean;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface EquipmentSummary {
  id: string;
  code: string;
  name: string;
  lineCode: string;
  modelCode: string;
  operatingState: OperatingState;
  alarmLevel: AlarmLevel;
  activeAlarmCount: number;
  activeAlarmCodes: string[];
  observedAt: string;
  stale: boolean;
}

export interface ProductionLine {
  id: string;
  code: string;
  name: string;
  equipment: EquipmentSummary[];
}

export interface LinesResponse {
  lines: ProductionLine[];
  observedAt: string;
}

export interface Alarm {
  id: string;
  occurrenceId: string;
  equipmentCode: string;
  modelCode: string;
  code: string;
  title: string;
  severity: "WARNING" | "FAULT";
  status: "ACTIVE" | "CLEARED";
  raisedAt: string;
  clearedAt?: string | null;
  acknowledgedAt?: string | null;
  incidentId?: string | null;
  evidence?: Record<string, unknown>;
}

export interface TelemetryItem {
  id: string;
  sampledAt: string;
  metrics: Record<string, number | boolean | string | null>;
}

export interface EquipmentDetails extends EquipmentSummary {
  metrics: Record<string, number | boolean | string | null>;
  upstreamEquipmentCode?: string | null;
  activeAlarms: Alarm[];
}

export interface SourceRef {
  id: string;
  type: string;
  title: string;
  locator: string;
  snippet: string;
  documentId?: string;
  version?: number;
  recordId?: string;
  observedAt?: string;
}

export interface ChatSession {
  id: string;
  title: string;
  equipmentCode?: string | null;
  incidentId?: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface DraftPayload {
  equipmentCode?: string;
  incidentId?: string | null;
  alarmOccurrenceIds?: string[];
  causeStatus?: "CONFIRMED" | "UNCONFIRMED";
  confirmedCause?: string;
  actionTaken?: string;
  result?: "RESOLVED" | "PARTIAL" | "FAILED" | "UNKNOWN";
  notes?: string;
  downtimeMinutes?: number | null;
}

export interface MaintenanceDraft {
  id: string;
  version: number;
  state: "PENDING" | "CONFIRMED" | "EXPIRED";
  payload: DraftPayload;
  missingFields: string[];
  expiresAt: string;
}

export interface ChatResult {
  type: "ANSWER" | "DIAGNOSIS" | "NEEDS_INFO" | "DRAFT";
  text?: string;
  summary?: string;
  equipmentCode?: string;
  alarmCodes?: string[];
  possibleCauses?: Array<{ priority: number; cause: string; reason: string; check?: string; sourceIds?: string[] }>;
  recommendedActions?: string[];
  limitations?: string[];
  missingFields?: string[];
}

export interface ChatMessage {
  id: string;
  role: "USER" | "ASSISTANT" | "user" | "assistant";
  content: string;
  structuredResult?: ChatResult | null;
  sourceRefs?: SourceRef[] | null;
  toolTrace?: Array<{ name: string; durationMs: number; success: boolean; sourceIds: string[] }>;
  createdAt: string;
}

export interface ChatReply {
  messageId: string;
  sessionId: string;
  result: ChatResult;
  sources: SourceRef[];
  toolTrace: Array<{ name: string; durationMs: number; success: boolean; sourceIds: string[] }>;
  draft?: MaintenanceDraft;
}

export interface Incident {
  id: string;
  incidentNo: string;
  equipmentCode: string;
  status: "OPEN" | "DIAGNOSING" | "IN_REPAIR" | "RESOLVED" | "CLOSED";
  version: number;
  alarmOccurrenceIds: string[];
  causeStatus: "CONFIRMED" | "UNCONFIRMED";
  confirmedCause?: string | null;
  openedAt: string;
  startedAt?: string | null;
  resolvedAt?: string | null;
  closedAt?: string | null;
}

export interface IncidentActivity {
  id: string;
  kind: "NOTE" | "CHECK_RESULT" | "AI_DIAGNOSIS" | "STATE_CHANGE" | "ALARM_LINK" | "RECORD_CONFIRMED";
  actor?: string | null;
  occurredAt: string;
  payload: Record<string, unknown>;
  clientEventId?: string | null;
}

export interface MaintenanceRecord {
  id: string;
  recordNo: string;
  equipmentCode: string;
  incidentId: string;
  result: "RESOLVED" | "PARTIAL" | "FAILED" | "UNKNOWN";
  confirmedCause?: string | null;
  causeStatus: "CONFIRMED" | "UNCONFIRMED";
  actionTaken: string;
  confirmedAt: string;
}

export interface KnowledgeDocument {
  id: string;
  logicalDocumentId: string;
  title: string;
  filename: string;
  documentType: string;
  modelCode?: string | null;
  version: number;
  status: "PENDING" | "PARSING" | "EMBEDDING" | "READY" | "FAILED" | "INACTIVE";
  createdAt: string;
  chunkCount: number;
  errorSummary?: string | null;
}

export interface ApiErrorBody {
  code?: string;
  message?: string;
  requestId?: string;
  fieldErrors?: Record<string, string>;
}
