import { useEffect, useRef, useState, type FormEvent } from "react";
import { Link } from "react-router";
import { api, ApiError } from "../api";
import { Icon } from "../components/Icon";
import { EmptyState, ErrorNotice, LoadingState, PageHeading } from "../components/LoadingState";
import { timeLabel } from "../lib/presentation";
import type { ManagedUser, Page, User, UserRole } from "../types";

type EditorMode = "create" | "edit" | "password" | "delete";
const roles: UserRole[] = ["OPERATOR", "ENGINEER", "ADMIN"];
const roleNames: Record<UserRole, string> = { OPERATOR: "產線操作員", ENGINEER: "維修工程師", ADMIN: "管理者" };

export function UsersPage({ user }: { user: User }) {
  const [data, setData] = useState<Page<ManagedUser> | null>(null);
  const [page, setPage] = useState(0);
  const [search, setSearch] = useState("");
  const [query, setQuery] = useState("");
  const [refresh, setRefresh] = useState(0);
  const [loading, setLoading] = useState(true);
  const [listError, setListError] = useState("");
  const [notice, setNotice] = useState("");
  const [mode, setMode] = useState<EditorMode | null>(null);
  const [selected, setSelected] = useState<ManagedUser | null>(null);
  const [username, setUsername] = useState("");
  const [role, setRole] = useState<UserRole>("OPERATOR");
  const [enabled, setEnabled] = useState(true);
  const [password, setPassword] = useState("");
  const [confirmation, setConfirmation] = useState("");
  const [formError, setFormError] = useState("");
  const [conflict, setConflict] = useState(false);
  const [busy, setBusy] = useState(false);
  const editorRef = useRef<HTMLElement>(null);
  const headingRef = useRef<HTMLHeadingElement>(null);
  const isSelf = selected?.id === user.id;

  useEffect(() => {
    let alive = true;
    setLoading(true); setListError("");
    void api.users.list(page, query).then((result) => { if (alive) setData(result); })
      .catch((cause) => { if (alive) setListError(messageFor(cause)); })
      .finally(() => { if (alive) setLoading(false); });
    return () => { alive = false; };
  }, [page, query, refresh]);

  const openEditor = (nextMode: EditorMode, target: ManagedUser | null = null) => {
    setSelected(target); setMode(nextMode); setUsername(target?.username || "");
    setRole(target?.role || "OPERATOR"); setEnabled(target?.enabled ?? true);
    setPassword(""); setConfirmation(""); setFormError(""); setConflict(false); setNotice("");
  };

  useEffect(() => {
    if (!mode) return;
    headingRef.current?.focus({ preventScroll: true });
    editorRef.current?.scrollIntoView({ behavior: "smooth", block: "nearest" });
  }, [mode, selected?.id]);

  const closeEditor = () => {
    setMode(null); setSelected(null); setPassword(""); setConfirmation(""); setFormError(""); setConflict(false);
  };

  const reloadSelected = async () => {
    if (!selected) return;
    setBusy(true); setFormError("");
    try {
      const result = await api.users.list(0, selected.username);
      const latest = result.items.find((item) => item.id === selected.id);
      if (!latest) { setFormError("找不到這個使用者，請關閉表單並重新整理清單。"); return; }
      setSelected(latest); setRole(latest.role); setEnabled(latest.enabled); setConflict(false);
      setPassword(""); setConfirmation("");
      setRefresh((value) => value + 1);
    } catch (cause) { setFormError(messageFor(cause)); }
    finally { setBusy(false); }
  };

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (!mode || busy || conflict) return;
    setFormError(""); setNotice("");
    if (mode === "create" && !/^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$/.test(username.trim())) {
      setFormError("帳號需以英文字母或數字開頭，可使用英數字、句點、底線及連字號，最多 80 字元。"); return;
    }
    if (mode === "delete") {
      if (!selected || confirmation !== selected.username) { setFormError("請完整輸入欲刪除的帳號名稱。"); return; }
      if (!window.confirm(`永久刪除帳號 ${selected.username}？此操作無法復原；歷史維修及稽核資料會保留。`)) return;
    }
    if (mode === "create" || mode === "password") {
      if (Array.from(password).length < 1 || Array.from(password).length > 4) { setFormError("密碼請輸入 1–4 個字元，不限字母、數字或符號。"); return; }
      if (password !== confirmation) { setFormError("兩次密碼不一致，請重新確認。"); return; }
    }
    setBusy(true);
    try {
      let saved: ManagedUser;
      if (mode === "delete" && selected) {
        await api.users.delete(selected.id, selected.version, confirmation);
        setNotice(`已永久刪除帳號 ${selected.username}，歷史維修與稽核資料已保留。`);
        closeEditor(); setRefresh((value) => value + 1); return;
      }
      if (mode === "create") {
        saved = await api.users.create({ username: username.trim(), password, role });
        setNotice(`已建立帳號 ${saved.username}，現在可以登入。請透過適當管道將密碼提供給本人。`);
      } else if (selected && mode === "password") {
        saved = await api.users.resetPassword(selected.id, selected.version, password);
        setNotice(`已重設 ${saved.username} 的密碼。該使用者須以新密碼重新登入。`);
      } else if (selected) {
        saved = await api.users.update(selected.id, { version: selected.version, role, enabled });
        setNotice(`已更新 ${saved.username} 的帳號設定。${saved.enabled ? "使用者須重新登入以套用權限。" : "此帳號已無法登入。"}`);
      } else { return; }
      closeEditor(); setRefresh((value) => value + 1);
    } catch (cause) {
      setFormError(messageFor(cause));
      if (cause instanceof ApiError && cause.status === 409 && mode !== "create") setConflict(true);
    } finally { setBusy(false); }
  };

  return <main className="page users-page">
    <PageHeading title="使用者管理" detail="新增帳號、調整權限、重設密碼或永久刪除帳號。歷史維修及稽核資料會保留。" action={<button className="button button-primary" disabled={busy} onClick={() => openEditor("create")}><Icon name="plus" />新增使用者</button>} />
    {notice && <div className="success-notice" role="status">{notice}</div>}
    <div className="users-toolbar">
      <form className="users-search" role="search" onSubmit={(event) => { event.preventDefault(); setPage(0); setQuery(search.trim()); setRefresh((value) => value + 1); }}>
        <label className="field-label" htmlFor="user-search">搜尋帳號</label>
        <div className="users-search-row"><input id="user-search" type="search" maxLength={80} value={search} onChange={(event) => setSearch(event.target.value)} placeholder="輸入帳號名稱" /><button className="button button-secondary" disabled={loading}>搜尋</button></div>
      </form>
      <div className="users-toolbar-actions"><button className="button button-secondary" disabled={loading || busy} onClick={() => setRefresh((value) => value + 1)}><Icon name="refresh" />更新清單</button><Link to="/simulator" className="button button-secondary">前往模擬控制</Link></div>
    </div>
    <div className={`users-workspace${mode ? " has-editor" : ""}`}>
      <section className="users-directory" aria-label="使用者清單" aria-busy={loading}>
        <div className="section-heading"><div><h2>帳號清單</h2><p>選擇使用者，再編輯權限或重設密碼。</p></div><span className="counter-chip">{data?.totalElements ?? 0} 個帳號</span></div>
        {listError ? <ErrorNotice message={listError} onRetry={() => setRefresh((value) => value + 1)} /> : loading ? <LoadingState label="正在載入使用者…" /> : !data?.items.length ? <EmptyState title={query ? "沒有符合的使用者" : "尚無使用者"} detail={query ? "請調整搜尋條件，或清除搜尋內容後再搜尋。" : "按「新增使用者」建立帳號。"} /> : <div className="users-table-wrap"><table className="users-table"><thead><tr><th scope="col">帳號</th><th scope="col">角色</th><th scope="col">狀態</th><th scope="col">操作</th></tr></thead><tbody>{data.items.map((item) => <tr key={item.id} className={selected?.id === item.id ? "selected-row" : ""}>
          <td data-label="帳號"><strong className="user-account-name">{item.username}</strong>{item.id === user.id && <small className="user-self-label">目前登入</small>}<small className="user-updated">更新於 {timeLabel(item.updatedAt)}</small></td>
          <td data-label="角色">{roleNames[item.role]}</td>
          <td data-label="狀態"><span className={`status-tag ${item.enabled ? "user-enabled" : "user-disabled"}`}>{item.enabled ? "啟用中" : "已停用"}</span></td>
          <td data-label="操作"><div className="user-row-actions"><button className="button button-secondary" disabled={busy} aria-label={`編輯 ${item.username} 的權限`} onClick={() => openEditor("edit", item)}>編輯權限</button>{item.id !== user.id && <button className="button button-secondary" disabled={busy} aria-label={`重設 ${item.username} 的密碼`} onClick={() => openEditor("password", item)}>重設密碼</button>}</div></td>
        </tr>)}</tbody></table></div>}
        <div className="users-pagination"><span aria-live="polite">第 {data?.totalPages ? page + 1 : 0} / {data?.totalPages ?? 0} 頁</span><div><button className="button button-secondary" disabled={loading || busy || page === 0} onClick={() => setPage((value) => value - 1)}>上一頁</button><button className="button button-secondary" disabled={loading || busy || !data || page + 1 >= data.totalPages} onClick={() => setPage((value) => value + 1)}>下一頁</button></div></div>
      </section>
      {mode && <section className="user-editor" ref={editorRef} aria-labelledby="user-editor-heading">
        <div className="user-editor-heading"><h2 id="user-editor-heading" ref={headingRef} tabIndex={-1}>{mode === "create" ? "新增使用者" : mode === "password" ? "重設使用者密碼" : mode === "delete" ? "永久刪除帳號" : "編輯使用權限"}</h2><button className="text-button" disabled={busy} onClick={closeEditor}>關閉</button></div>
        {selected && <p className="user-editor-target">帳號 <strong>{selected.username}</strong></p>}
        {formError && <ErrorNotice message={formError} />}
        {conflict && <button className="button button-secondary" disabled={busy} onClick={() => void reloadSelected()}>載入此使用者最新設定</button>}
        <form onSubmit={(event) => void submit(event)}><fieldset disabled={busy || conflict}>
          {mode === "create" && <label className="field-label" htmlFor="new-user-username">帳號<input id="new-user-username" name="new-user-username" autoComplete="off" required maxLength={80} value={username} onChange={(event) => setUsername(event.target.value)} aria-describedby="username-help" /><small id="username-help">英數字開頭，可含句點、底線、連字號，最多 80 字元。建立後無法變更。</small></label>}
          {(mode === "create" || mode === "edit") && <>
            <label className="field-label">角色<select value={role} disabled={mode === "edit" && isSelf} onChange={(event) => setRole(event.target.value as UserRole)}>{roles.map((value) => <option key={value} value={value}>{roleNames[value]}</option>)}</select><small>操作員可報修與查詢；工程師可接手、維修及確認交付；管理者可管理帳號及系統。</small></label>
            {mode === "edit" && <label className="field-label">帳號狀態<select value={enabled ? "enabled" : "disabled"} disabled={isSelf} onChange={(event) => setEnabled(event.target.value === "enabled")}><option value="enabled">啟用</option><option value="disabled">停用</option></select><small>停用會中止原有登入，不會刪除維修紀錄。</small></label>}
            {isSelf && <p className="user-form-context">為保留管理入口，無法調整自己的角色或停用自己。更改本人密碼請使用右上角「更改密碼」。</p>}
          </>}
          {(mode === "create" || mode === "password") && <>
            {mode === "password" && <p className="user-form-context">確認後將立即替換 <strong>{selected?.username}</strong> 的密碼，並使該帳號的原有登入失效。請先確認對象。</p>}
            <label className="field-label" htmlFor="managed-user-password">{mode === "create" ? "登入密碼" : "新密碼"}<input id="managed-user-password" name="managed-user-password" type="password" autoComplete="new-password" required maxLength={8} value={password} onChange={(event) => setPassword(event.target.value)} aria-describedby="managed-password-help" /><small id="managed-password-help">1–4 個字元，不限字母、數字或符號。既有密碼不會顯示。</small></label>
            <label className="field-label" htmlFor="managed-user-password-confirmation">再次輸入密碼<input id="managed-user-password-confirmation" name="managed-user-password-confirmation" type="password" autoComplete="new-password" required maxLength={8} value={confirmation} onChange={(event) => setConfirmation(event.target.value)} /></label>
          </>}
          {mode === "delete" && <><p className="user-form-context">永久刪除後，帳號與登入資格無法復原；歷史維修、對話及稽核資料保留，且無法再以此帳號存取。</p><label className="field-label" htmlFor="delete-user-confirmation">請輸入帳號 {selected?.username} 確認刪除<input id="delete-user-confirmation" autoComplete="off" required maxLength={80} value={confirmation} onChange={(event) => setConfirmation(event.target.value)} /></label></>}
          <div className="user-editor-actions"><button className={`button ${mode === "password" || mode === "delete" ? "button-warning" : "button-primary"}`} disabled={busy || conflict || (mode === "edit" && isSelf)}>{busy ? "正在儲存…" : mode === "create" ? "建立使用者" : mode === "password" ? `確認重設 ${selected?.username} 的密碼` : mode === "delete" ? "永久刪除帳號" : "儲存帳號設定"}</button><button type="button" className="button button-secondary" disabled={busy} onClick={closeEditor}>取消</button></div>
        </fieldset></form>{mode === "edit" && !isSelf && <button type="button" className="button button-warning" disabled={busy} onClick={() => openEditor("delete", selected)}>永久刪除帳號</button>}
      </section>}
    </div>
  </main>;
}

function messageFor(cause: unknown) {
  if (cause instanceof ApiError) {
    if (cause.status === 409) return `${cause.message} 請確認帳號名稱，或載入最新設定後再試。`;
    if (cause.status === 404) return "找不到這個使用者，請更新清單後重新選擇。";
    if (cause.status === 403) return "無法完成此操作。請確認管理權限，並避免停用自己或調整自己的角色。";
    return cause.message;
  }
  return "無法連線至使用者管理服務，請確認網路後再試。";
}
