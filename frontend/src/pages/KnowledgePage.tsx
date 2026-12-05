import { useCallback, useEffect, useRef, useState, type FormEvent } from "react";
import { api } from "../api";
import { useSearchParams } from "react-router";
import { EmptyState, ErrorNotice, LoadingState, PageHeading } from "../components/LoadingState";
import { timeLabel } from "../lib/presentation";
import type { KnowledgeDocument, User } from "../types";

export function KnowledgePage({ user }: { user: User }) {
  const canManage = user.role === "ADMIN";
  const [params,setParams]=useSearchParams();
  const pinnedId=params.get("document") || "";
  const [documents, setDocuments] = useState<KnowledgeDocument[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [busyId, setBusyId] = useState("");
  const [file, setFile] = useState<File | null>(null);
  const [title, setTitle] = useState("");
  const [documentType, setDocumentType] = useState("MANUAL");
  const [modelCode, setModelCode] = useState("");
  const [query,setQuery] = useState("");
  const [kind,setKind] = useState("ALL");
  const [debouncedQuery,setDebouncedQuery] = useState("");
  useEffect(()=>{const timer=window.setTimeout(()=>{setPage(0);setDebouncedQuery(query.trim());},250);return()=>window.clearTimeout(timer);},[query]);
  const [uploadOpen,setUploadOpen] = useState(false);
  const [versionTarget,setVersionTarget] = useState<KnowledgeDocument | null>(null);
  const uploadRef = useRef<HTMLElement | null>(null);
  const openUpload = (target: KnowledgeDocument | null) => {
    setVersionTarget(target);setFile(null);setTitle(target?.title || "");setDocumentType(target?.documentType || "MANUAL");setModelCode(target?.modelCode || "");
    const picker=document.getElementById("knowledge-file") as HTMLInputElement | null;if(picker)picker.value="";
    setUploadOpen(true);
  };
  useEffect(()=>{if(uploadOpen){uploadRef.current?.scrollIntoView({block:"nearest"});document.getElementById("knowledge-file")?.focus();}},[uploadOpen,versionTarget?.id]);
  const [manageId,setManageId] = useState("");
  const [total,setTotal] = useState(0);
  const [page,setPage] = useState(0);
  const loadSequence=useRef(0);

  const load = useCallback(async () => {
    const sequence=++loadSequence.current;setLoading(true);setError("");
    try {
      if(pinnedId){const item=await api.knowledge.document(pinnedId);if(sequence!==loadSequence.current)return;setDocuments([item]);setTotal(1);return;}
      const result = await api.knowledge.documents(page,debouncedQuery,kind==="ALL"?"":kind); if(sequence!==loadSequence.current)return;setDocuments(result.items);setTotal(result.totalElements);if(page>0&&page>=result.totalPages)setPage(Math.max(0,result.totalPages-1)); }
    catch (cause) { if(sequence===loadSequence.current){setDocuments([]);setTotal(0);setError(cause instanceof Error ? cause.message : "無法載入知識文件。");} }
    finally { if(sequence===loadSequence.current)setLoading(false); }
  }, [page,debouncedQuery,kind,pinnedId]);
  useEffect(() => { setLoading(true); void load(); }, [load]);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (!file || !canManage || busyId) return;
    setBusyId("upload"); setError(""); setNotice("");
    try {
      const result = await api.knowledge.upload(file, title.trim() || file.name, documentType, modelCode.trim(), versionTarget?.logicalDocumentId);
      setNotice(`文件已接收，索引狀態：${statusLabel(result.status)}。`);
      setFile(null); setTitle(""); setModelCode(""); setUploadOpen(false); setVersionTarget(null);
      const picker = document.getElementById("knowledge-file") as HTMLInputElement | null;
      if (picker) picker.value = "";
      if(pinnedId){setParams({document:result.documentId});}else{await load();}
    } catch (cause) { setError(cause instanceof Error ? cause.message : "文件上傳失敗。"); }
    finally { setBusyId(""); }
  };

  const runDocumentAction = async (id: string, action: "reindex" | "deactivate") => {
    if (!canManage || busyId) return;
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

  const visible = documents;
  return <main className="page fluid-library">
    <PageHeading title="知識文件" detail="查找設備手冊、排查方法與安全規範。" action={<div className="fluid-actions"><button className="button button-secondary" disabled={Boolean(busyId)} onClick={()=>void load()}>更新</button>{canManage&&<button className="button button-primary" disabled={Boolean(busyId)} onClick={()=>uploadOpen?setUploadOpen(false):openUpload(null)}>{uploadOpen?"收合匯入":"匯入文件"}</button>}</div>}/>
    {error && <ErrorNotice message={error} onRetry={()=>void load()}/>} {notice&&<div className="success-notice" role="status">{notice}</div>}
    {pinnedId && <section className="fluid-directory-tools"><span>正在查看 AI 引用的指定文件版本</span><button className="button button-secondary" onClick={()=>{setParams({});setPage(0);}}>返回完整文件庫</button></section>}
    {!pinnedId && <section className="fluid-directory-tools"><label>搜尋文件庫<input type="search" maxLength={120} value={query} onChange={event=>setQuery(event.target.value)} placeholder="文件名稱、型號"/></label><label>類型<select value={kind} onChange={event=>{setPage(0);setKind(event.target.value);}}><option value="ALL">全部類型</option>{Object.entries({MANUAL:"設備手冊",SOP:"排查 SOP",SAFETY:"保養與安全",SPECIFICATION:"設備規格",FAQ:"常見問題"}).map(([key,label])=><option key={key} value={key}>{label}</option>)}</select></label></section>}
    {canManage && uploadOpen && <section className="section-block card-section upload-card" ref={uploadRef}><div className="section-heading"><div><h2>{versionTarget?"上傳文件新版本":"匯入文件"}</h2>{versionTarget&&<p>更新：{versionTarget.title}；既有版本及引用保留。</p>}<p>支援 PDF、TXT、DOCX、XLSX；單檔最大 20 MiB</p></div></div><form className="upload-form" onSubmit={(event) => void submit(event)}><label className="field-label">原始文件<input id="knowledge-file" type="file" accept=".pdf,.txt,.docx,.xlsx,application/pdf,text/plain,application/vnd.openxmlformats-officedocument.wordprocessingml.document,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" required onChange={(event) => setFile(event.target.files?.[0] || null)} /></label><label className="field-label">顯示名稱<input value={title} onChange={(event) => setTitle(event.target.value)} placeholder="未填時使用原始檔名" /></label><label className="field-label">文件類型<select value={documentType} onChange={(event) => setDocumentType(event.target.value)}><option value="MANUAL">設備手冊</option><option value="SOP">排查 SOP</option><option value="SAFETY">保養與安全</option><option value="SPECIFICATION">設備規格</option><option value="FAQ">常見問題</option></select></label><label className="field-label">適用型號（可留空）<input value={modelCode} onChange={(event) => setModelCode(event.target.value)} placeholder="例如 CV-A100" /></label><button className="button button-primary" disabled={!file || busyId === "upload"}>{busyId === "upload" ? "上傳中…" : "上傳並建立索引"}</button></form><p className="field-help">上傳後索引會在背景處理；處理失敗時可查看錯誤並重新索引。</p></section>}
    <section className="fluid-directory" aria-label="知識文件清單"><header className="section-heading"><h2>文件庫</h2><span>本頁 {visible.length} 筆 · 共 {total} 筆</span></header>{loading?<LoadingState label="正在載入知識文件…"/>:!visible.length?<EmptyState title={error?"文件資料暫時不可用":"沒有符合條件的文件"}/>:visible.map(item=><article className="fluid-document-row" key={item.id}><span className="document-type-icon" aria-hidden="true">{fileIcon(item.filename)}</span><div className="fluid-document-info"><h3>{item.title}</h3><p>{item.filename} · {item.modelCode||"全廠通用"} · 版本 {item.version}</p><span className={`status-tag index-${item.status.toLowerCase()}`}>{item.status==="READY" ? item.currentVersion===true?"目前檢索版本":item.currentVersion===false?"歷史索引版本":"已建立索引":statusLabel(item.status)}</span>{item.errorSummary&&<p className="document-error">{item.errorSummary}</p>}<small>{item.chunkCount} 個段落 · {timeLabel(item.createdAt)}</small></div><div className="fluid-document-actions"><a className="button button-secondary" href={api.knowledge.downloadUrl(item.id)} target="_blank" rel="noreferrer">閱讀原始檔 ↗</a>{canManage&&<button className="text-button" aria-expanded={manageId===item.id} onClick={()=>setManageId(current=>current===item.id?"":item.id)}>管理</button>}</div>{canManage&&manageId===item.id&&<div className="fluid-document-manage"><button className="button button-primary" disabled={Boolean(busyId)} onClick={()=>openUpload(item)}>上傳新版本</button><button className="button button-secondary" disabled={Boolean(busyId)||item.status==="INACTIVE"} onClick={()=>void runDocumentAction(item.id,"reindex")}>重新索引</button><button className="button button-warning" disabled={Boolean(busyId)||item.status==="INACTIVE"} onClick={()=>void runDocumentAction(item.id,"deactivate")}>停用版本</button></div>}</article>)}</section>
    {total>100&&<nav className="records-pagination" aria-label="文件分頁"><button className="button button-secondary" disabled={page===0||Boolean(busyId)} onClick={()=>setPage(v=>v-1)}>上一頁</button><span>第 {page+1} / {Math.ceil(total/100)} 頁</span><button className="button button-secondary" disabled={(page+1)*100>=total||Boolean(busyId)} onClick={()=>setPage(v=>v+1)}>下一頁</button></nav>}

  </main>;
}

function statusLabel(status: string) { return ({ PENDING: "排隊中", PARSING: "解析中", EMBEDDING: "建立向量中", READY: "可供查詢", FAILED: "處理失敗", INACTIVE: "已停用" } as Record<string, string>)[status] || status; }
function fileIcon(name: string) { const extension = name.split(".").pop()?.toLowerCase(); return ({ pdf: "PDF", txt: "TXT", docx: "DOC", xlsx: "XLS" } as Record<string, string>)[extension || ""] || "FILE"; }
