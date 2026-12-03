import { useEffect, useRef, useState } from "react";
import { Icon } from "./Icon";
import { api } from "../api";

export function VoiceInput({ disabled = false, remaining = 4000, onText }: { disabled?: boolean; remaining?: number; onText: (text: string) => void }) {
  const [state, setState] = useState<"idle" | "starting" | "recording" | "transcribing">("idle");
  const [message, setMessage] = useState("");
  const media = useRef<MediaRecorder | null>(null);
  const stream = useRef<MediaStream | null>(null);
  const timer = useRef<number | undefined>(undefined);
  const generation = useRef(0);
  const callback = useRef(onText);
  callback.current = onText;
  const capacity = useRef(remaining); capacity.current = remaining;
  const release = () => { window.clearTimeout(timer.current); stream.current?.getTracks().forEach((track) => track.stop()); stream.current = null; };
  const cancel = () => {
    generation.current++;
    if (media.current?.state === "recording") { media.current.onstop = null; media.current.stop(); }
    release(); setState("idle"); setMessage("錄音已取消，未加入文字。");
  };
  useEffect(() => () => { generation.current++; if (media.current?.state === "recording") { media.current.onstop = null; media.current.stop(); } release(); }, []);
  useEffect(() => { if (disabled) cancel(); }, [disabled]);
  const start = async () => {
    if (!navigator.onLine) { setMessage("離線時無法轉寫，請先使用文字輸入。"); return; }
    if (!navigator.mediaDevices?.getUserMedia || !window.MediaRecorder) { setMessage("此瀏覽器不支援錄音，請使用 HTTPS 或本機瀏覽器，並允許麥克風權限。"); return; }
    const token = ++generation.current;
    setState("starting"); setMessage("");
    try {
      const tracks = await navigator.mediaDevices.getUserMedia({ audio: true });
      if (token !== generation.current) { tracks.getTracks().forEach((track) => track.stop()); return; }
      stream.current = tracks;
      const mime = ["audio/webm;codecs=opus", "audio/webm", "audio/mp4"].find((type) => MediaRecorder.isTypeSupported(type));
      const recorder = new MediaRecorder(tracks, mime ? { mimeType: mime } : undefined);
      media.current = recorder;
      const chunks: BlobPart[] = [];
      recorder.ondataavailable = (event) => { if (event.data.size) chunks.push(event.data); };
      // 手動停止與滿一分鐘共用轉寫流程，取消及離頁不送出音訊。
      recorder.onstop = async () => {
        release(); if (token !== generation.current) return;
        const blob = new Blob(chunks, { type: recorder.mimeType || "audio/webm" });
        if (!blob.size || blob.size > 10 * 1024 * 1024) { setState("idle"); setMessage("錄音為空或超過 10 MiB，請重新錄製。"); return; }
        setState("transcribing"); setMessage("正在轉寫…");
        try {
          const result = await api.transcribe(blob);
          if (token !== generation.current) return;
          if (result.text.length > capacity.current) { setMessage("轉寫文字超過欄位剩餘容量，請縮短錄音後重試。"); return; }
          callback.current(result.text); setMessage(`轉寫完成，請檢查文字後再確認。${result.warnings.join("；")}`);
        } catch (error) { if (token === generation.current) setMessage(error instanceof Error ? error.message : "轉寫失敗，請重試或使用文字。"); }
        finally { if (token === generation.current) setState("idle"); }
      };
      recorder.start(); setState("recording"); setMessage("錄音中，最長 60 秒；停止後轉成文字。");
      timer.current = window.setTimeout(() => { if (recorder.state === "recording") recorder.stop(); }, 60_000);
    } catch { release(); if (token === generation.current) { setState("idle"); setMessage("無法啟用麥克風，請檢查權限或使用文字。"); } }
  };
  return <div className="voice-input"><button type="button" className={`icon-button microphone-button${state === "recording" ? " recording" : ""}`} aria-label={state === "recording" ? "停止錄音" : state === "transcribing" ? "正在轉寫" : "語音輸入"} disabled={disabled || state === "starting" || state === "transcribing"} onClick={() => state === "recording" ? media.current?.stop() : void start()}>{state === "recording" ? <Icon name="stop" size={17} /> : state === "transcribing" || state === "starting" ? "…" : <Icon name="microphone" size={17} />}</button>{state !== "idle" && <button type="button" className="button button-secondary" onClick={cancel}>取消</button>}{message && <span className="voice-input-status" role="status">{message}</span>}</div>;
}
