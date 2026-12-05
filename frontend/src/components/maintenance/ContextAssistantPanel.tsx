import { useEffect, useRef, useState, type ReactNode } from "react";
import { Icon } from "../Icon";

// 窄畫面使用全高情境面板；桌面是工作區中的第三欄。收合時保留聊天實例。
export function ContextAssistantPanel({ open, onClose, equipmentCode, children }: { open: boolean; onClose: () => void; equipmentCode: string; children: ReactNode }) {
  const panel = useRef<HTMLElement>(null);
  const close = useRef<HTMLButtonElement>(null);
  const [modal, setModal] = useState(() => window.matchMedia("(max-width: 1279px)").matches);
  const onCloseRef = useRef(onClose);
  onCloseRef.current = onClose;
  useEffect(() => {
    const media = window.matchMedia("(max-width: 1279px)");
    const update = () => setModal(media.matches);
    media.addEventListener("change", update);
    return () => media.removeEventListener("change", update);
  }, []);
  useEffect(() => {
    if (!open) return;
    const previous = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    const frame = window.requestAnimationFrame(() => close.current?.focus({ preventScroll: true }));
    const keydown = (event: KeyboardEvent) => {
      if (event.key === "Escape" && (modal || panel.current?.contains(document.activeElement))) { event.preventDefault(); onCloseRef.current(); }
      if (!modal || event.key !== "Tab" || !panel.current) return;
      const targets = [...panel.current.querySelectorAll<HTMLElement>("button:not(:disabled), a[href], input:not(:disabled), select:not(:disabled), textarea:not(:disabled), [tabindex='0'], summary")].filter(element => element.getClientRects().length > 0);
      const first = targets[0], last = targets[targets.length - 1];
      if (!first || !last) return;
      if (event.shiftKey && (document.activeElement === first || !panel.current.contains(document.activeElement))) { event.preventDefault(); last.focus(); }
      else if (!event.shiftKey && (document.activeElement === last || !panel.current.contains(document.activeElement))) { event.preventDefault(); first.focus(); }
    };
    document.addEventListener("keydown", keydown);
    const originalOverflow = document.body.style.overflow;
    const others = modal && panel.current ? [...document.querySelectorAll<HTMLElement>(".app-frame .sidebar, .app-frame .topbar, .app-frame .simulation-notice, .workflow-workspace > :not(.task-workspace-grid), .task-workspace-grid > :not(.task-ai-panel), .mobile-nav, .mobile-more-menu")].filter(element => !element.inert) : [];
    if (modal) { document.body.style.overflow = "hidden"; others.forEach(element => { element.inert = true; }); }
    return () => {
      window.cancelAnimationFrame(frame); document.removeEventListener("keydown", keydown);
      if (modal) { document.body.style.overflow = originalOverflow; others.forEach(element => { element.inert = false; }); }
      if (previous?.isConnected) previous.focus({ preventScroll: true });
    };
  }, [open, modal]);
  return <aside className="task-ai-panel" ref={panel} hidden={!open} role={modal ? "dialog" : "complementary"} aria-modal={modal && open ? true : undefined} aria-label="本次維修 AI 助手"><div className="context-assistant-toolbar"><div><strong>案件 AI 助手</strong><small>{equipmentCode} · 當前維修</small></div><button ref={close} type="button" className="icon-button" aria-label="收合 AI 助手" onClick={onClose}><Icon name="close" size={21}/></button></div>{children}</aside>;
}
