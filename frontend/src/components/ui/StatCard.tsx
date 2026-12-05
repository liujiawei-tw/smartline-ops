import { Link } from "react-router";
import { Icon, type IconName } from "../Icon";

type Props = { label: string; value: string | number; detail?: string; icon: IconName; accent?: "blue" | "green" | "red" | "amber"; to?: string; onClick?: () => void; selected?: boolean };
// 統一摘要數值與點擊區；只有存在有效目的地時才提供互動。
export function StatCard({ label, value, detail, icon, accent = "blue", to, onClick, selected }: Props) {
  const body = <><span className={`summary-icon accent-${accent}`}><Icon name={icon} size={20} /></span><div className="stat-content"><span className="summary-label">{label}</span><strong>{value}</strong>{detail && <small>{detail}</small>}</div>{(to || onClick) && <Icon name="chevron" className="stat-chevron" />}</>;
  const className = `summary-card stat-card stat-${accent}${selected ? " stat-selected" : ""}`;
  return to ? <Link className={className} to={to}>{body}</Link> : onClick ? <button type="button" className={className} onClick={onClick} aria-pressed={selected}>{body}</button> : <article className={className}>{body}</article>;
}
