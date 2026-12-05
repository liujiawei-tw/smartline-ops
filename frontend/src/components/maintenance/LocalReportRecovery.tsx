import { useCallback, useEffect, useState } from "react";
import { listPendingDrafts, removePendingDraft, type PendingReportDraft } from "../../lib/workspaceOutbox";
import { draftFieldLabel, draftFieldValue } from "../../lib/reportPresentation";
import { timeLabel } from "../../lib/presentation";

/** 舊草稿備份獨立於目前伺服器草稿。只供本人、同案件閱讀及人工保留，永遠不直接覆蓋正式紀錄。 */
export function LocalReportRecovery({userId, incidentId, active, currentEditableId, refreshKey}: {
  userId:string;incidentId:string;active:boolean;currentEditableId?:string;refreshKey:string;
}) {
  const [items,setItems]=useState<PendingReportDraft[]>([]);
  const [error,setError]=useState("");
  const [notice,setNotice]=useState("");
  const [busy,setBusy]=useState(false);
  const load=useCallback(async()=>{
    const rows=await listPendingDrafts(userId);
    return rows.filter(item=>item.incidentId===incidentId && item.draftId!==currentEditableId);
  },[userId,incidentId,currentEditableId]);
  useEffect(()=>{
    if(!active)return;
    let live=true;
    const refresh=()=>void load().then(rows=>{if(live)setItems(rows);}).catch(()=>{if(live)setError("暫時無法讀取此裝置的草稿備份。");});
    refresh();window.addEventListener("focus",refresh);
    return()=>{live=false;window.removeEventListener("focus",refresh);};
  },[active,load,refreshKey]);
  const remove=async(item:PendingReportDraft)=>{
    if(busy||!window.confirm("確定放棄這份本機備份？此操作不會修改正式紀錄。"))return;
    setBusy(true);setError("");setNotice("");
    try{await removePendingDraft(item.id,true);setItems(await load());setNotice("已移除此裝置的指定備份。");}
    catch{setError("未能確認備份已移除，請重新讀取。");}
    finally{setBusy(false);}
  };
  if(!active || (!items.length&&!error&&!notice))return null;
  return <section className="wrr-warning" aria-label="本機未提交內容">
    <strong>此裝置保留的未提交內容（{items.length} 份）</strong>
    <p>先前工作可能已形成正式紀錄或另開草稿。請閱讀並手動複製仍需要的內容；不會自動合併或改寫正式紀錄。</p>
    {error&&<p role="alert">{error}</p>}{notice&&<p role="status">{notice}</p>}
    {items.map(item=><details key={item.id}><summary>本機備份 · {timeLabel(item.updatedAt)}{item.submissionRecovery?" · 曾嘗試提交":""}</summary>
      <label>可選取並複製的完整內容<textarea readOnly rows={7} value={Object.entries(item.payload).map(([key,value])=>`${draftFieldLabel(key)}：${draftFieldValue(key,value)}`).join("\n")}/></label>
      <button type="button" className="button button-secondary" disabled={busy} onClick={()=>void remove(item)}>確認不再需要，移除本機備份</button>
    </details>)}
  </section>;
}
