import { useEffect, useMemo, useState } from "react";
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

  useEffect(() => {
    void api.lines().then((data) => {
      setLines(data);
      const first = data.lines[0]?.equipment[0];
      if (first) setEquipmentCode(first.code);
    }).catch((cause) => setError(cause instanceof Error ? cause.message : "無法載入設備清單。"))
      .finally(() => setLoading(false));
  }, []);

  const equipment = useMemo(() => lines?.lines.flatMap((line) => line.equipment).find((item) => item.code === equipmentCode), [lines, equipmentCode]);
  const faults = equipment ? MODEL_FAULTS[equipment.modelCode] || [] : [];

  const run = async (payload: Record<string, unknown>, label: string, confirm = false) => {
    if (confirm && !window.confirm("重置模擬狀態？此操作只重置設備模擬，不會刪除已確認的維修或歷史資料。")) return;
    setCommandBusy(true); setError(""); setNotice("");
    try {
      const response = await api.simulation(payload);
      setNotice(response.accepted ? `${label}命令已送出，等待設備狀態更新。` : `${label}命令未被接受。`);
    } catch (cause) { setError(cause instanceof Error ? cause.message : "模擬命令失敗。"); }
    finally { setCommandBusy(false); }
  };

  if (loading) return <main className="page"><LoadingState label="正在載入模擬控制…" /></main>;
  return <main className="page"><PageHeading eyebrow="管理作業" title="模擬控制" detail="選擇情境並按「啟動情境」，再到產線監控查看變化；演示結束後可恢復選定設備。" />{error && <ErrorNotice message={error} onRetry={() => window.location.reload()} />}{notice && <div className="success-notice" role="status">{notice}</div>}<div className="simulator-warning"><span aria-hidden="true">i</span><div><strong>僅供模擬演示</strong><p>這些命令只控制本專案的虛擬設備狀態，不會操作任何實體產線。</p></div></div><div className="simulator-grid"><section className="section-block card-section"><div className="section-heading"><div><h2>情境控制</h2><p>情境會持續到維修工程師或管理者清除、恢復或重置</p></div></div><label className="field-label">預設情境<select value={scenarioId} onChange={(event) => setScenarioId(event.target.value)}>{SCENARIOS.map(([id, label]) => <option key={id} value={id}>{id} · {label}</option>)}</select></label><button className="button button-primary full-button" disabled={commandBusy} onClick={() => void run({ command: "SCENARIO", scenarioId }, "情境")}>{commandBusy ? "命令傳送中…" : "啟動情境"}</button><div className="scenario-list">{SCENARIOS.map(([id, label]) => <div key={id}><span>{id}</span><strong>{label}</strong></div>)}</div></section><section className="section-block card-section"><div className="section-heading"><div><h2>推送與設備警報</h2><p>單一警報解除不會清除其他警報</p></div></div><div className="action-row"><button className="button button-secondary" disabled={commandBusy} onClick={() => void run({ command: "START" }, "開始推送")}>開始推送</button><button className="button button-secondary" disabled={commandBusy} onClick={() => void run({ command: "PAUSE" }, "暫停推送")}>暫停推送</button></div><label className="field-label">設備<select value={equipmentCode} onChange={(event) => { setEquipmentCode(event.target.value); setSelectedCodes([]); }}>{lines?.lines.flatMap((line) => line.equipment).map((item) => <option key={item.code} value={item.code}>{item.code} · {item.name} · {item.modelCode}</option>)}</select></label>{equipment && <div className="sim-selected-equipment"><span>設備型號 {equipment.modelCode}</span><strong>{equipment.activeAlarmCount} 組作用中警報</strong></div>}<div className="fault-code-picks">{faults.map((fault) => <label className="check-row" key={fault.code}><input type="checkbox" checked={selectedCodes.includes(fault.code)} onChange={(event) => setSelectedCodes((items) => event.target.checked ? [...items, fault.code] : items.filter((code) => code !== fault.code))} /><span><strong>故障代碼 {fault.code} · {fault.title}</strong><small>{fault.severity === "FAULT" ? "故障停機" : "警告"}</small></span></label>)}</div><div className="action-row"><button className="button button-warning" disabled={commandBusy || !equipmentCode || selectedCodes.length === 0 || selectedCodes.length > 5} onClick={() => void run({ command: "RAISE_ALARM", equipmentCode, codes: selectedCodes }, "觸發警報")}>觸發已選警報</button><button className="button button-secondary" disabled={commandBusy || !equipmentCode || selectedCodes.length === 0 || selectedCodes.length > 5} onClick={() => void run({ command: "CLEAR_ALARM", equipmentCode, codes: selectedCodes }, "清除警報")}>清除已選警報</button></div><p className="field-help">一次最多選擇 5 組代碼；實際代碼與設備型號由後端再次驗證。</p></section></div><section className="section-block card-section reset-panel"><div><h2>恢復與重置</h2><p>恢復可指定設備；重置只重新初始化模擬狀態，保留歷史資料。</p></div><div className="action-row"><button className="button button-secondary" disabled={commandBusy} onClick={() => void run({ command: "RESTORE", equipmentCode: equipmentCode || undefined }, "恢復設備")}>恢復選定設備</button><button className="button button-danger" disabled={commandBusy} onClick={() => void run({ command: "RESET" }, "重置模擬", true)}>重置模擬</button></div></section></main>;
}
