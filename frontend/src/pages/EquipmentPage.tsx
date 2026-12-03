import { lazy, Suspense, useEffect, useMemo, useState } from "react";
import * as echarts from "echarts/core";
import { LineChart } from "echarts/charts";
import { GridComponent, LegendComponent, TooltipComponent } from "echarts/components";
import { CanvasRenderer } from "echarts/renderers";
import type { EChartsOption } from "echarts";
import { Link, useNavigate, useParams } from "react-router";
import { api } from "../api";
import { AlarmPill, StatePill } from "../components/StatePill";
import { EmptyState, ErrorNotice, LoadingState, PageHeading } from "../components/LoadingState";
import { metricLabel, metricUnit, timeLabel } from "../lib/presentation";
import type { EquipmentDetails, TelemetryItem, User } from "../types";

echarts.use([LineChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer]);
const ReactECharts = lazy(() => import("echarts-for-react/lib/core"));

export function EquipmentPage({ user }: { user: User }) {
  const { code = "" } = useParams();
  const navigate = useNavigate();
  const [equipment, setEquipment] = useState<EquipmentDetails | null>(null);
  const [samples, setSamples] = useState<TelemetryItem[]>([]);
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(true);

  const load = async () => {
    setLoading(true);
    setError("");
    try {
      const [details, telemetry] = await Promise.all([api.equipment(code), api.telemetry(code, 60)]);
      setEquipment(details);
      setSamples(telemetry.items);
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "無法載入設備資料。");
    } finally { setLoading(false); }
  };

  useEffect(() => { void load(); }, [code]);

  const chartOption = useMemo<EChartsOption>(() => {
    const metricKeys = [...new Set(samples.flatMap((sample) => Object.keys(sample.metrics).filter((key) => typeof sample.metrics[key] === "number")))].slice(0, 3);
    return {
      animation: false,
      color: ["#167d89", "#d99a42", "#6577a8"],
      grid: { left: 52, right: 20, top: 24, bottom: 36 },
      tooltip: { trigger: "axis", backgroundColor: "#10202b", borderWidth: 0, textStyle: { color: "#fff" } },
      legend: { top: 0, right: 12, icon: "circle", itemWidth: 7, textStyle: { color: "#667782", fontSize: 12 }, data: metricKeys.map(metricLabel) },
      xAxis: { type: "category", boundaryGap: false, data: samples.map((sample) => new Date(sample.sampledAt).toLocaleTimeString("zh-TW", { timeZone: "Asia/Taipei", hour: "2-digit", minute: "2-digit" })), axisLabel: { color: "#80909a", hideOverlap: true }, axisLine: { lineStyle: { color: "#dbe2e5" } }, axisTick: { show: false } },
      yAxis: { type: "value", scale: true, axisLabel: { color: "#80909a" }, splitLine: { lineStyle: { color: "#edf0f1" } } },
      series: metricKeys.map((key) => ({ name: metricLabel(key), type: "line", smooth: true, showSymbol: false, lineStyle: { width: 2 }, areaStyle: { opacity: 0.06 }, data: samples.map((sample) => typeof sample.metrics[key] === "number" ? sample.metrics[key] as number : null) })),
    };
  }, [samples]);

  if (loading) return <main className="page"><LoadingState label={`正在載入 ${code} 設備資料…`} /></main>;
  if (error || !equipment) return <main className="page"><PageHeading title={code || "設備明細"} /><ErrorNotice message={error || "找不到設備。"} onRetry={() => void load()} /><Link className="text-link back-link" to="/monitoring">← 回到產線監控</Link></main>;

  const numericMetrics = Object.entries(equipment.metrics).filter(([, value]) => typeof value === "number" || typeof value === "boolean");
  return <main className="page">
    <div className="breadcrumb"><Link to="/monitoring">產線監控</Link><span>/</span><span>{equipment.code}</span></div>
    <PageHeading eyebrow={`${equipment.lineCode} · ${equipment.modelCode}`} title={equipment.name} detail={`${equipment.code} 設備明細`} action={<div className="equipment-heading-actions">{user.role !== "VIEWER" && <Link className="button button-secondary" to={`/workspace?equipment=${encodeURIComponent(equipment.code)}`}>開始／接續維修</Link>}<button className="button button-primary" onClick={() => navigate(`/assistant?equipment=${encodeURIComponent(equipment.code)}&alarms=${equipment.activeAlarms.map((alarm) => alarm.occurrenceId).join(",")}`)}>用 AI 助手診斷 <span aria-hidden="true">↗</span></button></div>} />
    <p className="workflow-hint">先確認指標與警報，再按「用 AI 助手診斷」取得排查方向。維修完成後，<Link className="text-link" to="/maintenance">前往維修紀錄</Link>保存實際處理結果。</p><section className="equipment-summary-panel"><div className="equipment-summary-main"><span className="eyebrow">目前狀態</span><div className="summary-pills"><StatePill state={equipment.operatingState} stale={equipment.stale} /><AlarmPill level={equipment.alarmLevel} /></div><p>狀態更新於 {timeLabel(equipment.observedAt)}</p></div><div className="equipment-summary-facts"><div><small>產線代碼</small><strong>{equipment.lineCode}</strong></div><div><small>設備型號</small><strong>{equipment.modelCode}</strong></div><div><small>上游設備代碼</small><strong>{equipment.upstreamEquipmentCode || "無"}</strong></div><div><small>作用中警報</small><strong>{equipment.activeAlarmCount} 組</strong></div></div></section>
    <section className="equipment-content-grid"><div className="section-block card-section"><div className="section-heading"><div><h2>即時指標</h2><p>取自最新設備快照</p></div><button className="small-refresh" onClick={() => void load()}>更新</button></div>{numericMetrics.length ? <div className="metric-grid">{numericMetrics.map(([key, value]) => <div className="metric-tile" key={key}><small>{metricLabel(key)}</small><strong>{typeof value === "boolean" ? (value ? "已連線" : "未連線") : Number(value).toLocaleString("zh-TW", { maximumFractionDigits: 2 })}<em>{typeof value === "boolean" ? "" : metricUnit(key)}</em></strong></div>)}</div> : <EmptyState title="目前沒有指標資料" />}</div><div className="section-block card-section"><div className="section-heading"><div><h2>近期趨勢</h2><p>近 60 分鐘，最多顯示三項數值</p></div><span className="counter-chip">{samples.length} 筆</span></div>{samples.length > 1 && Object.values(chartOption.series ?? {}).length ? <Suspense fallback={<LoadingState label="正在載入圖表…" />}><ReactECharts echarts={echarts} option={chartOption} style={{ height: 280, width: "100%" }} notMerge lazyUpdate /></Suspense> : <EmptyState title="尚無足夠趨勢資料" detail="資料累積後會在此顯示。" />}</div></section>
    <section className="section-block card-section"><div className="section-heading"><div><h2>作用中警報</h2><p>警報與設備運轉狀態分開呈現</p></div><span className="counter-chip">{equipment.activeAlarms.length}</span></div>{equipment.activeAlarms.length === 0 ? <EmptyState title="目前沒有作用中警報" /> : <div className="alarm-list">{equipment.activeAlarms.map((alarm) => <div className="alarm-row" key={alarm.occurrenceId}><div className={`alarm-mark ${alarm.severity.toLowerCase()}`}>{alarm.severity === "FAULT" ? "!" : "△"}</div><div className="alarm-main"><div><strong className="alarm-equipment">故障代碼 {alarm.code}</strong><span className="alarm-title">{alarm.title}</span></div><small>設備型號 {alarm.modelCode} · 發生於 {timeLabel(alarm.raisedAt)}</small></div><AlarmPill level={alarm.severity} /></div>)}</div>}</section>
    <p className="data-time-note">趨勢時間以台北時區顯示。共收到 {samples.length} 筆資料。</p>
  </main>;
}
