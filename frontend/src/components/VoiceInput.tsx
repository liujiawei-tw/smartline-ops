import { useEffect, useRef, useState } from "react";
import { Icon } from "./Icon";

export function VoiceInput({ disabled = false, remaining = 4000, onText, onActiveChange }: { disabled?: boolean; remaining?: number; onText: (text: string) => void; onActiveChange?: (active: boolean) => void }) {
  const [state, setState] = useState<"idle" | "starting" | "recording" | "finishing">("idle");
  const phase = useRef(state);
  const [message, setMessage] = useState("");
  const [partial, setPartial] = useState("");
  const stream = useRef<MediaStream | null>(null);
  const socket = useRef<WebSocket | null>(null);
  const context = useRef<AudioContext | null>(null);
  const processor = useRef<ScriptProcessorNode | null>(null);
  const source = useRef<MediaStreamAudioSourceNode | null>(null);
  const timer = useRef<number | undefined>(undefined);
  const generation = useRef(0);
  const recording = useRef(false);
  const callback = useRef(onText); callback.current = onText;
  const capacity = useRef(remaining); capacity.current = remaining;
  const transcript = useRef("");
  const activeCallback = useRef(onActiveChange); activeCallback.current = onActiveChange;
  const updateState = (next: typeof state) => { phase.current = next; setState(next); activeCallback.current?.(next !== "idle"); };

  const cleanup = () => {
    window.clearTimeout(timer.current);
    processor.current?.disconnect(); source.current?.disconnect();
    processor.current = null; source.current = null;
    stream.current?.getTracks().forEach((track) => track.stop()); stream.current = null;
    void context.current?.close(); context.current = null;
  };
  const cancel = () => {
    generation.current++; recording.current = false; cleanup();
    if (socket.current && socket.current.readyState < WebSocket.CLOSING) socket.current.close(1000, "cancelled");
    socket.current = null; updateState("idle"); setPartial(""); setMessage("即時聽寫已停止。");
  };
  useEffect(() => () => { generation.current++; cleanup(); socket.current?.close(); activeCallback.current?.(false); }, []);
  useEffect(() => { if (disabled && phase.current !== "idle") cancel(); }, [disabled]);

  const stop = () => {
    if (!recording.current) return;
    recording.current = false;
    cleanup(); updateState("finishing"); setMessage("正在完成最後一句…");
    try { if (socket.current?.readyState === WebSocket.OPEN) socket.current.send("stop"); } catch { /* 連線同時關閉仍需收尾。 */ }
    timer.current = window.setTimeout(() => {
      if (transcript.current) { setMessage("聽寫完成，請檢查文字後再確認。"); }
      else setMessage("沒有收到可用文字，請重試或使用文字輸入。");
      generation.current++; socket.current?.close(); socket.current = null; setPartial(""); updateState("idle");
    }, 5000);
  };

  const start = async () => {
    if (phase.current !== "idle" || remaining <= 0) return;
    if (!navigator.onLine) { setMessage("離線時無法即時聽寫，請使用文字輸入。"); return; }
    if (!navigator.mediaDevices?.getUserMedia || !window.AudioContext) { setMessage("此瀏覽器不支援麥克風串流，請使用 HTTPS 或文字輸入。"); return; }
    const token = ++generation.current; transcript.current = ""; setPartial(""); updateState("starting"); setMessage("正在連線即時聽寫…");
    try {
      const mic = await navigator.mediaDevices.getUserMedia({ audio: { channelCount: 1, echoCancellation: true, noiseSuppression: true } });
      if (token !== generation.current) { mic.getTracks().forEach((track) => track.stop()); return; }
      stream.current = mic;
      const protocol = location.protocol === "https:" ? "wss:" : "ws:";
      const ws = new WebSocket(`${protocol}//${location.host}/api/speech/live`); socket.current = ws;
      // 麥克風已授權，但語音服務未回 ready 時也必須釋放資源。
      const fail = (reason: string) => {
        if(token !== generation.current)return;
        generation.current++;recording.current=false;cleanup();
        if(ws.readyState < WebSocket.CLOSING)ws.close();
        socket.current=null;updateState("idle");setPartial("");setMessage(reason);
      };
      timer.current=window.setTimeout(()=>fail("即時聽寫連線逾時，請重試或改用文字輸入。"),15000);
      ws.onmessage = (event) => {
        if (token !== generation.current) return;
        let data: { type: string; text: string };
        try { data = JSON.parse(String(event.data)); } catch { return; }
        if (data.type === "ready" && token === generation.current && phase.current === "starting") {
          window.clearTimeout(timer.current);
          try {
          const audio = new AudioContext(); context.current = audio;
          const input = audio.createMediaStreamSource(mic); source.current = input;
          const node = audio.createScriptProcessor(4096, 1, 1); processor.current = node;
          node.onaudioprocess = (process) => {
            if (token !== generation.current || !recording.current || ws.readyState !== WebSocket.OPEN) return;
            // 網路壅塞時停止收音，避免無上限累積音訊。
            if (ws.bufferedAmount > 256 * 1024) { fail("語音連線壅塞，已停止聽寫；已收到的文字仍保留。"); return; }
            const samples = process.inputBuffer.getChannelData(0);
            const ratio = audio.sampleRate / 16000;
            const output = new Int16Array(Math.ceil(samples.length / ratio));
            for (let i = 0; i < output.length; i++) {
              const sample = samples[Math.min(Math.floor(i * ratio), samples.length - 1)];
              output[i] = Math.max(-1, Math.min(1, sample)) * (sample < 0 ? 0x8000 : 0x7fff);
            }
            try { ws.send(output.buffer); } catch { fail("語音連線中斷，已收到的文字仍保留。"); }
          };
          input.connect(node); node.connect(audio.destination);
          recording.current = true;
          updateState("recording"); setMessage("即時聽寫中，內容會逐句顯示；最長 60 秒。");
          timer.current = window.setTimeout(stop, 60_000);
          void audio.resume().catch(()=>fail("無法啟用音訊，請重新聽寫或使用文字輸入。"));
          } catch { fail("無法啟用音訊，請重新聽寫或使用文字輸入。"); }
        } else if (data.type === "interim") setPartial(`${transcript.current}${data.text}`);
        else if (data.type === "final" && data.text) {
          transcript.current += data.text;
          if (data.text.length <= capacity.current) {
            capacity.current = Math.max(0, capacity.current - data.text.length - 1);
            callback.current(data.text);
          } else { stop(); setMessage("聽寫文字超過欄位剩餘容量，請檢查內容。"); }
          setPartial(transcript.current);
        }
        else if (data.type === "error") fail(data.text || "即時聽寫服務發生錯誤。");
      };
      ws.onerror = () => fail("即時聽寫連線失敗，請改用文字輸入或重試。");
      ws.onclose = (event) => {
        if (token !== generation.current) return;
        const finished = phase.current === "finishing" && event.code === 1000;
        fail(finished ? (transcript.current ? "聽寫完成，請檢查文字後再確認。" : "沒有收到可用文字，請重試或使用文字輸入。") : "即時聽寫服務已中斷，已收到的文字仍保留。");
      };
    } catch { if (token !== generation.current) return; recording.current = false; cleanup(); updateState("idle"); setMessage("無法啟用麥克風，請檢查權限或使用文字輸入。"); }
  };

  return <div className="voice-input"><button type="button" className={`icon-button microphone-button${state === "recording" ? " recording" : ""}`} aria-label={state === "recording" ? "停止聽寫" : "即時語音聽寫"} disabled={disabled || (state === "idle" && remaining <= 0) || state === "starting" || state === "finishing"} onClick={() => state === "recording" ? stop() : void start()}>{state === "recording" ? <Icon name="stop" size={17} /> : state !== "idle" ? "…" : <Icon name="microphone" size={17} />}</button>{state !== "idle" && <button type="button" className="button button-secondary" onClick={cancel}>取消</button>}{(message || partial) && <span className="voice-input-status" role="status">{message}{partial ? ` ${partial}` : ""}</span>}</div>;
}
