import { useCallback, useEffect, useState } from "react";
import { Link, useNavigate } from "react-router";
import { api, openMonitoringStream } from "../api";
import { AlarmPill } from "../components/StatePill";
import { Icon, type IconName } from "../components/Icon";
import { EmptyState, ErrorNotice, LoadingState, PageHeading } from "../components/LoadingState";
import { timeLabel } from "../lib/presentation";
import type { Alarm, LinesResponse } from "../types";

export function MonitoringPage() {
  const navigate = useNavigate();
  const [lines, setLines] = useState<LinesResponse | null>(null);
  const [alarms, setAlarms] = useState<Alarm[]>([]);
  const [loading, setLoading] = useState(true);
  const [lineError, setLineError] = useState("");
  const [alarmError, setAlarmError] = useState("");
  const [connected, setConnected] = useState(false);

  const load = useCallback(async () => {
    const results = await Promise.allSettled([api.lines(), api.alarms()]);
    if (results[0].status === "fulfilled") { setLines(results[0].value); setLineError(""); }
    else setLineError(errorText(results[0].reason));
    if (results[1].status === "fulfilled") { setAlarms(results[1].value.items); setAlarmError(""); }
    else setAlarmError(errorText(results[1].reason));
    setLoading(false);
  }, []);

  useEffect(() => {
    void load();
    const close = openMonitoringStream(() => {
      window.clearTimeout((load as typeof load & { timer?: number }).timer);
      (load as typeof load & { timer?: number }).timer = window.setTimeout(() => void load(), 450);
    }, setConnected);
    return close;
  }, [load]);

  if (loading) return <main className="page"><LoadingState label="正在同步產線狀態…" /></main>;
  const equipment = lines?.lines.flatMap((line) => line.equipment) ?? [];
  const activeCount = equipment.reduce((count, item) => count + item.activeAlarmCount, 0);
  const stoppedCount = equipment.filter((item) => item.operatingState === "STOPPED").length;
  const offlineCount = equipment.filter((item) => item.operatingState === "OFFLINE" || item.stale).length;

  return (
    <main className="page">
      <PageHeading eyebrow="產線概況" title="產線監控" detail="先查看異常設備，再開啟設備明細或 AI 診斷，完成維修後到維修紀錄保存結果。" action={<button className="button button-secondary" onClick={() => void load()}><span aria-hidden="true">↻</span> 更新資料</button>} />
      {(lineError || alarmError) && <ErrorNotice message={lineError || alarmError} onRetry={() => void load()} />}
      <section className="overview-strip" aria-label="產線摘要">
        <SummaryCard label="連線設備" value={`${equipment.length} / 6`} detail="設備狀態同步" icon="devices" accent="blue" />
        <SummaryCard label="運轉中" value={`${equipment.filter((item) => item.operatingState === "RUNNING").length}`} detail="目前設備" icon="trend" accent="green" />
        <SummaryCard label="作用中警報" value={`${activeCount}`} detail={`${stoppedCount} 台設備停止`} icon="alert" accent={activeCount ? "red" : "green"} />
        <SummaryCard label="資料逾時" value={`${offlineCount}`} detail={connected ? "即時串流已連線" : "等待即時串流"} icon="offline" accent={offlineCount ? "amber" : "blue"} />
      </section>
      <section className="section-block">
        <div className="section-heading"><div><h2>產線拓樸</h2><p>選擇設備查看即時數值與警報明細</p></div><span className={`stream-status ${connected ? "connected" : ""}`}><i />{connected ? "即時更新" : "即時串流未連線"}</span></div>
        {!lines?.lines.length ? <EmptyState title="目前沒有產線資料" detail="請確認監控 API 已啟動。" /> : <div className="lines-grid">{lines.lines.map((line) => <div className="line-panel" key={line.code}><div className="line-heading"><div><span className="line-code">產線代碼 {line.code}</span><h3>{line.name}</h3></div><span className="line-count">{line.equipment.length} 台設備</span></div><div className="flow-track" aria-label={`${line.name} 設備順序`}>{line.equipment.map((item, index) => <div className="flow-unit" key={item.code}><button className={`equipment-node node-${item.alarmLevel.toLowerCase()}`} onClick={() => navigate(`/equipment/${encodeURIComponent(item.code)}`)} aria-label={`查看${item.name} ${item.code}`}><span className={`device-glyph glyph-${deviceType(item.modelCode)}`}><Icon name={deviceType(item.modelCode)} size={17} /></span><span className="node-code-label">設備代碼</span><strong>{item.code}</strong><small>{item.name}</small><small>型號 {item.modelCode}</small><span className="node-status"><i />{item.stale ? "資料逾時" : stateText(item.operatingState)}</span>{item.activeAlarmCount > 0 && <span className="node-alarm-count">{item.activeAlarmCount} 警報</span>}</button>{index < line.equipment.length - 1 && <span className="flow-connector" aria-hidden="true"><i /></span>}</div>)}</div></div>)}</div>}
      </section>
      <section className="section-block card-section"><div className="section-heading"><div><h2>作用中警報</h2><p>依設備顯示尚未解除的警報</p></div><span className="counter-chip">{alarms.length}</span></div>{alarmError ? <ErrorNotice message={alarmError} onRetry={() => void load()} /> : alarms.length === 0 ? <EmptyState title="目前沒有作用中警報" detail="可選擇上方設備查看指標與歷史狀態，或開啟 AI 助手查詢維修經驗。" /> : <div className="alarm-list">{alarms.slice(0, 8).map((alarm) => <div className="alarm-row" key={alarm.occurrenceId}><div className={`alarm-mark ${alarm.severity.toLowerCase()}`} aria-hidden="true">{alarm.severity === "FAULT" ? "!" : "△"}</div><div className="alarm-main"><div><Link to={`/equipment/${encodeURIComponent(alarm.equipmentCode)}`} className="alarm-equipment">設備 {alarm.equipmentCode}</Link><span className="alarm-title">{alarm.title}</span></div><small>故障代碼 {alarm.code} · 型號 {alarm.modelCode} · 發生於 {timeLabel(alarm.raisedAt)}</small></div><div className="alarm-actions"><AlarmPill level={alarm.severity} /><button className="button button-secondary diagnose-button" onClick={() => navigate(`/assistant?equipment=${encodeURIComponent(alarm.equipmentCode)}&alarm=${encodeURIComponent(alarm.occurrenceId)}`)} aria-label={`診斷 ${alarm.equipmentCode} ${alarm.code}`}>AI 診斷</button></div></div>)}</div>}</section>
      <p className="data-time-note">最新狀態時間：{timeLabel(lines?.observedAt)}</p>
    </main>
  );
}

function SummaryCard({ label, value, detail, icon, accent }: { label: string; value: string; detail: string; icon: IconName; accent: string }) {
  return <article className="summary-card"><span className={`summary-icon accent-${accent}`}><Icon name={icon} size={18} /></span><div><span className="summary-label">{label}</span><strong>{value}</strong><small>{detail}</small></div></article>;
}

function deviceType(model: string): IconName { return model.startsWith("CV-") ? "conveyor" : model.startsWith("RB-") ? "robot" : "vision"; }
function stateText(state: string) { return ({ RUNNING: "運轉中", IDLE: "待機", STOPPED: "停止", MAINTENANCE: "維護中", OFFLINE: "離線" } as Record<string, string>)[state] || state; }
function errorText(cause: unknown) { return cause instanceof Error ? cause.message : "無法載入資料。"; }
