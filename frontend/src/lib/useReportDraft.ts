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

export function useReportDraft(options: Options) {
  const { userId, incidentId, draft, payload, acknowledgements, enabled, online, locked, onDraft, onPayload, onAcknowledgements } = options;
  const [state, setState] = useState<ReportSyncState>("saved");
  const [conflictDraft, setConflictDraft] = useState<MaintenanceDraft | null>(null);
  const [syncError, setSyncError] = useState("");
  const latest = useRef({ draft, payload, acknowledgements, online, locked });
  const pendingTimer = useRef<number | undefined>(undefined);
  const localTimer = useRef<number | undefined>(undefined);
  const queue = useRef<Promise<MaintenanceDraft | null>>(Promise.resolve(null));
  const savedSnapshot = useRef("");
  const generation = useRef(0);
  const storageMode = useRef<"indexeddb" | "memory">("indexeddb");

  latest.current = { draft, payload, acknowledgements, online, locked };
  const snapshot = JSON.stringify({ payload, acknowledgements });

  useEffect(() => {
    generation.current++;
    setConflictDraft(null);
    setSyncError("");
    setState("saved");
    savedSnapshot.current = JSON.stringify({ payload, acknowledgements });
    return () => {
      generation.current++;
      window.clearTimeout(pendingTimer.current);
      window.clearTimeout(localTimer.current);
    };
  // Each draft has its own synchronization lifecycle.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [userId, incidentId, draft?.id]);

  useEffect(() => {
    if (!draft || !enabled || locked) return;
    let alive = true;
    void listPendingDrafts(userId).then(async (items) => {
      const item = items.find((entry) => entry.draftId === draft.id && entry.incidentId === incidentId);
      if (!alive || !item) return;
      if (item.baseVersion !== draft.version) {
        const remote = await api.draft(draft.id).catch(() => null);
        if (remote) onDraft(remote);
        setConflictDraft(remote);
        setState("conflict");
        setSyncError("此裝置有尚未同步的內容，伺服器草稿也已更新。請比較版本後選擇保留哪一份。");
        onPayload({ ...item.payload, equipmentCode: draft.payload.equipmentCode, incidentId });
        onAcknowledgements(item.acknowledgements);
        return;
      }
      onPayload({ ...item.payload, equipmentCode: draft.payload.equipmentCode, incidentId });
      onAcknowledgements(item.acknowledgements);
      setState("local");
      storageMode.current = "indexeddb";
    }).catch(() => undefined);
    return () => { alive = false; };
  // Recover once for each server draft.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [userId, incidentId, draft?.id, onDraft, onPayload, onAcknowledgements]);

  const flush = useCallback(() => {
    window.clearTimeout(pendingTimer.current);
    window.clearTimeout(localTimer.current);
    const value = latest.current;
    const currentDraft = value.draft;
    if (!currentDraft || !value.online || value.locked || conflictDraft) return Promise.resolve(null);
    const currentGeneration = generation.current;
    const queued = queue.current.then(async () => {
      const active = latest.current;
      if (!active.draft || active.draft.id !== currentDraft.id || !active.online || active.locked) return null;
      const target = { payload: active.payload, acknowledgements: active.acknowledgements };
      if (savedSnapshot.current === JSON.stringify(target)) return active.draft;
      const entry = {
        id: `${userId}:${incidentId}:${currentDraft.id}`,
        draftId: currentDraft.id,
        userId,
        incidentId,
        payload: target.payload as Record<string, unknown>,
        baseVersion: active.draft.version,
        acknowledgements: target.acknowledgements,
        updatedAt: new Date().toISOString(),
      };
      setState("saving");
      try {
        storageMode.current = await savePendingDraft(entry);
        const updated = await api.chat.updateDraft(active.draft.id, active.draft.version, active.payload, active.acknowledgements);
        if (generation.current !== currentGeneration || latest.current.draft?.id !== active.draft.id) return null;
        onDraft(updated);
        savedSnapshot.current = JSON.stringify(target);
        await removePendingDraft(entry.id);
        setSyncError("");
        setState("saved");
        return updated;
      } catch (cause) {
        if (cause instanceof ApiError && cause.status === 409) {
          const remote = await api.draft(active.draft.id).catch(() => null);
          if (remote) onDraft(remote);
          setConflictDraft(remote);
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
  }, [userId, incidentId, conflictDraft, onDraft]);

  useEffect(() => {
    if (!draft || !enabled || locked || conflictDraft || savedSnapshot.current === snapshot) return;
    setState("unsaved");
    window.clearTimeout(localTimer.current);
    localTimer.current = window.setTimeout(async () => {
      const current = latest.current;
      if (!current.draft || current.draft.id !== draft.id || current.locked) return;
      const entry = {
        id: `${userId}:${incidentId}:${draft.id}`,
        draftId: draft.id,
        userId,
        incidentId,
        payload: current.payload as Record<string, unknown>,
        baseVersion: current.draft.version,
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
  }, [snapshot, draft, enabled, locked, userId, incidentId, conflictDraft, flush]);

  useEffect(() => {
    if (!online || !draft || !enabled || locked || conflictDraft) return;
    void flush();
  }, [online, draft?.id, enabled, locked, conflictDraft, flush]);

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
    savedSnapshot.current = JSON.stringify({ payload: remote.payload, acknowledgements: { resultAcknowledged: remote.resultAcknowledged === true, causeAcknowledged: remote.causeAcknowledged === true } });
  }, [conflictDraft, userId, incidentId, onDraft, onPayload, onAcknowledgements]);

  const chooseLocal = useCallback(async () => {
    if (!conflictDraft || !navigator.onLine) return null;
    const remote = await api.draft(conflictDraft.id);
    if (!remote) { setSyncError("無法重新取得伺服器草稿，請重試。"); return null; }
    onDraft(remote);
    const current = latest.current;
    setState("saving");
    try {
      const updated = await api.chat.updateDraft(remote.id, remote.version, current.payload, current.acknowledgements);
      onDraft(updated);
      savedSnapshot.current = JSON.stringify({ payload: current.payload, acknowledgements: current.acknowledgements });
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
    if (!latest.current.draft) return;
    await removePendingDraft(`${userId}:${incidentId}:${latest.current.draft.id}`);
  }, [userId, incidentId]);

  const syncLabel = state === "saved" ? "已儲存" : state === "unsaved" ? "未儲存" : state === "local" ? online ? "本機暫存／待同步" : "本機暫存／待同步" : state === "memory" ? "僅暫存在本頁" : state === "saving" ? "正在儲存" : state === "conflict" ? "版本衝突" : "同步失敗";
  return { state, syncLabel, syncError, conflictDraft, flush, chooseRemote, chooseLocal, markSubmitting, completeSubmission, setConflictDraft };
}
