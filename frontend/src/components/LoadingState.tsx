export function LoadingState({ label = "正在載入資料…" }: { label?: string }) {
  return <div className="loading-state" role="status"><span className="spinner" aria-hidden="true" />{label}</div>;
}

export function ErrorNotice({ message, onRetry }: { message: string; onRetry?: () => void }) {
  return <div className="error-notice" role="alert"><span>{message}</span>{onRetry && <button type="button" className="button button-secondary" onClick={onRetry}>重試</button>}</div>;
}

export function EmptyState({ title, detail }: { title: string; detail?: string }) {
  return <div className="empty-state"><span className="empty-icon" aria-hidden="true"><svg viewBox="0 0 40 40" width="36" height="36"><rect x="8" y="10" width="24" height="20" rx="4" fill="none" stroke="currentColor" strokeWidth="1.5"/><path d="M14 20h12" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round"/></svg></span><h3>{title}</h3>{detail && <p>{detail}</p>}</div>;
}

export function PageHeading({ eyebrow, title, detail, action }: { eyebrow?: string; title: string; detail?: string; action?: ReactNode }) {
  return <div className="page-heading"><div>{eyebrow && <div className="eyebrow">{eyebrow}</div>}<h1>{title}</h1>{detail && <p>{detail}</p>}</div>{action && <div className="page-heading-action">{action}</div>}</div>;
}
import type { ReactNode } from "react";
