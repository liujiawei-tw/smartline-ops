import { alarmLabel, stateLabel } from "../lib/presentation";
import type { AlarmLevel, OperatingState } from "../types";

export function StatePill({ state, stale = false }: { state: OperatingState; stale?: boolean }) {
  return <span className={`pill state-pill state-${state.toLowerCase()}`}>{stateLabel(state)}{stale && <span className="stale-indicator"> · 資料逾時</span>}</span>;
}

export function AlarmPill({ level }: { level: AlarmLevel }) {
  return <span className={`pill alarm-pill alarm-${level.toLowerCase()}`}>{alarmLabel(level)}</span>;
}
