import { api, ApiError } from "../api";
import type { IncidentAlarm } from "../types";

export type AlarmAssociationPrompt = {
  incidentId: string;
  incidentNo: string;
  equipmentCode: string;
  alarms: IncidentAlarm[];
};

export async function inspectNewAlarmAssociation(equipmentCode: string, incidentId?: string) {
  let selectedId = incidentId;
  if (!selectedId) {
    const page = await api.incidents(equipmentCode);
    const active = page.items.filter((incident) => incident.status !== "CLOSED");
    if (active.length !== 1) return null;
    selectedId = active[0].id;
  }
  const workflow = await api.workflow(selectedId);
  if (!workflow.newActiveAlarms.length) return null;
  return {
    incidentId: workflow.incident.id,
    incidentNo: workflow.incident.incidentNo,
    equipmentCode: workflow.equipment.code,
    alarms: workflow.newActiveAlarms,
  } satisfies AlarmAssociationPrompt;
}

export function associationPromptFromError(error: unknown, equipmentCode: string, selectedIncidentId?: string): AlarmAssociationPrompt | null {
  if (!(error instanceof ApiError) || error.code !== "ALARM_ASSOCIATION_REQUIRED" || !error.newActiveAlarms?.length) return null;
  const candidates = error.candidateIncidents || [];
  const candidate = candidates.find((item) => item.id === selectedIncidentId) || (selectedIncidentId ? null : candidates.length === 1 ? candidates[0] : null);
  if (!candidate && !selectedIncidentId) return null;
  return {
    incidentId: selectedIncidentId || candidate!.id,
    incidentNo: candidate?.incidentNo || "此維修事件",
    equipmentCode: candidate?.equipmentCode || equipmentCode,
    alarms: error.newActiveAlarms,
  };
}
