import { metricLabel, metricUnit, timeLabel } from "../../lib/presentation";
import type { EquipmentDetails } from "../../types";

export function EquipmentReadout({ equipment, valid = !equipment.stale }: { equipment: EquipmentDetails; valid?: boolean }) {
  const metrics = Object.entries(equipment.metrics).filter(([, value]) => typeof value === "number" || typeof value === "boolean");
  return <div className="equipment-readout"><div className="metric-grid">{metrics.map(([key,value]) => <div className="metric-tile" key={key}><small>{metricLabel(key)}</small><strong>{typeof value === "boolean" ? (value ? "已連線" : "未連線") : Number(value).toLocaleString("zh-TW",{maximumFractionDigits:2})}<em>{typeof value === "boolean" ? "" : metricUnit(key)}</em></strong></div>)}</div>{!metrics.length && <p className="data-time-note">目前沒有量測資料。</p>}<p className="data-time-note">{valid ? "量測時間" : "最後已知量測（不可作為即時控制依據）"}：{timeLabel(equipment.observedAt)}</p></div>;
}
