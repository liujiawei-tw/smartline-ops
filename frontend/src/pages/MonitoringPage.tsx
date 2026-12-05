import { useCallback, useEffect, useRef, useState } from "react";
import { Link } from "react-router";
import { api, ApiError, openMonitoringStream } from "../api";
import { AlarmPill, StatePill } from "../components/StatePill";
import { DeviceGlyph } from "../components/equipment/DeviceGlyph";
import { Icon } from "../components/Icon";
import { EmptyState, ErrorNotice, LoadingState, PageHeading } from "../components/LoadingState";
import { AlarmAssociationConfirm } from "../components/maintenance/AlarmAssociationConfirm";
import { timeLabel } from "../lib/presentation";
import { associationPromptFromError, type AlarmAssociationPrompt } from "../lib/alarmAssociation";
import type { Alarm, IncidentSummary, LinesResponse, MaintenanceRequestCandidate, PendingEquipmentReport, EquipmentSummary, User } from "../types";

export function MonitoringPage({ user, management = false }: { user: User; management?: boolean }) {
  const [lines, setLines] = useState<LinesResponse | null>(null);
  const [alarms, setAlarms] = useState<Alarm[]>([]);
  const [activeCases, setActiveCases] = useState<IncidentSummary[]>([]);
  const [caseError, setCaseError] = useState("");
  const [caseLoaded, setCaseLoaded] = useState(false);
  const [equipmentFilter, setEquipmentFilter] = useState<"all" | "attention" | "normal">("all");
  const [selectedCode, setSelectedCode] = useState("");
  const [equipmentQuery,setEquipmentQuery]=useState("");
  const [pendingReports, setPendingReports] = useState<PendingEquipmentReport[]>([]);
  const [reported, setReported] = useState<Record<string, string | null>>({});
  const [topologyOpen, setTopologyOpen] = useState(false);
  const [loading, setLoading] = useState(true);
  const [lineError, setLineError] = useState("");
  const [alarmError, setAlarmError] = useState("");
  const [connected, setConnected] = useState(false);
  const [busyCode, setBusyCode] = useState("");
  const [requestMessage, setRequestMessage] = useState<{ text: string; incidentId?: string; incidentNo?: string; candidates?: MaintenanceRequestCandidate[]; equipmentCode?: string; association?: AlarmAssociationPrompt | null; isError?: boolean } | null>(null);
  const requestIds = useRef(new Map<string, string>());

  const inFlight = useRef(new Map<string, Promise<void>>());
  const load = useCallback(async (scope: "all"|"equipment"|"alarms"|"cases" = "all") => {
    const jobs: Promise<void>[]=[];
    const run=(key:string,job:()=>Promise<void>)=>{
      const existing = inFlight.current.get(key);
      if (existing) { jobs.push(existing); return; }
      const pending = job().finally(() => inFlight.current.delete(key));
      inFlight.current.set(key, pending);
      jobs.push(pending);
    };
    if(scope==="all"||scope==="equipment")run("equipment",async()=>{try{setLines(await api.lines());setLineError("");}catch(cause){setLineError(errorText(cause));}});
    if(scope==="all"||scope==="alarms")run("alarms",async()=>{try{const first=await api.alarms();const all=[...first.items];for(let page=1;page<first.totalPages;page++){all.push(...(await api.alarms(undefined,page)).items);}setAlarms([...new Map(all.map(item=>[item.occurrenceId,item])).values()]);setAlarmError("");}catch(cause){setAlarmError(errorText(cause));}});
    if(scope==="all"||scope==="cases")run("cases",async()=>{try{const [cases,pending]=await Promise.all([api.activeIncidents(),user.role === "OPERATOR" ? api.pendingReports() : Promise.resolve([])]);setActiveCases(cases);setPendingReports(pending);setReported({});setCaseLoaded(true);setCaseError("");}catch(cause){setCaseError(errorText(cause));}});
    await Promise.allSettled(jobs);if(scope==="all")setLoading(false);
  }, [user.role]);
  useEffect(()=>{
    void load();let timer:number|undefined;let live=false,lastReconcile=Date.now();
    const dirty=new Set<"equipment"|"alarms"|"cases">();
    const close=openMonitoringStream(event=>{
      if(event.type==="snapshot"){dirty.add("equipment");dirty.add("alarms");dirty.add("cases");}
      else dirty.add(event.type==="maintenance.changed"?"cases":event.type==="alarm.changed"?"alarms":"equipment");
      if(timer===undefined)timer=window.setTimeout(()=>{timer=undefined;if(document.visibilityState==="visible"){const scopes=[...dirty];dirty.clear();for(const scope of scopes)void load(scope);}},450);
    },value=>{live=value;setConnected(value);});
    const poll=window.setInterval(()=>{if(document.visibilityState==="visible"&&(!live||Date.now()-lastReconcile>15000)){lastReconcile=Date.now();void load();}},5000);
    const focus=()=>{if(document.visibilityState==="visible")void load();};document.addEventListener("visibilitychange",focus);
    return()=>{close();window.clearTimeout(timer);window.clearInterval(poll);document.removeEventListener("visibilitychange",focus);};
  },[load]);
  if (loading) return <main className="page"><LoadingState label="正在同步產線狀態…" /></main>;
  const equipment = lines?.lines.flatMap((line) => line.equipment) ?? [];
  const isOperator = user.role === "OPERATOR";
  const isAdmin = user.role === "ADMIN" && management;
  const valid = !lineError && !!lines;
  const casesValid = caseLoaded && !caseError;
  const relatedCases = (code: string) => activeCases.filter(item => item.equipmentCode === code);
  const needsAttention = (item: EquipmentSummary) => !valid || item.activeAlarmCount > 0 || item.alarmLevel !== "NONE" || item.stale || item.operatingState === "OFFLINE" || relatedCases(item.code).length > 0 || pendingReports.some(report => report.equipmentCode === item.code);
  const running = equipment.filter(item => !item.stale && item.operatingState === "RUNNING" && item.alarmLevel === "NONE");
  const attention = equipment.filter(needsAttention);
  const selected = equipment.find(item => item.code === selectedCode) || attention[0] || equipment[0];
  const ordered = [...equipment].sort((a,b) => Number(needsAttention(b))-Number(needsAttention(a)) || Number(b.alarmLevel==="FAULT")-Number(a.alarmLevel==="FAULT") || a.code.localeCompare(b.code));
  const visible = ordered.filter(item => (equipmentFilter === "all" || (equipmentFilter === "attention" ? needsAttention(item) : !needsAttention(item))) && [item.code,item.name,item.lineCode,item.modelCode].some(value=>value.toLowerCase().includes(equipmentQuery.trim().toLowerCase())));
  const pendingCases = activeCases.filter(item => item.status === "OPEN");
  const deliveryCases = activeCases.filter(item => item.status === "RESOLVED");
  const casePath = (id: string, complete = false) => isOperator ? `/maintenance/${id}` : `/workspace/${id}${complete ? "?panel=complete" : ""}`;
  const devicePath = (code: string) => `/equipment/${encodeURIComponent(code)}`;
  const state = (item: EquipmentSummary) => !valid || item.stale ? "資料逾時／不可用" : item.alarmLevel === "FAULT" ? `故障 · ${stateText(item.operatingState)}` : item.alarmLevel === "WARNING" ? `警告 · ${stateText(item.operatingState)}` : stateText(item.operatingState);
  const reportEquipment = async (code: string, incidentId?: string, _associationConfirmed = false, newRequest = false) => {
    if (busyCode) return;
    if (newRequest) requestIds.current.delete(code);
    setBusyCode(code); setRequestMessage(null);
    try {
      const clientRequestId = requestIds.current.get(code) || crypto.randomUUID();
      requestIds.current.set(code, clientRequestId);
      const result = await api.requestMaintenance({ equipmentCode: code, clientRequestId, incidentId });
      requestIds.current.delete(code);
      setReported(current => ({ ...current, [code]: result.incident?.id || null }));
      void load("cases");
      setRequestMessage(result.incident ? { text: `${result.incident.incidentNo} 已記錄 · ${equipmentStatus(result.incident.status)}`, incidentId: result.incident.id, incidentNo: result.incident.incidentNo, equipmentCode: code } : { text: "已保存現場回報，等待工程師核對歸屬，可在我的報修查看。", equipmentCode: code });
    } catch (cause) {
      const message = cause instanceof Error ? cause.message : "報修尚未送出。請重試或查看我的報修。";
      const candidates = cause instanceof ApiError ? cause.candidateIncidents || [] : [];
      const association = associationPromptFromError(cause, code, incidentId);
      setRequestMessage({ text: association ? "事件新增了警報，請核對清單後再確認關聯。" : candidates.length ? "此設備有多筆未結案事件，請選擇要補充的事件：" : message, candidates, equipmentCode: code, association, isError: true });
    } finally { setBusyCode(""); }
  };

  const topology = <section className="fluid-plant" aria-label="即時產線">
    <div className="section-heading"><div><h2>即時產線</h2><p>選取設備，原地查看目前狀態</p></div><span className={`stream-status ${connected ? "connected" : ""}`}><i/>{connected ? "即時更新" : "串流未連線"}</span></div>
    {!lines?.lines.length ? <EmptyState title="目前沒有可用產線資料"/> : lines.lines.map(line => <section className="fluid-line" key={line.code}><header><strong>{line.name}</strong><small>{line.code}</small></header><div className="fluid-line-devices">{line.equipment.map((item,index) => <div className="fluid-line-unit" key={item.code}><button type="button" className={`fluid-machine ${selected?.code === item.code ? "is-selected" : ""}`} aria-pressed={selected?.code === item.code} onClick={() => setSelectedCode(item.code)}><DeviceGlyph modelCode={item.modelCode} fault={valid && !item.stale && item.alarmLevel === "FAULT"}/><strong>{item.name}</strong><small>{item.code}</small><span className={`fluid-machine-status ${!valid || item.stale ? "unknown" : item.alarmLevel === "FAULT" ? "fault" : item.operatingState === "RUNNING" && item.alarmLevel === "NONE" ? "normal" : "unknown"}`}>{state(item)}</span></button>{index < line.equipment.length-1 && <span className="fluid-flow-arrow" aria-hidden="true">→</span>}</div>)}</div></section>)}
  </section>;
  const detail = selected && <aside className="fluid-inspector" aria-label="所選設備"><div className="fluid-inspector-visual"><DeviceGlyph modelCode={selected.modelCode} fault={valid && !selected.stale && selected.alarmLevel==="FAULT"}/></div><small>{selected.lineCode} · {selected.code}</small><h2>{selected.name}</h2><StatePill state={selected.operatingState} stale={!valid || selected.stale}/><p>{state(selected)}</p><h3>{valid&&!selected.stale?"作用中警報":"最後已知警報"}</h3>{alarmError ? <p>警報資料暫時不可用</p> : alarms.filter(item => item.equipmentCode===selected.code).map(item => <div className="fluid-inspector-alarm" key={item.occurrenceId}><AlarmPill level={item.severity} stale={!valid || selected.stale}/><span>{item.code} · {item.title}</span></div>)}{!alarmError && !alarms.some(item => item.equipmentCode===selected.code) && <p>{valid && !selected.stale ? "未取得作用中警報" : "無有效即時警報資料"}</p>}<h3>維修進度</h3>{!casesValid ? <p>案件資料暫時不可用</p> : relatedCases(selected.code).length ? relatedCases(selected.code).map(item => <Link className="fluid-case-link" key={item.id} to={casePath(item.id,item.status==="RESOLVED")}><span><strong>{equipmentStatus(item.status)}</strong><small>{item.assignedUserName || "尚未指派"} · {item.incidentNo}</small></span><Icon name="chevron"/></Link>) : <p>尚無未結案維修事件</p>}<Link className="button button-primary" to={devicePath(selected.code)}>查看設備明細</Link><Link className="button button-secondary" to={`/assistant?equipment=${encodeURIComponent(selected.code)}`}><Icon name="assistant"/>詢問 AI</Link><small>最後快照：{timeLabel(selected.observedAt)}</small></aside>;
  return <main className={`page fluid-monitor ${isOperator ? "fluid-field" : "fluid-factory"}`}>
    <PageHeading eyebrow={isOperator ? "現場作業" : "即時產線"} title={isOperator ? "設備狀況" : isAdmin ? "工廠總覽" : "產線監控"} detail={valid ? "以目前設備狀況與維修進度為準" : "目前無法確認最新設備狀況"} action={<button className="button button-secondary" onClick={() => void load()}><Icon name="refresh"/>更新</button>}/>
    {(lineError || alarmError || caseError) && <ErrorNotice message={lineError || alarmError || caseError} onRetry={() => void load()}/>}
    <div className="fluid-summary"><div><small>目前需要關注</small><h2>{valid && casesValid && !alarmError ? `${attention.length} 台設備` : "資料尚未確認"}</h2><p>{valid ? `${running.length} 台正常運轉 · ${equipment.filter(item=>item.stale||item.operatingState==="OFFLINE").length} 台逾時／離線` : "不將最後已知資料視為目前正常"}</p></div>{!isOperator && <div className="fluid-summary-links"><Link to="/workspace?queue=pending"><strong>{casesValid ? pendingCases.length : "—"}</strong><small>待接手</small></Link><Link to="/workspace?queue=delivery"><strong>{casesValid ? deliveryCases.length : "—"}</strong><small>待交付</small></Link></div>}</div>
    {isOperator ? <>
      <label className="fluid-management-search">找設備<input type="search" value={equipmentQuery} onChange={event=>setEquipmentQuery(event.target.value)} placeholder="名稱、代碼、產線"/></label><div className="fluid-filter" role="group" aria-label="設備篩選">{([{key:"all",label:"全部"},{key:"attention",label:"需要注意"},{key:"normal",label:"其他設備"}] as const).map(item=><button type="button" key={item.key} aria-pressed={equipmentFilter===item.key} onClick={()=>setEquipmentFilter(item.key)}>{item.label}</button>)}</div>
      {requestMessage && <div className={`operator-request-result${requestMessage.isError ? " is-error" : ""}`} role={requestMessage.isError ? "alert" : "status"} aria-live={requestMessage.isError ? "assertive" : "polite"}><span>{requestMessage.text}</span>{requestMessage.association && <AlarmAssociationConfirm {...requestMessage.association} busy={Boolean(busyCode)} confirmLabel="確認關聯以上新警報並報修" onConfirm={() => void reportEquipment(requestMessage.equipmentCode || requestMessage.association!.equipmentCode, requestMessage.association!.incidentId, true, true)} onCancel={() => setRequestMessage(null)} />}{requestMessage.candidates?.length ? <ul className="operator-candidates">{requestMessage.candidates.map((candidate) => <li key={candidate.id}><button type="button" className="button button-secondary" disabled={Boolean(busyCode)} onClick={() => requestMessage.equipmentCode && void reportEquipment(requestMessage.equipmentCode, candidate.id, false, true)}><strong>{candidate.incidentNo}</strong><span>{equipmentStatus(candidate.status)} · 設備 {candidate.equipmentCode}</span></button></li>)}</ul> : null}<div>{requestMessage.incidentId && <Link className="button button-primary" to={`/maintenance/${requestMessage.incidentId}`}>查看處理進度</Link>}{requestMessage.isError && !requestMessage.association && !requestMessage.candidates?.length && requestMessage.equipmentCode && <button type="button" className="button button-secondary" disabled={Boolean(busyCode)} onClick={() => void reportEquipment(requestMessage.equipmentCode!)}>重試報修</button>}<Link className="button button-secondary" to="/maintenance?mine=1">我的報修</Link></div></div>}
      <section className="fluid-device-list" aria-label="設備清單">{visible.map(item => {
        const cases = relatedCases(item.code), pending = pendingReports.some(report=>report.equipmentCode===item.code), saved = Object.hasOwn(reported,item.code);
        const urgent = needsAttention(item);
        return <article className={`fluid-field-device ${urgent ? "needs-attention" : ""}`} key={item.code}><Link className="fluid-field-identity" to={devicePath(item.code)}><DeviceGlyph modelCode={item.modelCode} fault={valid&&!item.stale&&item.alarmLevel==="FAULT"}/><div><small>{item.lineCode} · {item.code}</small><h2>{item.name}</h2><span className={`fluid-machine-status ${!valid||item.stale?"unknown":item.alarmLevel==="FAULT"?"fault":item.operatingState==="RUNNING"&&item.alarmLevel==="NONE"?"normal":"unknown"}`}>{state(item)}</span></div><Icon name="chevron"/></Link>{urgent && <div className="fluid-field-body">{!alarmError && alarms.filter(alarm=>alarm.equipmentCode===item.code).map(alarm=><p key={alarm.occurrenceId}>{alarm.code} · {alarm.title}</p>)}{!valid||item.stale ? <small>最後快照：{timeLabel(item.observedAt)}</small> : <small>{item.activeAlarmCount} 組作用中警報</small>}</div>}<div className="fluid-field-actions">{cases.length === 1 && casesValid ? <><Link className="button button-secondary" to={casePath(cases[0].id)}>{equipmentStatus(cases[0].status)} · 查看進度</Link><Link className="text-link" to={devicePath(item.code)}>補充現場觀察</Link></> : cases.length>1 && casesValid ? <><Link className="button button-secondary" to={`/maintenance?equipmentCode=${encodeURIComponent(item.code)}`}>查看 {cases.length} 筆維修事件</Link><Link className="text-link" to={devicePath(item.code)}>補充現場觀察</Link></> : pending || saved ? <Link className="button button-secondary" to={reported[item.code] ? casePath(reported[item.code]!) : "/maintenance?mine=1"}>已保存回報 · 查看進度</Link> : urgent && casesValid && valid && !item.stale && item.activeAlarmCount > 0 ? <><button type="button" className="button button-primary" disabled={Boolean(busyCode)||!navigator.onLine} onClick={()=>void reportEquipment(item.code)}>{busyCode===item.code?"正在通知…":"通知維修"}</button><Link className="text-link" to={devicePath(item.code)}>補充現場觀察</Link></> : <Link className="button button-secondary" to={devicePath(item.code)}>回報異常／設備明細</Link>}</div></article>;
      })}{!visible.length && <EmptyState title={valid ? "沒有符合條件的設備" : "設備資料暫時不可用"}/>}</section>
      <details className="fluid-topology-disclosure" open={topologyOpen} onToggle={event=>setTopologyOpen(event.currentTarget.open)}><summary>查看產線拓樸</summary>{topologyOpen && <div className="fluid-plant-layout">{topology}{detail}</div>}</details>
    </> : <>
      <div className="fluid-plant-layout">{topology}{detail}</div>
      <section className="fluid-exceptions"><div className="section-heading"><h2>需要關注</h2><Link className="text-link" to="/workspace">維修管理</Link></div>{attention.map(item=><button type="button" className="fluid-exception-row" key={item.code} onClick={()=>{setSelectedCode(item.code);document.querySelector(".fluid-plant-layout")?.scrollIntoView({block:"start",behavior:"smooth"});}}><span className={`fluid-signal ${item.alarmLevel==="FAULT"&&valid&&!item.stale?"fault":"unknown"}`}/><span><strong>{item.name}</strong><small>{state(item)} · {casesValid ? relatedCases(item.code).map(c=>equipmentStatus(c.status)).join("／") || "尚未建立案件" : "案件狀態未確認"}</small></span><Icon name="chevron"/></button>)}{!attention.length && <p>{valid&&casesValid&&!alarmError?"目前未發現需關注的設備":"資料尚未確認"}</p>}</section>
      <details className="fluid-topology-disclosure"><summary>{valid&&!alarmError?"全部作用中警報":"最後已知警報"}（{alarmError?"未知":alarms.length}）</summary>{alarms.map(alarm=><div className="fluid-exception-row" key={alarm.occurrenceId}><AlarmPill level={alarm.severity}/><span><strong>{alarm.equipmentCode} · {alarm.title}</strong><small>{alarm.code} · {timeLabel(alarm.raisedAt)}</small></span><Link to={`/assistant?equipment=${encodeURIComponent(alarm.equipmentCode)}&alarm=${encodeURIComponent(alarm.occurrenceId)}`}>AI 診斷</Link></div>)}</details>
    </>}
    <p className="data-time-note">最後產線快照：{timeLabel(lines?.observedAt)}</p>
  </main>;
}

function stateText(state: string) { return ({ RUNNING: "運轉中", IDLE: "待機", STOPPED: "停止", MAINTENANCE: "維護中", OFFLINE: "離線" } as Record<string, string>)[state] || state; }
function equipmentStatus(status: MaintenanceRequestCandidate["status"]) { return ({ OPEN: "待處理", DIAGNOSING: "處理中", IN_REPAIR: "處理中", RESOLVED: "待交付", CLOSED: "已結案" })[status]; }
function errorText(cause: unknown) { return cause instanceof Error ? cause.message : "無法載入資料。"; }
