import { useCallback, useEffect, useRef, useState } from "react";
import { Link, useNavigate } from "react-router";
import { api, ApiError, openMonitoringStream } from "../api";
import { AlarmPill, StatePill } from "../components/StatePill";
import { StatCard } from "../components/ui/StatCard";
import { Icon, type IconName } from "../components/Icon";
import { EmptyState, ErrorNotice, LoadingState, PageHeading } from "../components/LoadingState";
import { AlarmAssociationConfirm } from "../components/maintenance/AlarmAssociationConfirm";
import { timeLabel } from "../lib/presentation";
import { associationPromptFromError, type AlarmAssociationPrompt } from "../lib/alarmAssociation";
import type { Alarm, IncidentSummary, LinesResponse, MaintenanceRequestCandidate, User } from "../types";

export function MonitoringPage({ user, management = false }: { user: User; management?: boolean }) {
  const navigate = useNavigate();
  const [lines, setLines] = useState<LinesResponse | null>(null);
  const [alarms, setAlarms] = useState<Alarm[]>([]);
  const [activeCases, setActiveCases] = useState<IncidentSummary[]>([]);
  const [caseError, setCaseError] = useState("");
  const [caseLoaded, setCaseLoaded] = useState(false);
  const [equipmentFilter, setEquipmentFilter] = useState<"all" | "running" | "fault" | "stale" | "attention" | "alarms">("all");
  const [loading, setLoading] = useState(true);
  const [lineError, setLineError] = useState("");
  const [alarmError, setAlarmError] = useState("");
  const [connected, setConnected] = useState(false);
  const [busyCode, setBusyCode] = useState("");
  const [requestMessage, setRequestMessage] = useState<{ text: string; incidentId?: string; incidentNo?: string; candidates?: MaintenanceRequestCandidate[]; equipmentCode?: string; association?: AlarmAssociationPrompt | null; isError?: boolean } | null>(null);
  const requestIds = useRef(new Map<string, string>());

  const inFlight = useRef(new Set<string>());
  const load = useCallback(async (scope: "all"|"equipment"|"alarms"|"cases" = "all") => {
    const jobs: Promise<void>[]=[];
    const run=(key:string,job:()=>Promise<void>)=>{
      if(inFlight.current.has(key))return;
      inFlight.current.add(key);jobs.push(job().finally(()=>inFlight.current.delete(key)));
    };
    if(scope==="all"||scope==="equipment")run("equipment",async()=>{try{setLines(await api.lines());setLineError("");}catch(cause){setLineError(errorText(cause));}});
    if(scope==="all"||scope==="alarms")run("alarms",async()=>{try{setAlarms((await api.alarms()).items);setAlarmError("");}catch(cause){setAlarmError(errorText(cause));}});
    if(scope==="all"||scope==="cases")run("cases",async()=>{try{setActiveCases(await api.activeIncidents());setCaseLoaded(true);setCaseError("");}catch(cause){setCaseError(errorText(cause));}});
    await Promise.allSettled(jobs);setLoading(false);
  }, []);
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
  const activeCount = equipment.reduce((count, item) => count + item.activeAlarmCount, 0);
  const stoppedCount = equipment.filter((item) => item.operatingState === "STOPPED").length;
  const offlineCount = equipment.filter((item) => item.operatingState === "OFFLINE" || item.stale).length;
  const isOperator = user.role === "OPERATOR";
  const isAdmin = user.role === "ADMIN" && management;
  const pendingCases = activeCases.filter(item => item.status === "OPEN").sort((a,b) => a.openedAt.localeCompare(b.openedAt));
  const deliveryCases = activeCases.filter(item => item.status === "RESOLVED");
  const staleEquipment = equipment.filter(item => item.stale || item.operatingState === "OFFLINE");
  const validEquipment = equipment.filter(item => !item.stale && item.operatingState !== "OFFLINE");
  const running = validEquipment.filter(item => item.operatingState === "RUNNING" && item.alarmLevel === "NONE");
  const faults = validEquipment.filter(item => item.alarmLevel === "FAULT");
  const unreportedFaults = caseLoaded && !caseError ? faults.filter(item => !activeCases.some(incident => incident.equipmentCode === item.code)) : [];
  const attention = equipment.filter(item => item.activeAlarmCount > 0 || item.stale || item.operatingState === "OFFLINE");
  const processingCases = activeCases.filter(item => item.status === "IN_REPAIR" || item.status === "DIAGNOSING");
  const showDevices = (filter: typeof equipmentFilter) => { setEquipmentFilter(filter); window.requestAnimationFrame(() => document.getElementById("equipment-list")?.scrollIntoView({ block: "start" })); };
  const filteredEquipment = equipmentFilter === "running" ? running : equipmentFilter === "fault" ? faults : equipmentFilter === "stale" ? staleEquipment : equipmentFilter === "attention" ? attention : equipmentFilter === "alarms" ? equipment.filter(item => item.activeAlarmCount > 0) : equipment;
  const count = (n: number) => !lines || lineError ? "—" : n;
  const caseCount = (n: number) => !caseLoaded || caseError ? "—" : n;
  const reportEquipment = async (code: string, incidentId?: string, _associationConfirmed = false, newRequest = false) => {
    if (busyCode) return;
    if (newRequest) requestIds.current.delete(code);
    setBusyCode(code); setRequestMessage(null);
    try {
      const clientRequestId = requestIds.current.get(code) || crypto.randomUUID();
      requestIds.current.set(code, clientRequestId);
      const result = await api.requestMaintenance({ equipmentCode: code, clientRequestId, incidentId });
      requestIds.current.delete(code);
      void api.activeIncidents().then(setActiveCases).catch(() => undefined);
      setRequestMessage(result.incident ? { text: `${result.incident.incidentNo} 已記錄 · ${equipmentStatus(result.incident.status)}`, incidentId: result.incident.id, incidentNo: result.incident.incidentNo } : { text: "已保存現場回報，等待工程師核對歸屬，可在我的報修查看。" });
    } catch (cause) {
      const message = cause instanceof Error ? cause.message : "報修尚未送出。請重試或查看我的報修。";
      const candidates = cause instanceof ApiError ? cause.candidateIncidents || [] : [];
      const association = associationPromptFromError(cause, code, incidentId);
      setRequestMessage({ text: association ? "事件新增了警報，請核對清單後再確認關聯。" : candidates.length ? "此設備有多筆未結案事件，請選擇要補充的事件：" : message, candidates, equipmentCode: code, association, isError: true });
    } finally { setBusyCode(""); }
  };

  return (
    <main className={`page monitoring-dashboard ${isOperator ? "operator-view" : isAdmin ? "admin-overview" : "plant-monitor"}`}>
      <PageHeading eyebrow={isOperator ? "設備" : "產線概況"} title={isOperator ? "產線設備" : isAdmin ? "管理總覽" : "產線監控"} detail={isOperator ? "查看目前設備狀態與異常。報修時設備與作用中告警會自動帶入。" : "查看異常設備、待處理事件與監控資料狀態。"} action={<button className="button button-secondary" onClick={() => void load()}><span aria-hidden="true">↻</span> 更新資料</button>} />
      {(lineError || alarmError || caseError) && <ErrorNotice message={lineError || alarmError || caseError} onRetry={() => void load()} />}
      <section className={`overview-strip ${isOperator ? "operator-summary" : isAdmin ? "management-summary" : ""}`} aria-label="產線摘要">
        {isOperator ? <>
          <StatCard label="正常運轉" value={count(running.length)} detail="台設備" icon="trend" accent="green" onClick={() => showDevices("running")} selected={equipmentFilter === "running"} />
          <StatCard label="需要注意" value={count(attention.length)} detail="台設備異常或資料逾時" icon="alert" accent={attention.length ? "red" : "green"} onClick={() => showDevices("attention")} selected={equipmentFilter === "attention"} />
        </> : <>
          <StatCard label="運轉設備" value={lines && !lineError ? `${validEquipment.filter(item=>item.operatingState==="RUNNING").length} / ${equipment.length}` : "—"} detail="有效設備快照" icon="devices" accent="green" onClick={() => showDevices("all")} selected={equipmentFilter === "all"} />
          <StatCard label="故障設備" value={count(faults.length)} detail={`${activeCount} 組作用中警報`} icon="alert" accent={faults.length ? "red" : "blue"} onClick={() => showDevices("fault")} selected={equipmentFilter === "fault"} />
          <StatCard label="監控逾時／離線" value={count(offlineCount)} detail={connected ? "即時串流已連線" : "串流未連線"} icon="offline" accent={offlineCount ? "amber" : "blue"} onClick={() => showDevices("stale")} selected={equipmentFilter === "stale"} />
          {isAdmin ? <>
            <StatCard label="待接手" value={caseCount(pendingCases.length)} detail="需要工程師處理" icon="maintenance" accent="amber" to="/workspace?queue=pending" />
            <StatCard label="處理中" value={caseCount(processingCases.length)} detail="進行中的維修" icon="maintenance" to="/workspace?queue=processing" />
            <StatCard label="待交付" value={caseCount(deliveryCases.length)} detail="已保存維修成果" icon="maintenance" accent="amber" to="/workspace?queue=delivery" />
          </> : <StatCard label="作用中警報" value={count(activeCount)} detail={`${stoppedCount} 台停止（包含非故障停機）`} icon="alert" accent={activeCount ? "red" : "green"} onClick={() => showDevices("alarms")} selected={equipmentFilter === "alarms"} />}
        </>}
      </section>
      {isAdmin && <section className="section-block card-section management-exceptions" aria-label="需關注的例外"><div className="section-heading"><div><h2>需要關注</h2><p>依實際設備狀態與案件進度管理例外，不增加維修審批。</p></div><Link to="/workspace" className="text-link">開啟工作台</Link></div><div className="operator-alert-rows">{unreportedFaults.map(item => <article className="operator-alert-row" key={`fault-${item.code}`}><div><strong>{item.name} · 尚無未結案維修案件</strong><p>{item.code} · {item.activeAlarmCount} 組作用中警報</p></div><Link className="button button-secondary" to={`/equipment/${encodeURIComponent(item.code)}`}>查看故障設備</Link></article>)}{pendingCases.map(item => <article className="operator-alert-row" key={item.id}><div><strong>{item.equipmentName} · 尚未接手</strong><p>建立於 {timeLabel(item.openedAt)} · {item.assignedUserName || "尚未指派"}</p></div><Link className="button button-secondary" to={`/workspace/${item.id}`}>查看案件</Link></article>)}{deliveryCases.map(item => <article className="operator-alert-row" key={item.id}><div><strong>{item.equipmentName} · 待交付</strong><p>負責人：{item.assignedUserName || "尚未指派"} · {timeLabel(item.updatedAt)}</p></div><Link className="button button-secondary" to={`/workspace/${item.id}?panel=complete`}>查看進度</Link></article>)}{staleEquipment.map(item => <article className="operator-alert-row" key={item.code}><div><strong>{item.name} · 監控逾時／離線</strong><p>{item.code} · 最後已知狀態</p></div><Link className="button button-secondary" to={`/equipment/${encodeURIComponent(item.code)}`}>查看設備</Link></article>)}{!caseError && caseLoaded && !lineError && !pendingCases.length && !deliveryCases.length && !staleEquipment.length && !unreportedFaults.length && <p>目前已取得的資料沒有上述例外。</p>}</div></section>}
      {isOperator && <section className="operator-alert-list"><div className="section-heading"><div><h2>設備異常</h2><p>一鍵送出設備異常至維修工作台。</p></div><Link className="text-link" to="/maintenance?mine=1">我的報修</Link></div>{equipment.filter((item) => item.activeAlarmCount > 0 || item.stale || item.operatingState === "OFFLINE").length === 0 ? <EmptyState title="目前沒有設備異常" detail="設備逾時或作用中警報會顯示在這裡。" /> : <div className="operator-alert-rows">{equipment.filter((item) => item.activeAlarmCount > 0 || item.stale || item.operatingState === "OFFLINE").map((item) => { const related = alarms.filter((alarm) => alarm.equipmentCode === item.code); const cases = activeCases.filter(incident => incident.equipmentCode === item.code); return <article className="operator-alert-row" key={item.code}><div className="operator-alert-copy"><Link to={`/equipment/${encodeURIComponent(item.code)}`}><strong>{item.code} · {item.name}</strong></Link><span>{item.stale ? "監控資料逾時" : stateText(item.operatingState)} · {item.activeAlarmCount} 組作用中警報</span>{related.slice(0, 2).map((alarm) => <small key={alarm.occurrenceId}>{alarm.code} · {alarm.title}</small>)}</div>{cases.length === 1 ? <Link className="button button-secondary" to={`/maintenance/${cases[0].id}`}>{equipmentStatus(cases[0].status)} · 查看進度</Link> : cases.length > 1 ? <Link className="button button-secondary" to={`/maintenance?equipmentCode=${encodeURIComponent(item.code)}`}>查看維修事件</Link> : <button className="button button-primary" disabled={busyCode === item.code || !navigator.onLine} onClick={() => item.activeAlarmCount ? void reportEquipment(item.code) : navigate(`/equipment/${encodeURIComponent(item.code)}`)}>{busyCode === item.code ? "正在送出…" : item.activeAlarmCount ? "通知維修" : "回報異常"}</button>}</article>; })}</div>}</section>}
      {requestMessage && <div className={`operator-request-result${requestMessage.isError ? " is-error" : ""}`} role={requestMessage.isError ? "alert" : "status"} aria-live={requestMessage.isError ? "assertive" : "polite"}><span>{requestMessage.text}</span>{requestMessage.association && <AlarmAssociationConfirm {...requestMessage.association} busy={Boolean(busyCode)} confirmLabel="確認關聯以上新警報並報修" onConfirm={() => void reportEquipment(requestMessage.equipmentCode || requestMessage.association!.equipmentCode, requestMessage.association!.incidentId, true, true)} onCancel={() => setRequestMessage(null)} />}{requestMessage.candidates?.length ? <ul className="operator-candidates">{requestMessage.candidates.map((candidate) => <li key={candidate.id}><button type="button" className="button button-secondary" disabled={Boolean(busyCode)} onClick={() => requestMessage.equipmentCode && void reportEquipment(requestMessage.equipmentCode, candidate.id, false, true)}><strong>{candidate.incidentNo}</strong><span>{equipmentStatus(candidate.status)} · 事件版本 {candidate.version} · 設備 {candidate.equipmentCode}</span></button></li>)}</ul> : null}<div>{requestMessage.incidentId && <Link className="button button-primary" to={`/maintenance/${requestMessage.incidentId}`}>查看處理進度</Link>}{requestMessage.isError && !requestMessage.association && !requestMessage.candidates?.length && requestMessage.equipmentCode && <button type="button" className="button button-secondary" disabled={Boolean(busyCode)} onClick={() => void reportEquipment(requestMessage.equipmentCode!)}>重試報修</button>}<Link className="button button-secondary" to="/maintenance?mine=1">我的報修</Link></div></div>}
      {(isOperator || equipmentFilter !== "all") && <section className="section-block card-section device-directory" id="equipment-list"><div className="section-heading"><div><h2>{equipmentFilter === "all" ? "全部設備" : equipmentFilter === "running" ? "正常運轉設備" : equipmentFilter === "fault" ? "故障設備" : equipmentFilter === "stale" ? "監控逾時／離線設備" : "需要注意的設備"}</h2><p>選擇設備查看實際狀態與明細</p></div>{equipmentFilter !== "all" && <button type="button" className="button button-secondary" onClick={() => setEquipmentFilter("all")}>查看全部</button>}</div><div className="device-directory-grid">{filteredEquipment.map(item => <Link className="device-directory-item" key={item.code} to={`/equipment/${encodeURIComponent(item.code)}`}><span className="device-directory-icon"><Icon name={deviceType(item.modelCode)} size={22} /></span><div><strong>{item.name}</strong><small>{item.code} · {item.lineCode}</small><StatePill state={item.operatingState} stale={item.stale} />{!item.stale && item.activeAlarmCount > 0 && <span className="device-alarm-count">{item.activeAlarmCount} 組警報</span>}</div><Icon name="chevron" /></Link>)}</div>{!filteredEquipment.length && <EmptyState title={lineError ? "設備資料暫時無法取得" : "目前沒有符合條件的設備"} />}</section>}
      <section className="section-block" id={isOperator || equipmentFilter !== "all" ? "plant-topology" : "equipment-list"}>
        <div className="section-heading"><div><h2>產線拓樸</h2><p>選擇設備查看即時數值與警報明細</p></div><span className={`stream-status ${connected ? "connected" : ""}`}><i />{connected ? "即時更新" : "即時串流未連線"}</span></div>
        {!lines?.lines.length ? <EmptyState title="目前沒有產線資料" detail="請確認監控 API 已啟動。" /> : <div className="lines-grid">{lines.lines.map((line) => <div className="line-panel" key={line.code}><div className="line-heading"><div><span className="line-code">產線代碼 {line.code}</span><h3>{line.name}</h3></div><span className="line-count">{line.equipment.length} 台設備</span></div><div className="flow-track" aria-label={`${line.name} 設備順序`}>{line.equipment.map((item, index) => <div className="flow-unit" key={item.code}><button className={`equipment-node node-${item.alarmLevel.toLowerCase()}`} onClick={() => navigate(`/equipment/${encodeURIComponent(item.code)}`)} aria-label={`查看${item.name} ${item.code}`}><span className={`device-glyph glyph-${deviceType(item.modelCode)}`}><Icon name={deviceType(item.modelCode)} size={17} /></span><strong>{item.name}</strong><small className="node-code-label">{item.code} · {item.modelCode}</small><span className="node-status"><i />{item.stale ? "資料逾時" : stateText(item.operatingState)}</span>{item.activeAlarmCount > 0 && <span className="node-alarm-count">{item.activeAlarmCount} 警報</span>}</button>{index < line.equipment.length - 1 && <span className="flow-connector" aria-hidden="true"><i /></span>}</div>)}</div></div>)}</div>}
      </section>
      {!isOperator && <section className="section-block card-section"><div className="section-heading"><div><h2>作用中警報</h2><p>依設備顯示尚未解除的警報</p></div><span className="counter-chip">{alarms.length}</span></div>{alarmError ? <ErrorNotice message={alarmError} onRetry={() => void load()} /> : alarms.length === 0 ? <EmptyState title="目前沒有作用中警報" detail="可選擇上方設備查看指標與警報明細，或使用 AI 助手查詢維修經驗。" /> : <div className="alarm-list">{alarms.slice(0, 8).map((alarm) => <div className="alarm-row" key={alarm.occurrenceId}><div className={`alarm-mark ${alarm.severity.toLowerCase()}`} aria-hidden="true">{alarm.severity === "FAULT" ? "!" : "△"}</div><div className="alarm-main"><div><Link to={`/equipment/${encodeURIComponent(alarm.equipmentCode)}`} className="alarm-equipment">設備 {alarm.equipmentCode}</Link><span className="alarm-title">{alarm.title}</span></div><small>故障代碼 {alarm.code} · 型號 {alarm.modelCode} · 發生於 {timeLabel(alarm.raisedAt)}</small></div><div className="alarm-actions"><AlarmPill level={alarm.severity} /><button className="button button-secondary diagnose-button" onClick={() => navigate(`/assistant?equipment=${encodeURIComponent(alarm.equipmentCode)}&alarm=${encodeURIComponent(alarm.occurrenceId)}`)} aria-label={`診斷 ${alarm.equipmentCode} ${alarm.code}`}>AI 診斷</button></div></div>)}</div>}</section>}
      <p className="data-time-note">最新狀態時間：{timeLabel(lines?.observedAt)}</p>
    </main>
  );
}


function deviceType(model: string): IconName { return model.startsWith("CV-") ? "conveyor" : model.startsWith("RB-") ? "robot" : "vision"; }
function stateText(state: string) { return ({ RUNNING: "運轉中", IDLE: "待機", STOPPED: "停止", MAINTENANCE: "維護中", OFFLINE: "離線" } as Record<string, string>)[state] || state; }
function equipmentStatus(status: MaintenanceRequestCandidate["status"]) { return ({ OPEN: "待處理", DIAGNOSING: "處理中", IN_REPAIR: "處理中", RESOLVED: "待交付", CLOSED: "已結案" })[status]; }
function errorText(cause: unknown) { return cause instanceof Error ? cause.message : "無法載入資料。"; }
