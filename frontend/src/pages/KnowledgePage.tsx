import { useCallback, useEffect, useState, type FormEvent } from "react";
import { api } from "../api";
import { EmptyState, ErrorNotice, LoadingState, PageHeading } from "../components/LoadingState";
import { timeLabel } from "../lib/presentation";
import type { KnowledgeDocument, User } from "../types";

export function KnowledgePage({ user }: { user: User }) {
  const canManage = user.role === "ADMIN";
  const [documents, setDocuments] = useState<KnowledgeDocument[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [busyId, setBusyId] = useState("");
  const [file, setFile] = useState<File | null>(null);
  const [title, setTitle] = useState("");
  const [documentType, setDocumentType] = useState("MANUAL");
  const [modelCode, setModelCode] = useState("");

  const load = useCallback(async () => {
    setError("");
    try { const page = await api.knowledge.documents(); setDocuments(page.items); }
    catch (cause) { setError(cause instanceof Error ? cause.message : "無法載入知識文件。"); }
    finally { setLoading(false); }
  }, []);
  useEffect(() => { void load(); }, [load]);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (!file || !canManage) return;
    setBusyId("upload"); setError(""); setNotice("");
    try {
      const result = await api.knowledge.upload(file, title.trim() || file.name, documentType, modelCode.trim());
      setNotice(`文件已接收，索引狀態：${statusLabel(result.status)}。`);
      setFile(null); setTitle(""); setModelCode("");
      const picker = document.getElementById("knowledge-file") as HTMLInputElement | null;
      if (picker) picker.value = "";
      await load();
    } catch (cause) { setError(cause instanceof Error ? cause.message : "文件上傳失敗。"); }
    finally { setBusyId(""); }
  };

  const runDocumentAction = async (id: string, action: "reindex" | "deactivate") => {
    setBusyId(id); setError(""); setNotice("");
    try {
      if (action === "deactivate") {
        if (!window.confirm("停用此文件版本？歷史引用會保留，原始文件不會被刪除。")) return;
        await api.knowledge.deactivate(id); setNotice("文件版本已停用。");
      } else { await api.knowledge.reindex(id); setNotice("已送出重新索引工作。"); }
      await load();
    } catch (cause) { setError(cause instanceof Error ? cause.message : "操作失敗。"); }
    finally { setBusyId(""); }
  };

  if (loading) return <main className="page"><LoadingState label="正在載入知識文件…" /></main>;
  return <main className="page">
    <PageHeading eyebrow="知識庫" title="知識文件" detail="選擇「檢視原始檔」閱讀手冊與 SOP；要詢問文件內容，請到 AI 助手描述型號與問題。" action={<button className="button button-secondary" onClick={() => void load()}>更新資料</button>} />
    {error && <ErrorNotice message={error} onRetry={() => void load()} />}{notice && <div className="success-notice" role="status">{notice}</div>}
    {canManage && <section className="section-block card-section upload-card"><div className="section-heading"><div><h2>匯入文件</h2><p>支援 PDF、TXT、DOCX、XLSX；單檔最大 20 MiB</p></div></div><form className="upload-form" onSubmit={(event) => void submit(event)}><label className="field-label">原始文件<input id="knowledge-file" type="file" accept=".pdf,.txt,.docx,.xlsx,application/pdf,text/plain,application/vnd.openxmlformats-officedocument.wordprocessingml.document,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" required onChange={(event) => setFile(event.target.files?.[0] || null)} /></label><label className="field-label">顯示名稱<input value={title} onChange={(event) => setTitle(event.target.value)} placeholder="未填時使用原始檔名" /></label><label className="field-label">文件類型<select value={documentType} onChange={(event) => setDocumentType(event.target.value)}><option value="MANUAL">設備手冊</option><option value="SOP">排查 SOP</option><option value="SAFETY">保養與安全</option><option value="SPECIFICATION">設備規格</option><option value="FAQ">常見問題</option></select></label><label className="field-label">適用型號（可留空）<input value={modelCode} onChange={(event) => setModelCode(event.target.value)} placeholder="例如 CV-A100" /></label><button className="button button-primary" disabled={!file || busyId === "upload"}>{busyId === "upload" ? "上傳中…" : "上傳並建立索引"}</button></form><p className="field-help">上傳後索引會在背景處理；處理失敗時可查看錯誤並重新索引。</p></section>}
    {!canManage && <div className="role-notice">目前帳號可以查閱引用來源；文件管理僅供管理者使用。</div>}
    <section className="section-block card-section"><div className="section-heading"><div><h2>已匯入文件</h2><p>原始檔保留供來源定位與歷史引用</p></div><span className="counter-chip">{documents.length}</span></div>{documents.length === 0 ? <EmptyState title="尚無知識文件" detail="管理者匯入文件後，索引狀態會顯示於此。" /> : <div className="document-grid">{documents.map((document) => <article className="document-card" key={document.id}><div className="document-type-icon" aria-hidden="true">{fileIcon(document.filename)}</div><div className="document-card-main"><div className="document-title-row"><h3>{document.title}</h3><span className={`status-tag index-${document.status.toLowerCase()}`}>{statusLabel(document.status)}</span></div><p>{document.filename}</p><div className="document-meta"><span>{document.modelCode ? "適用型號 " + document.modelCode : "全廠通用"}</span><span>版本 {document.version}</span><span>{document.chunkCount} 個段落</span><span>{timeLabel(document.createdAt)}</span></div>{document.errorSummary && <p className="document-error">{document.errorSummary}</p>}<div className="document-actions"><a className="text-link" href={api.knowledge.downloadUrl(document.id)} target="_blank" rel="noreferrer">檢視原始檔 <span aria-hidden="true">↗</span></a>{canManage && <><button className="text-button" disabled={busyId === document.id || document.status === "INACTIVE"} onClick={() => void runDocumentAction(document.id, "reindex")}>重新索引</button><button className="text-button destructive-text" disabled={busyId === document.id || document.status === "INACTIVE"} onClick={() => void runDocumentAction(document.id, "deactivate")}>停用</button></>}</div></div></article>)}</div>}</section>
  </main>;
}

function statusLabel(status: string) { return ({ PENDING: "排隊中", PARSING: "解析中", EMBEDDING: "建立向量中", READY: "可供查詢", FAILED: "處理失敗", INACTIVE: "已停用" } as Record<string, string>)[status] || status; }
function fileIcon(name: string) { const extension = name.split(".").pop()?.toLowerCase(); return ({ pdf: "PDF", txt: "TXT", docx: "DOC", xlsx: "XLS" } as Record<string, string>)[extension || ""] || "FILE"; }
