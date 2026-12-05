import { useCallback, useEffect, useRef, useState } from "react";
import { api, ApiError } from "../api";
import type { DraftPayload, MaintenanceDraft } from "../types";
import { listPendingDrafts, removePendingDraft, savePendingDraft } from "./workspaceOutbox";

export type DraftAcknowledgements = {
  resultAcknowledged: boolean;
  causeAcknowledged: boolean;
};

export type ReportSyncState = "saved" | "unsaved" | "local" | "memory" | "saving" | "failed" | "conflict";

type Options = {
  userId: string;
  incidentId: string;
  draft: MaintenanceDraft | null;
  payload: DraftPayload;
  acknowledgements: DraftAcknowledgements;
  enabled: boolean;
  online: boolean;
  locked: boolean;
  onDraft: (draft: MaintenanceDraft) => void;
  onPayload: (payload: DraftPayload) => void;
  onAcknowledgements: (acknowledgements: DraftAcknowledgements) => void;
};

type DraftSnapshot = { payload: DraftPayload; acknowledgements: DraftAcknowledgements };
const ackOf = (draft: MaintenanceDraft): DraftAcknowledgements => ({
  resultAcknowledged: draft.resultAcknowledged === true, causeAcknowledged: draft.causeAcknowledged === true,
});
const same = (a: unknown, b: unknown) => JSON.stringify(a) === JSON.stringify(b);
// 只自動合併互不衝突的自由文字；結果、根因、關聯及確認旗標不自動決定。
const mergeable = new Set(["actionTaken", "notes"]);
export function mergeReportDraft(base: DraftSnapshot, local: DraftSnapshot, remote: MaintenanceDraft) {
  const result = { ...remote.payload } as Record<string, unknown>;
  const b = base.payload as Record<string, unknown>, l = local.payload as Record<string, unknown>, r = remote.payload as Record<string, unknown>;
  const conflicts: string[] = [];
  for (const key of new Set([...Object.keys(b), ...Object.keys(l), ...Object.keys(r)])) {
    if (same(l[key], r[key]) || same(l[key], b[key])) continue;
    if (!mergeable.has(key) || !same(r[key], b[key])) conflicts.push(key);
    else result[key] = l[key];
  }
  if (!same(local.acknowledgements, ackOf(remote)) &&
      (!same(local.acknowledgements, base.acknowledgements) || !same(local.payload, base.payload)))
    conflicts.push("acknowledgements");
  // 若遠端改了受保護欄位而本機改正文，也需人工核對，避免沿用過期確認。
  if (!same(local.payload, base.payload) && Object.keys(r).some(key => !mergeable.has(key) && !same(r[key], b[key]))) conflicts.push("protected");
  return { payload: result as DraftPayload, acknowledgements: ackOf(remote), conflicts };
}

export function useReportDraft(options: Options) {
  const { userId, incidentId, draft, payload, acknowledgements, enabled, online, locked, onDraft, onPayload, onAcknowledgements } = options;
  const [recoveredKey, setRecoveredKey] = useState("");
  const recoveryKey = `${userId}:${incidentId}:${draft?.id || ""}`;
  const recovering = Boolean(draft && enabled && !locked && recoveredKey !== recoveryKey);
  const [state, setState] = useState<ReportSyncState>("saved");
  const [conflictDraft, setConflictDraft] = useState<MaintenanceDraft | null>(null);
  const [syncError, setSyncError] = useState("");
  const latest = useRef({ draft, payload, acknowledgements, online, locked, recovering, conflict: false });
  const pendingTimer = useRef<number | undefined>(undefined);
  const localTimer = useRef<number | undefined>(undefined);
  const queue = useRef<Promise<MaintenanceDraft | null>>(Promise.resolve(null));
  const savedSnapshot = useRef("");
  const baseSnapshot = useRef<DraftSnapshot | null>(null);
  const generation = useRef(0);
  const storageMode = useRef<"indexeddb" | "memory">("indexeddb");

  latest.current = { draft, payload, acknowledgements, online, locked, recovering, conflict: state === "conflict" };
  const snapshot = JSON.stringify({ payload, acknowledgements });

  useEffect(() => {
    generation.current++;
    setConflictDraft(null);
    setSyncError("");
    setState("saved");
    savedSnapshot.current = draft ? JSON.stringify({ payload: draft.payload, acknowledgements: ackOf(draft) }) : "";
    baseSnapshot.current = draft ? { payload: draft.payload, acknowledgements: ackOf(draft) } : null;
    return () => {
      generation.current++;
      window.clearTimeout(pendingTimer.current);
      window.clearTimeout(localTimer.current);
      const current=latest.current;
      if(current.draft?.id===draft?.id && current.draft && !current.locked && !current.recovering && !current.conflict && savedSnapshot.current!==JSON.stringify({payload:current.payload,acknowledgements:current.acknowledgements})) {
        void savePendingDraft({id:`${userId}:${incidentId}:${current.draft.id}`,draftId:current.draft.id,userId,incidentId,payload:current.payload as Record<string,unknown>,baseVersion:current.draft.version,basePayload:baseSnapshot.current?.payload as Record<string,unknown>|undefined,baseAcknowledgements:baseSnapshot.current?.acknowledgements,acknowledgements:current.acknowledgements,updatedAt:new Date().toISOString()}).catch(()=>undefined);
      }
    };
  // Each draft has its own synchronization lifecycle.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [userId, incidentId, draft?.id]);

  useEffect(() => {
    if (!draft || !enabled || locked || recoveredKey === recoveryKey) return;
    let alive = true;
    void listPendingDrafts(userId).then(async (items) => {
      const item = items.find((entry) => entry.draftId === draft.id && entry.incidentId === incidentId);
      if (!alive || !item) return;
      if (item.baseVersion !== draft.version) {
        const remote = await api.draft(draft.id).catch(() => null);
        if (!alive) return;
        const local = { payload: { ...item.payload, equipmentCode: draft.payload.equipmentCode, incidentId } as DraftPayload, acknowledgements: item.acknowledgements };
        if (remote && item.basePayload && item.baseAcknowledgements && !item.submissionRecovery && remote.state === "PENDING") {
          const merged = mergeReportDraft({ payload: item.basePayload as DraftPayload, acknowledgements: item.baseAcknowledgements }, local, remote);
          if (!merged.conflicts.length) {
            baseSnapshot.current = { payload: remote.payload, acknowledgements: ackOf(remote) };
            savedSnapshot.current = JSON.stringify(baseSnapshot.current);
            onDraft(remote); onPayload(merged.payload); onAcknowledgements(merged.acknowledgements);
            setState("local"); setSyncError("已合併互不衝突的文字修改，等待同步。"); return;
          }
        }
        if (remote) onDraft(remote);
        setConflictDraft(remote || draft);
        setState("conflict");
        setSyncError("此裝置有尚未同步的內容，伺服器草稿也已更新。請比較版本後選擇保留哪一份。");
        onPayload(local.payload);
        onAcknowledgements(local.acknowledgements);
        return;
      }
      onPayload({ ...item.payload, equipmentCode: draft.payload.equipmentCode, incidentId });
      onAcknowledgements(item.acknowledgements);
      setState("local");
      storageMode.current = "indexeddb";
    }).catch(() => { if (alive) { setSyncError("無法讀取本機草稿備份；請重新載入後再編輯。"); setConflictDraft(draft); setState("conflict"); } }).finally(() => { if (alive) setRecoveredKey(recoveryKey); });
    return () => { alive = false; };
  // Recover once for each server draft.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [userId, incidentId, draft?.id, enabled, locked, recoveredKey, recoveryKey, onDraft, onPayload, onAcknowledgements]);

  const flush = useCallback(() => {
    window.clearTimeout(pendingTimer.current);
    window.clearTimeout(localTimer.current);
    const value = latest.current;
    const currentDraft = value.draft;
    if (!currentDraft || !value.online || value.locked || value.recovering || value.conflict || conflictDraft) return Promise.resolve(null);
    const currentGeneration = generation.current;
    const queued = queue.current.then(async () => {
      const active = latest.current;
      if (!active.draft || active.draft.id !== currentDraft.id || !active.online || active.locked || active.recovering || active.conflict || generation.current !== currentGeneration) return null;
      const target = { payload: active.payload, acknowledgements: active.acknowledgements };
      if (savedSnapshot.current === JSON.stringify(target)) return active.draft;
      const entry = {
        id: `${userId}:${incidentId}:${currentDraft.id}`,
        draftId: currentDraft.id,
        userId,
        incidentId,
        payload: target.payload as Record<string, unknown>,
        baseVersion: active.draft.version,
        basePayload: baseSnapshot.current?.payload as Record<string, unknown> | undefined,
        baseAcknowledgements: baseSnapshot.current?.acknowledgements,
        acknowledgements: target.acknowledgements,
        updatedAt: new Date().toISOString(),
      };
      setState("saving");
      try {
        storageMode.current = await savePendingDraft(entry);
        const updated = await api.chat.updateDraft(active.draft.id, active.draft.version, active.payload, active.acknowledgements);
        if (generation.current !== currentGeneration || latest.current.draft?.id !== active.draft.id) return null;
        latest.current = { ...latest.current, draft: updated };
        onDraft(updated);
        savedSnapshot.current = JSON.stringify(target);
        baseSnapshot.current = { payload: updated.payload, acknowledgements: ackOf(updated) };
        // 若同步期間有新輸入，保留新版本機副本，不因舊請求成功而清除。
        const newest = latest.current;
        if (same(newest.payload, target.payload) && same(newest.acknowledgements, target.acknowledgements)) await removePendingDraft(entry.id);
        else await savePendingDraft({ ...entry, payload: newest.payload as Record<string, unknown>, acknowledgements: newest.acknowledgements,
          baseVersion: updated.version, basePayload: updated.payload as Record<string, unknown>, baseAcknowledgements: ackOf(updated) });
        setSyncError("");
        setState(same(newest.payload, target.payload) && same(newest.acknowledgements, target.acknowledgements) ? "saved" : "local");
        return updated;
      } catch (cause) {
        if (cause instanceof ApiError && cause.status === 409) {
          const remote = await api.draft(active.draft.id).catch(() => null);
          if (generation.current !== currentGeneration) return null;
          const newest = latest.current;
          const base = baseSnapshot.current;
          if (remote && base && remote.state === "PENDING" && !remote.recordId) {
            const merged = mergeReportDraft(base, { payload: newest.payload, acknowledgements: newest.acknowledgements }, remote);
            if (!merged.conflicts.length) {
              await savePendingDraft({ ...entry, payload: merged.payload as Record<string, unknown>, acknowledgements: merged.acknowledgements,
                baseVersion: remote.version, basePayload: remote.payload as Record<string, unknown>, baseAcknowledgements: ackOf(remote) });
              baseSnapshot.current = { payload: remote.payload, acknowledgements: ackOf(remote) };
              savedSnapshot.current = JSON.stringify(baseSnapshot.current);
              onDraft(remote); onPayload(merged.payload); onAcknowledgements(merged.acknowledgements);
              setState("local"); setSyncError("已合併互不衝突的文字修改，等待同步。");
              return null;
            }
          }
          if (remote) onDraft(remote);
          setConflictDraft(remote || active.draft);
          latest.current.conflict = true;
          setState("conflict");
          setSyncError("另一個裝置已更新這份草稿。請比較兩邊內容，再明確選擇保留本機或伺服器版本。");
        } else {
          setState(storageMode.current === "memory" ? "memory" : "failed");
          setSyncError(cause instanceof Error ? cause.message : "草稿同步失敗，內容仍保留在本機。");
        }
        return null;
      }
    });
    queue.current = queued;
    return queued;
  }, [userId, incidentId, conflictDraft, onDraft, onPayload, onAcknowledgements]);

  useEffect(() => {
    if (!draft || !enabled || locked || recovering || state === "conflict" || conflictDraft || savedSnapshot.current === snapshot) return;
    setState("unsaved");
    window.clearTimeout(localTimer.current);
    localTimer.current = window.setTimeout(async () => {
      const current = latest.current;
      if (!current.draft || current.draft.id !== draft.id || current.locked || current.recovering || current.conflict) return;
      const entry = {
        id: `${userId}:${incidentId}:${draft.id}`,
        draftId: draft.id,
        userId,
        incidentId,
        payload: current.payload as Record<string, unknown>,
        baseVersion: current.draft.version,
        basePayload: baseSnapshot.current?.payload as Record<string, unknown> | undefined,
        baseAcknowledgements: baseSnapshot.current?.acknowledgements,
        acknowledgements: current.acknowledgements,
        updatedAt: new Date().toISOString(),
      };
      try {
        storageMode.current = await savePendingDraft(entry);
        setState(current.online ? "local" : storageMode.current === "memory" ? "memory" : "local");
        setSyncError(current.online ? "" : "已暫存在此裝置，恢復連線後同步。");
        if (current.online) window.clearTimeout(pendingTimer.current), pendingTimer.current = window.setTimeout(() => void flush(), 800);
      } catch (cause) {
        setState("failed");
        setSyncError(cause instanceof Error ? cause.message : "無法暫存草稿。請先複製文字並保持頁面。");
      }
    }, 200);
    return () => window.clearTimeout(localTimer.current);
  }, [snapshot, draft, enabled, locked, recovering, userId, incidentId, conflictDraft, flush]);

  useEffect(() => {
    if (!online || !draft || !enabled || locked || recovering || conflictDraft) return;
    void flush();
  }, [online, draft?.id, enabled, locked, recovering, conflictDraft, flush]);

  const refreshRemote = useCallback(() => {
    const current=latest.current;
    if(!current.draft||!current.online||current.locked||current.recovering||current.conflict)return Promise.resolve(false);
    const currentGeneration=generation.current;
    const queued=queue.current.then(async()=>{
      const local=latest.current;
      if(!local.draft||local.locked||local.recovering||local.conflict||generation.current!==currentGeneration)return null;
      try {
        const remote=await api.draft(local.draft.id);
        if(generation.current!==currentGeneration||latest.current.draft?.id!==local.draft.id)return null;
        if(remote.recordId){
          // 已有正式紀錄時不得合併或覆蓋；本機另有未提交文字則保留供人工核對。
          const newest=latest.current;
          const dirty=savedSnapshot.current!==JSON.stringify({payload:newest.payload,acknowledgements:newest.acknowledgements})
            && (!same(newest.payload,remote.payload)||!same(newest.acknowledgements,ackOf(remote)));
          if(dirty){
            try {
              await savePendingDraft({id:`${userId}:${incidentId}:${remote.id}`,draftId:remote.id,userId,incidentId,
                payload:newest.payload as Record<string,unknown>,baseVersion:local.draft.version,
                basePayload:baseSnapshot.current?.payload as Record<string,unknown>|undefined,
                baseAcknowledgements:baseSnapshot.current?.acknowledgements,acknowledgements:newest.acknowledgements,updatedAt:new Date().toISOString()});
            } catch { /* 保留本頁文字，不宣稱已儲存。 */ }
            latest.current={...latest.current,draft:remote,locked:true,conflict:true};
            onDraft(remote);setConflictDraft(remote);setState("conflict");
            setSyncError("正式紀錄已建立；本機另有未提交文字，請先核對並保留所需內容。");return remote;
          }
          latest.current={...latest.current,draft:remote,locked:true};
          onDraft(remote);onPayload(remote.payload);onAcknowledgements(ackOf(remote));
          setState("saved");setSyncError("");return remote;
        }
        if(remote.version===local.draft.version&&remote.state===local.draft.state)return remote;
        const newest=latest.current;
        const base=baseSnapshot.current;
        if(remote.state==="PENDING"&&base){
          const clean=savedSnapshot.current===JSON.stringify({payload:newest.payload,acknowledgements:newest.acknowledgements});
          const merged=clean?{payload:remote.payload,acknowledgements:ackOf(remote),conflicts:[]}:mergeReportDraft(base,{payload:newest.payload,acknowledgements:newest.acknowledgements},remote);
          if(!merged.conflicts.length){
            baseSnapshot.current={payload:remote.payload,acknowledgements:ackOf(remote)};
            savedSnapshot.current=JSON.stringify(baseSnapshot.current);
            latest.current={...latest.current,draft:remote,payload:merged.payload,acknowledgements:merged.acknowledgements};
            onDraft(remote);onPayload(merged.payload);onAcknowledgements(merged.acknowledgements);
            if(clean){await removePendingDraft(`${userId}:${incidentId}:${remote.id}`);setState("saved");}
            else {setState("local");}
            setSyncError("");return remote;
          }
        }
        latest.current.conflict=true;setConflictDraft(remote);setState("conflict");
        setSyncError("伺服器草稿已更新，請核對兩份內容再確認。");
      }catch(cause){setSyncError(cause instanceof Error?cause.message:"暫時無法核對最新草稿。");}
      return null;
    });
    queue.current=queued;
    return queued.then(Boolean);
  },[userId,incidentId,onDraft,onPayload,onAcknowledgements]);

  const chooseRemote = useCallback(async () => {
    if (!conflictDraft) return;
    const entryId = `${userId}:${incidentId}:${conflictDraft.id}`;
    const remote = await api.draft(conflictDraft.id);
    if (!remote) { setSyncError("無法重新取得伺服器草稿，請重試。"); return; }
    onDraft(remote);
    onPayload({ ...remote.payload, equipmentCode: remote.payload.equipmentCode, incidentId });
    onAcknowledgements({ resultAcknowledged: remote.resultAcknowledged === true, causeAcknowledged: remote.causeAcknowledged === true });
    await removePendingDraft(entryId);
    setConflictDraft(null); setSyncError(""); setState("saved");
    baseSnapshot.current = { payload: remote.payload, acknowledgements: ackOf(remote) };
    savedSnapshot.current = JSON.stringify(baseSnapshot.current);
  }, [conflictDraft, userId, incidentId, onDraft, onPayload, onAcknowledgements]);

  const chooseLocal = useCallback(async () => {
    if (!conflictDraft || !navigator.onLine) return null;
    const remote = await api.draft(conflictDraft.id);
    if (!remote) { setSyncError("無法重新取得伺服器草稿，請重試。"); return null; }
    if (remote.recordId || remote.state !== "PENDING") { setConflictDraft(remote);setSyncError("正式紀錄已建立或草稿已結束，不能覆蓋；請核對並保留本機文字。");return null; }
    onDraft(remote);
    const current = latest.current;
    setState("saving");
    try {
      const updated = await api.chat.updateDraft(remote.id, remote.version, current.payload, current.acknowledgements);
      latest.current = { ...latest.current, draft: updated, conflict: false };
      onDraft(updated);
      savedSnapshot.current = JSON.stringify({ payload: current.payload, acknowledgements: current.acknowledgements });
      baseSnapshot.current = { payload: updated.payload, acknowledgements: ackOf(updated) };
      await removePendingDraft(`${userId}:${incidentId}:${remote.id}`);
      setConflictDraft(null); setSyncError(""); setState("saved");
      return updated;
    } catch (cause) {
      setState("conflict");
      setSyncError(cause instanceof Error ? cause.message : "同步本機版本失敗，兩份內容仍保留。");
      return null;
    }
  }, [conflictDraft, onDraft, userId, incidentId]);

  const markSubmitting = useCallback(async (version: number) => {
    const current = latest.current;
    if (!current.draft) throw new Error("草稿不存在，無法記錄提交狀態。");
    const item = {
      id: `${userId}:${incidentId}:${current.draft.id}`,
      draftId: current.draft.id,
      userId,
      incidentId,
      payload: current.payload as Record<string, unknown>,
      baseVersion: version,
      acknowledgements: current.acknowledgements,
      updatedAt: new Date().toISOString(),
      submissionRecovery: { version, startedAt: new Date().toISOString() },
    };
    storageMode.current = await savePendingDraft(item);
  }, [userId, incidentId]);

  const completeSubmission = useCallback(async () => {
    if (!latest.current.draft || latest.current.conflict) return;
    await removePendingDraft(`${userId}:${incidentId}:${latest.current.draft.id}`);
  }, [userId, incidentId]);

  const syncLabel = state === "saved" ? "已儲存" : state === "unsaved" ? "未儲存" : state === "local" ? online ? "本機暫存／待同步" : "本機暫存／待同步" : state === "memory" ? "僅暫存在本頁" : state === "saving" ? "正在儲存" : state === "conflict" ? "版本衝突" : "同步失敗";
  return { state, recovering, syncLabel: recovering ? "正在恢復草稿" : syncLabel, syncError, conflictDraft, flush, refreshRemote, chooseRemote, chooseLocal, markSubmitting, completeSubmission, setConflictDraft };
}
