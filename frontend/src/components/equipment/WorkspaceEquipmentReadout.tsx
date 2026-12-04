import { useEffect, useState } from "react";
import { api, openMonitoringStream } from "../../api";
import { metricLabel, timeLabel } from "../../lib/presentation";
import type { EquipmentDetails, TelemetryItem } from "../../types";
import { EquipmentReadout } from "./EquipmentReadout";

export function WorkspaceEquipmentReadout({ code, workflowValid }: { code: string; workflowValid: boolean }) {
  const [equipment, setEquipment] = useState<EquipmentDetails | null>(null);
  const [failed, setFailed] = useState(false);
  const [samples, setSamples] = useState<TelemetryItem[]>([]);
  const [trendOpen, setTrendOpen] = useState(false);
  const [trendError, setTrendError] = useState(false);
  useEffect(() => {
    let alive = true, busy = false;
    let timer: number | undefined;
    const read = async () => {
      if (busy || !alive || document.visibilityState !== "visible") return;
      busy = true;
      try { const value = await api.equipment(code); if (alive) { setEquipment(value); setFailed(false); } }
      catch { if (alive) setFailed(true); }
      finally { busy = false; }
    };
    void read();
    const stop = openMonitoringStream(event => {
      if (event.type === "maintenance.changed" || (event.equipmentCodes?.length && !event.equipmentCodes.includes(code))) return;
      if (timer === undefined) timer = window.setTimeout(() => { timer = undefined; void read(); }, 700);
    }, () => undefined);
    const poll = window.setInterval(() => void read(), 5000);
    return () => { alive = false; stop(); window.clearTimeout(timer); window.clearInterval(poll); };
  }, [code]);
  useEffect(() => {
    if (!trendOpen) return;
    let alive = true;
    setTrendError(false);
    void api.telemetry(code, 60).then(value => { if (alive) setSamples(value.items); }).catch(() => { if (alive) setTrendError(true); });
    return () => { alive = false; };
  }, [code, trendOpen]);
  const valid = !!equipment && workflowValid && !failed && !equipment.stale;
  const keys = equipment ? Object.keys(equipment.metrics).filter(key => typeof equipment.metrics[key] === "number").slice(0, 3) : [];
  return <section className="workspace-readout" aria-label="即時設備量測"><h3>設備量測</h3>{equipment ? <EquipmentReadout equipment={equipment} valid={valid} /> : <p className="data-time-note">{failed ? "暫時無法取得量測資料。" : "正在讀取量測資料…"}</p>}<details open={trendOpen} onToggle={event => setTrendOpen(event.currentTarget.open)}><summary>近期趨勢（近 60 分鐘）</summary>{trendOpen && (trendError ? <p className="data-time-note">趨勢讀取失敗，關閉後可重新開啟。</p> : samples.length < 2 ? <p className="data-time-note">尚無足夠趨勢資料。</p> : <div className="readout-trends">{keys.map(key => { const points = samples.map((sample,index) => ({ index, value: sample.metrics[key] })).filter((point): point is { index: number; value: number } => typeof point.value === "number" && Number.isFinite(point.value)); if (points.length < 2) return null; const lo = Math.min(...points.map(point => point.value)), hi = Math.max(...points.map(point => point.value)); const coords = points.map(point => `${4 + 192 * point.index / Math.max(samples.length - 1,1)},${38 - 30 * (point.value - lo) / Math.max(hi - lo, .00001)}`).join(" "); return <div key={key}><small>{metricLabel(key)}</small><svg viewBox="0 0 200 44" role="img" aria-label={metricLabel(key) + "歷史趨勢"}><path d="M4 38H196 M4 23H196 M4 8H196" className="trend-grid"/><polyline points={coords} className="trend-line"/></svg><small>{lo.toLocaleString("zh-TW",{maximumFractionDigits:2})} – {hi.toLocaleString("zh-TW",{maximumFractionDigits:2})}</small></div>; })}<p className="data-time-note">截至 {timeLabel(samples[samples.length-1]?.sampledAt)}</p></div>)}</details></section>;
}
