import type { ReactNode } from "react";

export type IconName = "monitor" | "assistant" | "maintenance" | "knowledge" | "simulator" | "conveyor" | "robot" | "vision" | "devices" | "trend" | "alert" | "offline" | "external" | "refresh" | "plus" | "user" | "microphone" | "stop" | "chevron" | "close";

const shapes: Record<IconName, ReactNode> = {
  monitor: <><rect x="3" y="4" width="18" height="13" rx="2" /><path d="M8 21h8M12 17v4M7 13l3-3 2 2 4-4" /></>,
  assistant: <><path d="m12 3 1.3 5.7L19 10l-5.7 1.3L12 17l-1.3-5.7L5 10l5.7-1.3L12 3Z" /><path d="m19 15 .7 2.3L22 18l-2.3.7L19 21l-.7-2.3L16 18l2.3-.7L19 15Z" /></>,
  maintenance: <><rect x="5" y="4" width="14" height="17" rx="2" /><path d="M9 4.5V3h6v1.5M9 10h6M9 14h6M9 18h3" /></>,
  knowledge: <><path d="M4 5.5A2.5 2.5 0 0 1 6.5 3H20v17H6.5A2.5 2.5 0 0 1 4 17.5v-12Z" /><path d="M4 17.5A2.5 2.5 0 0 1 6.5 15H20M8 7h8M8 10h8" /></>,
  simulator: <><path d="M4 7h9M17 7h3M4 17h3M11 17h9M4 12h16" /><circle cx="15" cy="7" r="2" /><circle cx="9" cy="17" r="2" /></>,
  conveyor: <><rect x="3" y="7" width="18" height="9" rx="2" /><path d="M6 16v2M18 16v2M6 11h2M11 11h2M16 11h2" /></>,
  robot: <><path d="m6 19 4-4 2-5 4-2 2 2-2 4-5 2-4 4H6Z" /><circle cx="16" cy="7" r="2" /><path d="m12 10-2-3-3 1-1 4 3 1M7 19l-2 2" /></>,
  vision: <><path d="M3 12s3.2-6 9-6 9 6 9 6-3.2 6-9 6-9-6-9-6Z" /><circle cx="12" cy="12" r="2.5" /></>,
  devices: <><rect x="3" y="5" width="8" height="7" rx="1.5" /><rect x="13" y="5" width="8" height="7" rx="1.5" /><rect x="3" y="14" width="8" height="5" rx="1.5" /><rect x="13" y="14" width="8" height="5" rx="1.5" /></>,
  trend: <><path d="M4 19V5M4 19h17" /><path d="m7 15 4-4 3 2 5-6" /></>,
  alert: <><path d="M12 4 21 20H3L12 4Z" /><path d="M12 10v4M12 17h.01" /></>,
  offline: <><path d="M5 9a11 11 0 0 1 14 0M8 12a6.5 6.5 0 0 1 8 0M11 15a2.2 2.2 0 0 1 2 0" /><path d="m4 4 16 16" /></>,
  external: <><path d="M13 5h6v6M19 5l-9 9" /><path d="M18 13v5a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5" /></>,
  refresh: <><path d="M20 11a8 8 0 0 0-14.9-3L4 10" /><path d="M4 5v5h5M4 13a8 8 0 0 0 14.9 3L20 14" /><path d="M20 19v-5h-5" /></>,
  plus: <><path d="M12 5v14M5 12h14" /></>,
  user: <><circle cx="12" cy="8" r="3.3" /><path d="M5 20a7 7 0 0 1 14 0" /></>,
  microphone: <><rect x="9" y="3" width="6" height="12" rx="3" /><path d="M5 11a7 7 0 0 0 14 0M12 18v3M9 21h6" /></>,
  stop: <><rect x="6" y="6" width="12" height="12" rx="2" /></>,
  chevron: <path d="m9 18 6-6-6-6" />,
  close: <path d="m18 6-12 12M6 6l12 12" />,
};

export function Icon({ name, size = 17, className }: { name: IconName; size?: number; className?: string }) {
  return <svg aria-hidden="true" className={className} width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round">{shapes[name]}</svg>;
}
