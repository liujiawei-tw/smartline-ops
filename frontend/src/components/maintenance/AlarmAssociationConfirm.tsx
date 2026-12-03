import { useId } from "react";
import { timeLabel } from "../../lib/presentation";
import type { IncidentAlarm } from "../../types";
import "./alarm-association-confirm.css";

export function AlarmAssociationConfirm({
  incidentNo,
  equipmentCode,
  alarms,
  busy = false,
  confirmDisabled = false,
  confirmLabel,
  onConfirm,
  onCancel,
}: {
  incidentNo: string;
  equipmentCode: string;
  alarms: IncidentAlarm[];
  busy?: boolean;
  confirmDisabled?: boolean;
  confirmLabel: string;
  onConfirm: () => void;
  onCancel?: () => void;
}) {
  const headingId = useId();
  if (alarms.length === 0) return null;
  return <section className="alarm-association-confirm" aria-labelledby={headingId}>
    <div><h3 id={headingId}>此事件有新增警報</h3><p>{incidentNo} · 設備 {equipmentCode}。確認後會將以下警報全部關聯至此事件。</p></div>
    <ul>{alarms.map((alarm) => <li key={alarm.occurrenceId}><strong>{alarm.code} · {alarm.title}</strong><span>{alarm.severity === "FAULT" ? "故障" : "警告"} · 發生於 {timeLabel(alarm.raisedAt)}（台灣時間 UTC+8）</span></li>)}</ul>
    <div className="alarm-association-actions">{onCancel && <button type="button" className="button button-secondary" disabled={busy} onClick={onCancel}>取消</button>}<button type="button" className="button button-primary" disabled={busy || confirmDisabled} onClick={onConfirm}>{busy ? "正在送出…" : confirmLabel}</button></div>
  </section>;
}
