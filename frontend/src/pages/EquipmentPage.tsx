import { lazy, Suspense, useEffect, useMemo, useRef, useState } from "react";
import * as echarts from "echarts/core";
import { LineChart } from "echarts/charts";
import { GridComponent, LegendComponent, TooltipComponent } from "echarts/components";
import { CanvasRenderer } from "echarts/renderers";
import type { EChartsOption } from "echarts";
import { Link, useNavigate, useParams } from "react-router";
import { api, ApiError, openMonitoringStream } from "../api";
import { AlarmPill, StatePill } from "../components/StatePill";
import { EmptyState, ErrorNotice, LoadingState, PageHeading } from "../components/LoadingState";
import { AlarmAssociationConfirm } from "../components/maintenance/AlarmAssociationConfirm";
import { metricLabel, metricUnit, timeLabel } from "../lib/presentation";
import { associationPromptFromError, type AlarmAssociationPrompt } from "../lib/alarmAssociation";
import type { EquipmentDetails, IncidentSummary, MaintenanceRequestCandidate, TelemetryItem, User } from "../types";
import { DeviceGlyph } from "../components/equipment/DeviceGlyph";
import { EquipmentReadout } from "../components/equipment/EquipmentReadout";

echarts.use([LineChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer]);
const ReactECharts = lazy(() => import("echarts-for-react/lib/core"));

export function EquipmentPage({ user }: { user: User }) {
  const { code = "" } = useParams();
  return <EquipmentDetail key={code} user={user} code={code}/>;
}
function EquipmentDetail({user,code}:{user:User;code:string}) {
  const navigate = useNavigate();
  const [equipment, setEquipment] = useState<EquipmentDetails | null>(null);
  const [activeCases, setActiveCases] = useState<IncidentSummary[]>([]);
  const activeCode = useRef(code);
  activeCode.current = code;
  const mounted = useRef(true);
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; }; }, []);
  const [casesUnavailable,setCasesUnavailable] = useState(true);
  const [trendUnavailable,setTrendUnavailable] = useState(false);
  const equipmentSequence = useRef(0);
  const caseSequence = useRef(0);
  const trendSequence = useRef(0);
  const [samples, setSamples] = useState<TelemetryItem[]>([]);
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(true);
  const [requestDescription, setRequestDescription] = useState("");
  const [requestOpen, setRequestOpen] = useState(false);
  const [requestBusy, setRequestBusy] = useState(false);
  const [requestError, setRequestError] = useState("");
  const [requestCandidates, setRequestCandidates] = useState<MaintenanceRequestCandidate[]>([]);
  const [associationPrompt, setAssociationPrompt] = useState<AlarmAssociationPrompt | null>(null);
  const [pendingReportNotice, setPendingReportNotice] = useState("");
  const [requestedIncident, setRequestedIncident] = useState<{ id: string; incidentNo: string; status: string } | null>(null);
  const [acceptError, setAcceptError] = useState("");
  const [acceptCandidates, setAcceptCandidates] = useState<MaintenanceRequestCandidate[]>([]);
  const requestId = useRef(crypto.randomUUID());
  const acceptRequestId = useRef(crypto.randomUUID());
  const isOperator = user.role === "OPERATOR";

  const load = async () => {
    const seq = ++equipmentSequence.current, trendSeq = ++trendSequence.current;
    if (!equipment) setLoading(true);
    setError("");
    try {
      const [details, telemetry] = await Promise.allSettled([api.equipment(code), api.telemetry(code, 60)]);
      if (activeCode.current !== code || seq !== equipmentSequence.current) return;
      if (details.status === "rejected") throw details.reason;
      setEquipment(details.value);
      if (trendSeq === trendSequence.current) { if (telemetry.status === "fulfilled") {setSamples(telemetry.value.items);setTrendUnavailable(false);} else setTrendUnavailable(true); }
    } catch (cause) {
      if (activeCode.current === code && seq === equipmentSequence.current) { setError(cause instanceof Error ? cause.message : "無法載入設備資料。"); setEquipment(current => current ? {...current, stale:true} : null); }
    } finally { if (activeCode.current === code) setLoading(false); }
  };

  useEffect(() => {
    let alive = true;
    let timer: number | undefined;
    let inFlight = false;
    const refresh = async () => {
      if (!alive || inFlight || document.visibilityState !== "visible") return;
      inFlight = true;
      const seq = ++equipmentSequence.current;
      try {
        const next = await api.equipment(code);
        if (alive && seq === equipmentSequence.current) { setEquipment(next); setError(""); setLoading(false); }
      } catch { if (alive && seq === equipmentSequence.current) { setEquipment(current => current ? { ...current, stale: true } : null); setError("即時設備資料暫時不可用。"); } }
      finally { inFlight = false; }
    };
    const refreshCases = async () => {
      const seq = ++caseSequence.current;
      try { const items = await api.activeIncidents(code); if (alive && seq === caseSequence.current) {setActiveCases(items);setCasesUnavailable(false);} }
      catch { if(alive && seq === caseSequence.current)setCasesUnavailable(true); }
    };
    const refreshTrend = async () => { const seq = ++trendSequence.current; try { const result = await api.telemetry(code,60); if(alive && seq === trendSequence.current){setSamples(result.items);setTrendUnavailable(false);} } catch { if(alive && seq === trendSequence.current)setTrendUnavailable(true); } };
    setEquipment(null); setSamples([]); setActiveCases([]); setCasesUnavailable(true); setTrendUnavailable(false); setRequestOpen(false);setRequestDescription("");setRequestError("");setRequestCandidates([]);setAssociationPrompt(null);setAcceptError("");setAcceptCandidates([]);requestId.current=crypto.randomUUID();acceptRequestId.current=crypto.randomUUID(); setRequestedIncident(null); setPendingReportNotice("");
    void load(); void refreshCases();
    let live=false,lastReconcile=Date.now();
    const close = openMonitoringStream(event => {
      if(event.equipmentCodes?.length&&!event.equipmentCodes.includes(code))return;
      if(event.type==="maintenance.changed"){void refreshCases();return;}
      if (timer === undefined) timer = window.setTimeout(() => { timer = undefined; void refresh(); }, 500);
    }, value=>{live=value;});
    const poll = window.setInterval(() => { if(document.visibilityState==="visible"&&(!live||Date.now()-lastReconcile>15000)){lastReconcile=Date.now();void refresh();void refreshCases();void refreshTrend();} }, 5000);
    return () => { alive = false; close(); window.clearTimeout(timer); window.clearInterval(poll); };
  }, [code]);

  const sendRequest = async (incidentId?: string, _associationConfirmed = false, newRequest = false) => {
    if (!equipment || requestBusy || !isOperator) return;
    if (newRequest) requestId.current = crypto.randomUUID();
    const description = requestDescription.trim();
    if ((equipment.stale || equipment.activeAlarms.length === 0) && !description) { setRequestError("請簡短描述現場觀察到的異常。"); setRequestOpen(true); return; }
    setRequestBusy(true); setRequestError(""); setRequestedIncident(null); setPendingReportNotice("");
    try {
      const result = await api.requestMaintenance({ equipmentCode: equipment.code, description: description || undefined, clientRequestId: requestId.current, incidentId });
      if(!mounted.current || activeCode.current!==equipment.code)return;
      if (result.incident) setRequestedIncident({ id: result.incident.id, incidentNo: result.incident.incidentNo, status: result.incident.status });
      else setPendingReportNotice("已保存現場回報，等待工程師核對歸屬。");
      const seq = ++caseSequence.current; void api.activeIncidents(equipment.code).then(items => { if (activeCode.current === equipment.code && seq === caseSequence.current) {setActiveCases(items);setCasesUnavailable(false);} }).catch(() => {if(seq === caseSequence.current)setCasesUnavailable(true);});
      setRequestOpen(false); setRequestDescription(""); setRequestCandidates([]); setAssociationPrompt(null); requestId.current = crypto.randomUUID();
    } catch (cause) {
      const message = cause instanceof Error ? cause.message : "報修尚未送出，請重試。";
      const candidates = cause instanceof ApiError ? cause.candidateIncidents || [] : [];
      const association = associationPromptFromError(cause, equipment.code, incidentId);
      setRequestCandidates(candidates);
      if (association) { setAssociationPrompt(association); setRequestError("事件新增了警報，請核對清單後再確認關聯。"); }
      else setRequestError(candidates.length ? "此設備有多筆未結案事件，請選擇要追加現場觀察的案件。" : message);
      setRequestOpen(true);
    } finally { setRequestBusy(false); }
  };

  const acceptWork = async () => {
    if (!equipment || requestBusy || isOperator || equipment.stale || casesUnavailable) return;
    setRequestBusy(true); setAcceptError(""); setAcceptCandidates([]);
    try {
      const workflow = await api.acceptMaintenanceRequest({ equipmentCode: equipment.code, clientRequestId: acceptRequestId.current });
      if(!mounted.current || activeCode.current!==equipment.code)return;
      acceptRequestId.current = crypto.randomUUID();
      navigate(`/workspace/${workflow.incident.id}`);
    } catch (cause) {
      if (!mounted.current) return;
      if (cause instanceof ApiError && cause.code === "ALARM_ASSOCIATION_REQUIRED" && cause.candidateIncidents?.length === 1) {
        navigate(`/workspace/${cause.candidateIncidents[0].id}`);
      } else if (cause instanceof ApiError && cause.candidateIncidents?.length) {
        setAcceptCandidates(cause.candidateIncidents);
        setAcceptError("此設備有多筆未結案事件，請選擇要處理的事件。");
      } else setAcceptError(cause instanceof Error ? cause.message : "無法接手此設備維修，請查看既有事件。");
    }
    finally { setRequestBusy(false); }
  };

  const charts = useMemo<{key:string;option:EChartsOption}[]>(() => {
    const metricKeys = [...new Set(samples.flatMap((sample) => Object.keys(sample.metrics).filter((key) => typeof sample.metrics[key] === "number")))].slice(0, 3);
    return metricKeys.map(key => ({key, option: {
      animation: false,
      color: ["#167d89", "#d99a42", "#6577a8"],
      grid: { left: 52, right: 20, top: 24, bottom: 36 },
      tooltip: { trigger: "axis", backgroundColor: "#10202b", borderWidth: 0, textStyle: { color: "#fff" } },
      legend: { top: 0, right: 12, icon: "circle", itemWidth: 7, textStyle: { color: "#667782", fontSize: 12 }, data: [metricLabel(key)] },
      xAxis: { type: "category", boundaryGap: false, data: samples.map((sample) => new Date(sample.sampledAt).toLocaleTimeString("zh-TW", { timeZone: "Asia/Taipei", hour: "2-digit", minute: "2-digit" })), axisLabel: { color: "#80909a", hideOverlap: true }, axisLine: { lineStyle: { color: "#dbe2e5" } }, axisTick: { show: false } },
      yAxis: { type: "value", scale: true, axisLabel: { color: "#80909a" }, splitLine: { lineStyle: { color: "#edf0f1" } } },
      series: [{ name: metricLabel(key), type: "line", smooth: true, showSymbol: false, lineStyle: { width: 2 }, areaStyle: { opacity: 0.06 }, data: samples.map((sample) => typeof sample.metrics[key] === "number" ? sample.metrics[key] as number : null) }],
    }}));
  }, [samples]);

  if (loading) return <main className="page"><LoadingState label={`正在載入 ${code} 設備資料…`} /></main>;
  if (!equipment) return <main className="page"><PageHeading title={code || "設備明細"} /><ErrorNotice message={error || "找不到設備。"} onRetry={() => void load()} /><Link className="text-link back-link" to="/monitoring">← 回到產線監控</Link></main>;

  return <main className={`page equipment-detail-page fluid-equipment-detail${isOperator ? " operator-device-detail" : ""}`}>
    <div className="breadcrumb"><Link to="/monitoring">產線監控</Link><span>/</span><span>{equipment.code}</span></div>
    <div className="fluid-equipment-hero"><div className="fluid-device-detail-visual"><DeviceGlyph modelCode={equipment.modelCode} fault={!equipment.stale && equipment.alarmLevel === "FAULT"}/></div>
    <PageHeading eyebrow={`${equipment.lineCode} · ${equipment.modelCode}`} title={equipment.name} detail={`${equipment.code} 設備明細`} action={<div className="equipment-heading-actions">{isOperator && (activeCases.length === 1 ? <Link className="button button-primary" to={`/maintenance/${activeCases[0].id}`}>{equipmentStatus(activeCases[0].status)} · 查看進度</Link> : activeCases.length > 1 ? <><Link className="button button-secondary" to={`/maintenance?equipmentCode=${encodeURIComponent(equipment.code)}`}>查看維修事件</Link><button className="button button-primary" onClick={() => setRequestOpen(value => !value)}>補充現場觀察</button></> : equipment.activeAlarms.length > 0 ? <><button className="button button-primary" disabled={requestBusy || equipment.stale || casesUnavailable} onClick={() => void sendRequest()}>{requestBusy ? "正在送出…" : "通知維修"}</button><button className="button button-secondary" onClick={() => setRequestOpen(value => !value)}>補充現場觀察</button></> : <button className="button button-primary" onClick={() => setRequestOpen((value) => !value)}>回報設備異常</button>)}{!isOperator && (equipment.activeAlarmCount > 0 || equipment.stale || equipment.operatingState === "OFFLINE") && <button className="button button-primary" disabled={requestBusy || equipment.stale || casesUnavailable} onClick={() => void acceptWork()}>{requestBusy ? "正在接手…" : "接手處理"}</button>}<button className="button button-secondary" onClick={() => navigate(`/assistant?equipment=${encodeURIComponent(equipment.code)}&alarms=${equipment.activeAlarms.map((alarm) => alarm.occurrenceId).join(",")}`)}>詢問 AI<span aria-hidden="true">↗</span></button></div>} /></div>
    {acceptError && <section className="equipment-request-error" role="alert"><p>{acceptError}</p>{acceptCandidates.length > 0 && <ul className="equipment-request-candidates">{acceptCandidates.map((candidate) => <li key={candidate.id}><span>{candidate.incidentNo} · {equipmentStatus(candidate.status)} · {candidate.equipmentCode}</span><button type="button" className="button button-secondary" onClick={() => navigate(`/workspace/${candidate.id}`)}>查看並處理</button></li>)}</ul>}</section>}
    {isOperator && requestOpen && <section className="equipment-request-panel" aria-labelledby="equipment-request-title"><div><h2 id="equipment-request-title">回報 {equipment.code} 設備異常</h2><p>設備與目前告警會自動帶入。描述你現場觀察到的情況即可，不必先判斷原因。</p></div><label htmlFor="equipment-request-description">現場觀察{equipment.stale || equipment.activeAlarms.length === 0 ? "（必填）" : "（選填）"}<textarea id="equipment-request-description" value={requestDescription} maxLength={4000} rows={3} disabled={requestBusy} onChange={(event) => { setRequestDescription(event.target.value); requestId.current = crypto.randomUUID(); setRequestError(""); setRequestCandidates([]); setAssociationPrompt(null); }} placeholder="例如：設備停止，面板顯示異常聲音或燈號…" /></label>{requestError && <p role="alert" className="field-help">{requestError}</p>}{associationPrompt && <AlarmAssociationConfirm {...associationPrompt} busy={requestBusy} confirmDisabled={equipment.activeAlarms.length === 0 && !requestDescription.trim()} confirmLabel="確認關聯以上新警報並報修" onConfirm={() => void sendRequest(associationPrompt.incidentId, true, true)} onCancel={() => { setAssociationPrompt(null); setRequestError(""); }} />}{requestCandidates.length > 0 && <ul className="equipment-request-candidates">{requestCandidates.map((candidate) => <li key={candidate.id}><span>{candidate.incidentNo} · {equipmentStatus(candidate.status)} · {candidate.equipmentCode}</span><button type="button" className="button button-secondary" disabled={requestBusy} onClick={() => void sendRequest(candidate.id, false, true)}>追加至此事件</button></li>)}</ul>}{!associationPrompt && <div className="equipment-request-actions"><button className="button button-secondary" onClick={() => { setRequestOpen(false); setRequestError(""); setAssociationPrompt(null); }}>取消</button><button className="button button-primary" disabled={requestBusy || (equipment.activeAlarms.length === 0 && !requestDescription.trim())} onClick={() => void sendRequest()}>{requestBusy ? "正在送出…" : "送出報修"}</button></div>}</section>}
    {requestError && !requestOpen && <div className="equipment-request-error" role="alert"><p>{requestError}</p>{requestCandidates.length > 0 && <ul>{requestCandidates.map((candidate) => <li key={candidate.id}><span>{candidate.incidentNo} · {equipmentStatus(candidate.status)} · {candidate.equipmentCode}</span><button type="button" className="button button-secondary" disabled={requestBusy} onClick={() => void sendRequest(candidate.id)}>追加至此事件</button></li>)}</ul>}<Link to="/maintenance?mine=1" className="text-link">查看我的報修</Link></div>}
    {pendingReportNotice && <div className="success-notice" role="status">{pendingReportNotice} <Link to="/maintenance?mine=1">查看我的報修</Link></div>}
    {requestedIncident && <section className="equipment-request-success" role="status"><div><strong>{requestedIncident.incidentNo} 已報修</strong><span>已記錄 · {equipmentStatus(requestedIncident.status)}；可查看最新處理進度。</span></div><div><Link className="button button-primary" to={`/maintenance/${requestedIncident.id}`}>查看處理進度</Link><Link className="button button-secondary" to={`/equipment/${encodeURIComponent(equipment.code)}`}>回到設備</Link></div></section>}
    {error && <ErrorNotice message={error} onRetry={()=>void load()}/>}
    {equipment.stale&&<ErrorNotice message="設備快照已逾時，以下為最後已知資料。"/>}
    <section className="fluid-equipment-cases"><h2>目前維修</h2>{casesUnavailable?<p>案件資料暫時無法確認</p>:activeCases.length?activeCases.map(item=><Link key={item.id} className="fluid-case-link" to={isOperator?`/maintenance/${item.id}`:`/workspace/${item.id}${item.status==="RESOLVED"?"?panel=complete":""}`}><span><strong>{equipmentStatus(item.status)}</strong><small>{item.incidentNo} · {item.assignedUserName||"尚未指派"}</small></span>查看{isOperator?"進度":"工作"} →</Link>):<p>目前沒有未結案維修事件。</p>}{isOperator&&!requestOpen&&<button type="button" className="button button-secondary" disabled={requestBusy} onClick={()=>setRequestOpen(true)}>補充／回報現場觀察</button>}</section><section className="equipment-summary-panel"><div className="equipment-summary-main"><span className="eyebrow">目前狀態</span><div className="summary-pills"><StatePill state={equipment.operatingState} stale={equipment.stale} /><AlarmPill level={equipment.alarmLevel} stale={equipment.stale} /></div><p>狀態更新於 {timeLabel(equipment.observedAt)}</p></div><div className="equipment-summary-facts"><div><small>產線代碼</small><strong>{equipment.lineCode}</strong></div><div><small>設備型號</small><strong>{equipment.modelCode}</strong></div><div><small>上游設備代碼</small><strong>{equipment.upstreamEquipmentCode || "無"}</strong></div><div><small>{equipment.stale?"最後已知警報":"作用中警報"}</small><strong>{equipment.activeAlarmCount} 組</strong></div></div></section>
    <section className="section-block card-section"><div className="section-heading"><div><h2>{equipment.stale?"最後已知警報":"作用中警報"}</h2><p>警報與設備運轉狀態分開呈現</p></div><span className="counter-chip">{equipment.activeAlarms.length}</span></div>{equipment.activeAlarms.length === 0 ? <EmptyState title={equipment.stale?"最新警報狀態未知":"目前沒有作用中警報"} /> : <div className="alarm-list">{equipment.activeAlarms.map((alarm) => <div className="alarm-row" key={alarm.occurrenceId}><div className={`alarm-mark ${alarm.severity.toLowerCase()}`}>{alarm.severity === "FAULT" ? "!" : "△"}</div><div className="alarm-main"><div><strong className="alarm-equipment">故障代碼 {alarm.code}</strong><span className="alarm-title">{alarm.title}</span></div><small>設備型號 {alarm.modelCode} · 發生於 {timeLabel(alarm.raisedAt)}</small></div><AlarmPill level={alarm.severity} /></div>)}</div>}</section>
    <section className="equipment-content-grid"><div className="section-block card-section"><div className="section-heading"><div><h2>即時指標</h2><p>取自最新設備快照</p></div><button className="small-refresh" onClick={() => void load()}>更新</button></div><EquipmentReadout equipment={equipment} /></div><div className="section-block card-section"><div className="section-heading"><div><h2>近期趨勢</h2><p>近 60 分鐘，各指標使用獨立數值軸</p></div><span className="counter-chip">{samples.length} 筆</span></div>{trendUnavailable?<ErrorNotice message="趨勢資料暫時不可用。"/>:samples.length > 1 && charts.length ? <Suspense fallback={<LoadingState label="正在載入圖表…" />}>{charts.map(chart=><div key={chart.key}><h3>{metricLabel(chart.key)}{metricUnit(chart.key)?`（${metricUnit(chart.key)}）`:""}</h3><ReactECharts echarts={echarts} option={chart.option} style={{ height: 190, width: "100%" }} notMerge lazyUpdate /></div>)}</Suspense> : <EmptyState title="尚無足夠趨勢資料" detail="資料累積後會在此顯示。" />}</div></section>
    <p className="data-time-note">趨勢時間以台北時區顯示。共收到 {samples.length} 筆資料。</p>
  </main>;
}

function equipmentStatus(status: string) { return ({ OPEN: "待處理", DIAGNOSING: "處理中", IN_REPAIR: "處理中", RESOLVED: "維修完成・待交付", CLOSED: "已結案" } as Record<string, string>)[status] || status; }
