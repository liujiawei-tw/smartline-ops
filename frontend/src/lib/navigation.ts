import type { UserRole } from "../types";
import type { IconName } from "../components/Icon";

export type NavigationItem = { to: string; label: string; short: string; icon: IconName };
const overview: NavigationItem = { to: "/overview", label: "管理總覽", short: "總覽", icon: "monitor" };
const workbench: NavigationItem = { to: "/workspace", label: "工作台", short: "工作台", icon: "maintenance" };
const management: NavigationItem = { ...workbench, label: "維修管理", short: "維修" };
const equipment: NavigationItem = { to: "/monitoring", label: "產線設備", short: "設備", icon: "devices" };
const assistant: NavigationItem = { to: "/assistant", label: "AI 助手", short: "AI 助手", icon: "assistant" };
const records: NavigationItem = { to: "/maintenance", label: "維修紀錄", short: "紀錄", icon: "knowledge" };
const myRequests: NavigationItem = { to: "/maintenance?mine=1", label: "我的報修", short: "我的報修", icon: "maintenance" };
const knowledge: NavigationItem = { to: "/knowledge", label: "知識文件", short: "知識", icon: "knowledge" };
const simulator: NavigationItem = { to: "/simulator", label: "模擬控制", short: "模擬", icon: "simulator" };
const users: NavigationItem = { to: "/users", label: "使用者管理", short: "帳號", icon: "user" };

// 角色首頁與導覽使用同一份定義；後端仍是實際權限的唯一依據。
export const roleNavigation = {
  ADMIN: { home: "/overview", context: "營運管理", main: [overview, equipment, management, records, assistant], mobile: [overview, equipment, management, records], secondary: [knowledge, users, simulator], more: [assistant, knowledge, users, simulator] },
  ENGINEER: { home: "/workspace", context: "維修作業", main: [workbench, equipment, assistant, records], mobile: [workbench, equipment, assistant, records], secondary: [knowledge, simulator], more: [knowledge, simulator] },
  OPERATOR: { home: "/monitoring", context: "現場作業", main: [equipment, myRequests, assistant], mobile: [equipment, myRequests, assistant], secondary: [records, knowledge], more: [records, knowledge] },
} satisfies Record<UserRole, { home: string; context: string; main: NavigationItem[]; mobile: NavigationItem[]; secondary: NavigationItem[]; more: NavigationItem[] }>;
export const homeForRole = (role: UserRole) => roleNavigation[role].home;
