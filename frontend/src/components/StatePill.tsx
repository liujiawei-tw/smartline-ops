import { alarmLabel, stateLabel } from "../lib/presentation";
import type { AlarmLevel, OperatingState } from "../types";

export function StatePill({ state, stale = false }: { state: OperatingState; stale?: boolean }) {
  return <span className={`pill state-pill state-${stale ? "unknown" : state.toLowerCase()}`}>{stale ? "狀態未知" : stateLabel(state)}{stale && <span className="stale-indicator"> · 資料逾時</span>}</span>;
}

export function AlarmPill({ level, stale = false }: { level: AlarmLevel; stale?: boolean }) {
  return <span className={`pill alarm-pill alarm-${stale ? "unknown" : level.toLowerCase()}`}>{stale ? `最後已知：${alarmLabel(level)}` : alarmLabel(level)}</span>;
}
