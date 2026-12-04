# 原型測試紀錄｜2026-12-03

> **歷史文件，非現行 UI/UX 實作指令。** 2026-12-05 起，介面、導覽、工作累積及成果互動以 [Fluid Workspace 現行規格](UI_UX_SPEC.md) 與上層 EXECUTION_CONTRACT.md 最新增量為準。保留原文以追溯歷史決策與測試，原型結果不能作為新版驗收；未被取代的業務安全規則仍有效。

環境：容器 Chromium + Playwright，使用 `set_content` 載入同一 HTML。容器瀏覽器 policy 阻擋 file:// 與 localhost navigation，因此未宣稱已直接以 file:// 讀檔或驗證跨刷新 localStorage。Windows Chrome/Edge 使用者下載後可自行開啟；瀏覽器 localStorage 若不可用，重開後示範狀態可能重置。以下只是前端原型操作測試，不是正式 app、真實設備、音訊、資料庫或跨裝置測試。

| 測試 | 實際結果 |
|---|---|
| 360×800、390×844、768×1024、1024×768、1440×900：進入工作台、點選排查、模擬錄音/轉寫、加入工作紀錄、斷線暫存、重連、填報告、部分完成、歷史紀錄 | PASS（5/5；workspace 與 records 無水平溢位、無 JS pageerror） |
| 390×844：從待處理 VS-001 建立任務、返回 CV-001、告警詳細、確認已排除、告警衝突 guard、獨立模擬恢復後人工結案、獨立 AI 固定示意對話 | PASS；無 JS pageerror |
| Android Chrome / iPhone Safari 實機、真實 Gemini/MCP/Audio、DB 同步/重送、正式 API / Docker / VPS | NOT_RUN（不屬原型） |

截圖由同一份 HTML 實際渲染產生。全頁截圖會保留固定底部導航在當時 viewport 的位置，故另外提供 viewport 截圖供參考。原型資料僅瀏覽器端固定展示資料，不宣稱產品實際績效。
