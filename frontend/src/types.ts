export type UserRole = "OPERATOR" | "ENGINEER" | "ADMIN";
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
  /** 已帶入或人工核對的工作來源 ID；僅草稿追蹤，不代表正式確認。 */
  sourceActivityIds?: string[];
  equipmentCode?: string;
  incidentId?: string | null;
  alarmOccurrenceIds?: string[];
  causeStatus?: "CONFIRMED" | "UNCONFIRMED";
  confirmedCause?: string;
  actionTaken?: string;
  result?: "RESOLVED" | "PARTIAL" | "FAILED" | "UNKNOWN";
  notes?: string;
  downtimeMinutes?: number | null;
  startedAt?: string | null;
  finishedAt?: string | null;
  feedback?: { helpful?: boolean; comment?: string } | null;
}

export interface MaintenanceDraft {
  id: string;
  version: number;
  state: "PENDING" | "CONFIRMED" | "EXPIRED" | "CANCELLED";
  origin?: "CHAT" | "WORKSPACE";
  payload: DraftPayload;
  missingFields: string[];
  expiresAt: string;
  updatedAt?: string;
  isCurrent?: boolean;
  resultAcknowledged?: boolean;
  causeAcknowledged?: boolean;
  recordId?: string | null;
  legacyConflictCount?: number;
}

export interface MaintenanceDraftAlternate {
  id: string;
  version: number;
  state: MaintenanceDraft["state"];
  origin: MaintenanceDraft["origin"];
  payload: DraftPayload;
  updatedAt: string;
  resultAcknowledged: boolean;
  causeAcknowledged: boolean;
  recordId: string | null;
}

export interface ChatResult {
  workNoteCandidate?: { incidentId: string; text: string };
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
  equipmentName?: string;
  modelCode?: string;
  assignedUserName?: string | null;
  updatedAt?: string;
}

export type WorkflowDisplayStatus = "PENDING" | "PROCESSING" | "AWAITING_DELIVERY" | "CLOSED";
export type WorkflowAction = "ACCEPT_INCIDENT" | "REVIEW_NEW_ALARMS" | "REPORT_OBSERVATION" | "VIEW_HISTORY" | "ADD_NOTE" | "PREPARE_REPORT" | "COMPLETE_REPAIR" | "PREVIEW_ALARM_CLEAR" | "RESTORE_OPERATION" | "COMPLETE_DELIVERY" | "RESUME_REPAIR" | "WAIT_FOR_CONTROL_RESULT";

export interface WorkflowBlocker {
  code: string;
  message: string;
  nextAction?: string | null;
}

export interface WorkflowSnapshot {
  incident: Pick<Incident, "id" | "incidentNo" | "status" | "version" | "equipmentCode"> & Partial<Incident>;
  displayStatus: WorkflowDisplayStatus;
  equipment: {
    code: string;
    name: string;
    lastObservedAt?: string | null;
    serverTime?: string | null;
    freshness: "FRESH" | "STALE" | "UNAVAILABLE" | string;
    operatingState: OperatingState | null;
    snapshotIdentity?: string | null;
  };
  linkedAlarms: IncidentAlarm[];
  newActiveAlarms: IncidentAlarm[];
  activeAlarms: IncidentAlarm[];
  latestRecord: MaintenanceRecord | null;
  delivery: {
    monitoringValid: boolean;
    noActiveAlarms: boolean;
    running: boolean;
    humanConfirmed: boolean;
    canConfirmDelivery: boolean;
  };
  allowedActions: WorkflowAction[];
  blockers: WorkflowBlocker[];
  nextAction: string;
  updatedAt: string;
}

export interface PendingEquipmentReport {
  id: string;
  equipmentCode: string;
  actorName: string;
  description?: string | null;
  reportedAt: string;
  resolvedIncidentId?: string | null;
  candidates: MaintenanceRequestCandidate[];
}
export interface MaintenanceRequestResponse {
  incident: Incident | null;
  created: boolean;
  requestActivityId: string | null;
  pendingReportId?: string | null;
  candidateIncidents?: IncidentSummary[];
}

export interface MaintenanceRequestCandidate {
  id: string;
  incidentNo: string;
  status: Incident["status"];
  version: number;
  equipmentCode: string;
}

export interface AlarmClearPreview {
  previewId: string;
  equipmentCode: string;
  alarms: Array<Pick<IncidentAlarm, "occurrenceId" | "code" | "title" | "severity">>;
  expiresAt: string;
}

export interface AlarmClearResult {
  accepted: boolean;
  observed: boolean;
  pending: boolean;
  message: string;
  commandId?: string | null;
}

export type ReportIntent = "SAVE_ATTEMPT" | "SAVE_REPAIR" | "COMPLETE_DELIVERY";

export type IncidentStatusGroup = "ALL" | "ACTIVE" | "PENDING_CLOSE" | "CLOSED";

export interface IncidentSummary {
  id: string;
  incidentNo: string;
  equipmentCode: string;
  equipmentName: string;
  modelCode: string;
  status: Incident["status"];
  openedAt: string;
  startedAt?: string | null;
  closedAt?: string | null;
  updatedAt: string;
  version: number;
  alarmCount: number;
  alarmPreview: Array<{ code: string; title: string; severity: "WARNING" | "FAULT" }>;
  activityCount: number;
  recordCount: number;
  latestActivity?: { id: string; kind: IncidentActivity["kind"]; summary: string; occurredAt: string; actor?: string | null } | null;
  assignedUserName?: string | null;
}

export interface IncidentSummaryCounts {
  active: number;
  pendingClose: number;
  closed: number;
}

export interface IncidentActivity {
  id: string;
  kind: "NOTE" | "CHECK_RESULT" | "AI_DIAGNOSIS" | "STATE_CHANGE" | "ALARM_LINK" | "RECORD_CONFIRMED" | "REPORT_REQUESTED" | "DELIVERY_VERIFIED" | "CONTROL_ACTION" | "SUBMISSION_RECOVERED";
  actor?: string | null;
  occurredAt: string;
  payload: Record<string, unknown>;
  clientEventId?: string | null;
}

export interface IncidentAlarm {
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
  incidentId?: string | null;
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
  notes?: string | null;
  startedAt?: string | null;
  finishedAt?: string | null;
  downtimeMinutes?: number | null;
  alarmOccurrenceIds?: string[];
  confirmedBy?: string | null;
}

export interface MaintenanceConfirmation {
  draftId: string;
  phase: "NOT_SUBMITTED" | "INCOMPLETE" | "COMPLETE" | "REVIEW_REQUIRED";
  record: MaintenanceRecord | null;
  incidentId: string | null;
  incidentStatus: Incident["status"] | null;
  feedbackComplete: boolean;
  statusComplete: boolean;
  message: string;
  retryable: boolean;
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
  currentVersion?: boolean;
  errorSummary?: string | null;
}

export interface ApiErrorBody {
  code?: string;
  message?: string;
  requestId?: string;
  fieldErrors?: Record<string, string>;
  candidateIncidents?: MaintenanceRequestCandidate[];
  newActiveAlarms?: IncidentAlarm[];
}
