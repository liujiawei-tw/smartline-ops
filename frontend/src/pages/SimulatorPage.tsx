import { useEffect, useMemo, useState } from "react";
import { Link } from "react-router";
import { DeviceGlyph } from "../components/equipment/DeviceGlyph";
import { StatePill } from "../components/StatePill";
import { api } from "../api";
import { ErrorNotice, LoadingState, PageHeading } from "../components/LoadingState";
import type { LinesResponse } from "../types";

const SCENARIOS = [
  ["S01", "A 線輸送帶過載"], ["S02", "A 線輸送帶連帶高溫"], ["S03", "A 線輸送帶感測異常"],
  ["S04", "B 線輸送速度異常"], ["S05", "B 線輸送帶同碼異義"], ["S06", "A 線機械手臂伺服異常"],
  ["S07", "B 線機械手臂夾具逾時"], ["S08", "B 線進料等待"], ["S09", "A 線相機離線"],
  ["S10", "B 線影像品質下降"], ["S11", "雙線獨立故障"], ["S12", "通訊中斷與恢復"],
] as const;

const MODEL_FAULTS: Record<string, Array<{ code: string; title: string; severity: "WARNING" | "FAULT" }>> = {
  "CV-A100": [
    { code: "CV-E001", title: "感測器異常", severity: "WARNING" }, { code: "CV-E003", title: "馬達過載", severity: "FAULT" }, { code: "CV-E005", title: "輸送速度異常", severity: "WARNING" }, { code: "CV-E007", title: "馬達高溫", severity: "WARNING" }, { code: "CV-E009", title: "驅動通訊異常", severity: "FAULT" },
  ],
  "CV-B200": [
    { code: "CV-E002", title: "進料感測異常", severity: "WARNING" }, { code: "CV-E003", title: "馬達過載", severity: "FAULT" }, { code: "CV-E005", title: "輸送速度異常", severity: "WARNING" }, { code: "CV-E007", title: "驅動器高溫", severity: "WARNING" }, { code: "CV-E010", title: "安全連鎖訊號異常", severity: "FAULT" },
  ],
  "RB-A100": [
    { code: "RB-E001", title: "位置回饋異常", severity: "WARNING" }, { code: "RB-E002", title: "伺服驅動異常", severity: "FAULT" }, { code: "RB-E004", title: "夾具動作逾時", severity: "WARNING" }, { code: "RB-E006", title: "動作週期異常", severity: "WARNING" }, { code: "RB-E008", title: "控制器通訊異常", severity: "FAULT" },
  ],
  "RB-B200": [
    { code: "RB-E001", title: "定位偏差", severity: "WARNING" }, { code: "RB-E002", title: "伺服驅動異常", severity: "FAULT" }, { code: "RB-E004", title: "夾具動作逾時", severity: "WARNING" }, { code: "RB-E007", title: "進料等待逾時", severity: "WARNING" }, { code: "RB-E009", title: "控制訊號異常", severity: "FAULT" },
  ],
  "VS-A100": [
    { code: "VS-E001", title: "相機通訊異常", severity: "FAULT" }, { code: "VS-E002", title: "光源異常", severity: "WARNING" }, { code: "VS-E003", title: "影像品質異常", severity: "WARNING" }, { code: "VS-E005", title: "檢測逾時", severity: "WARNING" }, { code: "VS-E007", title: "檢測控制器異常", severity: "FAULT" },
  ],
  "VS-B200": [
    { code: "VS-E001", title: "相機通訊異常", severity: "FAULT" }, { code: "VS-E003", title: "影像品質異常", severity: "WARNING" }, { code: "VS-E004", title: "光源同步異常", severity: "WARNING" }, { code: "VS-E006", title: "影像觸發逾時", severity: "WARNING" }, { code: "VS-E008", title: "資料傳輸異常", severity: "FAULT" },
  ],
};

export function SimulatorPage() {
  const [lines, setLines] = useState<LinesResponse | null>(null);
  const [equipmentCode, setEquipmentCode] = useState("");
  const [scenarioId, setScenarioId] = useState("S02");
  const [selectedCodes, setSelectedCodes] = useState<string[]>([]);
  const [commandBusy, setCommandBusy] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [snapshotError,setSnapshotError] = useState(false);
  const [mode,setMode] = useState<"scenario"|"device">("scenario");

  useEffect(() => {
    let alive=true, inFlight=false;
    const refresh=async()=>{if(inFlight)return;inFlight=true;try{const data=await api.lines();if(alive){setLines(data);setSnapshotError(false);setEquipmentCode(current=>data.lines.some(line=>line.equipment.some(item=>item.code===current))?current:data.lines[0]?.equipment[0]?.code||"");}}catch{if(alive)setSnapshotError(true);}finally{inFlight=false;if(alive)setLoading(false);}};
    void refresh();const timer=window.setInterval(()=>{if(document.visibilityState==="visible")void refresh();},3000);
    return()=>{alive=false;window.clearInterval(timer);};
  }, []);

  const equipment = useMemo(() => lines?.lines.flatMap((line) => line.equipment).find((item) => item.code === equipmentCode), [lines, equipmentCode]);
  const faults = equipment ? MODEL_FAULTS[equipment.modelCode] || [] : [];

  const run = async (payload: Record<string, unknown>, label: string, confirm = false) => {
    if (commandBusy) return;
    if (confirm && !window.confirm("重置模擬狀態？此操作只重置設備模擬，不會刪除已確認的維修或歷史資料。")) return;
    setCommandBusy(true); setError(""); setNotice("");
    try {
      const response = await api.simulation(payload);
      if(response.accepted) setNotice(`${label}命令已受理，以下設備狀態以最新快照為準。`); else setError(`${label}命令未被接受。`);
    } catch (cause) { setError(cause instanceof Error ? cause.message : "模擬命令失敗。"); }
    finally { setCommandBusy(false); }
  };

  if (loading) return <main className="page"><LoadingState label="正在載入模擬控制…" /></main>;
  return <main className="page fluid-simulator">
    <PageHeading title="模擬控制" detail="獨立演示空間 · 不操作實體設備" action={<Link className="button button-secondary" to="/monitoring">查看產線</Link>}/>
    {error&&<ErrorNotice message={error}/>} {notice&&<div className="success-notice" role="status">{notice}</div>}
    {snapshotError&&<ErrorNotice message="最新設備資料暫時不可用；不將舊快照視為目前狀態。"/>}
    <section className="fluid-sim-status"><div><strong>模擬推送</strong><p>命令受理不代表設備已完成變更。</p></div><div className="fluid-actions"><button className="button button-secondary" disabled={commandBusy} onClick={()=>void run({command:"START"},"開始推送")}>開始推送</button><button className="button button-secondary" disabled={commandBusy} onClick={()=>void run({command:"PAUSE"},"暫停推送")}>暫停推送</button></div></section>
    <div className="fluid-filter" role="group" aria-label="模擬操作模式"><button aria-pressed={mode==="scenario"} onClick={()=>setMode("scenario")}>情境演示</button><button aria-pressed={mode==="device"} onClick={()=>setMode("device")}>設備警報</button></div>
    {mode==="scenario"?<section className="fluid-directory"><h2>選擇演示情境</h2><div className="fluid-scenario-grid">{SCENARIOS.map(([id,label])=><button type="button" className="fluid-scenario" aria-pressed={scenarioId===id} key={id} onClick={()=>setScenarioId(id)} disabled={commandBusy}><small>{id}</small><strong>{label}</strong></button>)}</div><button className="button button-primary" disabled={commandBusy} onClick={()=>void run({command:"SCENARIO",scenarioId},"情境")}>啟動 {scenarioId} · {SCENARIOS.find(([id])=>id===scenarioId)?.[1]}</button></section>:<div className="fluid-sim-layout"><section className="fluid-directory"><h2>選擇設備</h2>{lines?.lines.flatMap(line=>line.equipment).map(item=><button key={item.code} className="fluid-sim-machine" aria-pressed={equipmentCode===item.code} disabled={commandBusy} onClick={()=>{setEquipmentCode(item.code);setSelectedCodes([]);}}><DeviceGlyph modelCode={item.modelCode}/><span><strong>{item.name}</strong><small>{item.code} · {item.modelCode}</small><StatePill state={item.operatingState} stale={snapshotError||item.stale}/></span></button>)}</section><section className="fluid-directory"><h2>{equipment?.name||"尚未選擇設備"}</h2>{equipment&&<><p>{snapshotError||equipment.stale?"最新狀態未知":`${equipment.activeAlarmCount} 組作用中警報`}</p><div className="fault-code-picks">{faults.map(fault=><label className="check-row" key={fault.code}><input type="checkbox" checked={selectedCodes.includes(fault.code)} disabled={commandBusy} onChange={event=>setSelectedCodes(items=>event.target.checked?[...items,fault.code]:items.filter(code=>code!==fault.code))}/><span><strong>{fault.code} · {fault.title}</strong><small>{fault.severity==="FAULT"?"故障":"警告"}</small></span></label>)}</div><p className="field-help">一次最多選擇 5 組代碼。</p><div className="fluid-actions"><button className="button button-warning" disabled={commandBusy||!equipmentCode||!selectedCodes.length||selectedCodes.length>5} onClick={()=>void run({command:"RAISE_ALARM",equipmentCode,codes:selectedCodes},"觸發警報")}>觸發已選警報</button><button className="button button-secondary" disabled={commandBusy||!equipmentCode||!selectedCodes.length||selectedCodes.length>5} onClick={()=>void run({command:"CLEAR_ALARM",equipmentCode,codes:selectedCodes},"清除警報")}>清除已選警報</button></div><button className="button button-secondary" disabled={commandBusy||!equipmentCode} onClick={()=>void run({command:"RESTORE",equipmentCode},"恢復設備")}>恢復選定設備</button></>}</section></div>}
    <details className="fluid-directory"><summary>進階：重置模擬</summary><p>只重置虛擬設備狀態，不刪除既有歷史資料。</p><button className="button button-danger" disabled={commandBusy} onClick={()=>void run({command:"RESET"},"重置模擬",true)}>重置模擬</button></details>
  </main>;
}
