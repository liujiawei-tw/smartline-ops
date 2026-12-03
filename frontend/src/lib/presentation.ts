import type { AlarmLevel, OperatingState, UserRole } from "../types";

export function timeLabel(value?: string | null): string {
  if (!value) return "—";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "—";
  return new Intl.DateTimeFormat("zh-TW", {
    timeZone: "Asia/Taipei",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
    hour12: false,
  }).format(date);
}

export function stateLabel(value: OperatingState): string {
  return ({ RUNNING: "運轉中", IDLE: "待機", STOPPED: "已停止", MAINTENANCE: "維護中", OFFLINE: "離線" })[value];
}

export function alarmLabel(value: AlarmLevel): string {
  return ({ NONE: "正常", WARNING: "警告", FAULT: "故障" })[value];
}

export function roleLabel(value: UserRole): string {
  return ({ OPERATOR: "產線操作員", ENGINEER: "維修工程師", ADMIN: "管理者" })[value];
}

export function metricLabel(value: string): string {
  const known: Record<string, string> = {
    motorTempC: "馬達溫度",
    motorCurrentA: "馬達電流",
    speedMps: "輸送速度",
    servoLoadPct: "伺服負載",
    cycleTimeS: "動作週期",
    positionDeviationMm: "定位偏差",
    cameraConnected: "相機連線",
    inspectionCount: "檢測累計",
    imageQualityPct: "影像品質",
    driveTempC: "驅動器溫度",
  };
  return known[value] || value.replace(/([a-z])([A-Z])/g, "$1 $2");
}

export function metricUnit(value: string): string {
  if (value.endsWith("TempC")) return "°C";
  if (value.endsWith("CurrentA")) return "A";
  if (value.endsWith("Mps")) return "m/s";
  if (value.endsWith("Pct")) return "%";
  if (value.endsWith("TimeS")) return "秒";
  if (value.endsWith("DeviationMm")) return "mm";
  return "";
}
