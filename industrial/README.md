# Industrial runtime：FUXA 與內建 Node-RED

本目錄保存 FUXA 1.3.6 原生專案、Tag mapping、內建 Node-RED flow、安全啟動器與固定官方 image 的衍生 Dockerfile。沒有獨立 Node-RED 服務，也沒有真實 PLC 連線。

## 唯一資料來源

`fuxa/generate.mjs` 讀取 `synthetic-data/specification/` 的產線、型號、故障碼與情境規格，產生：

- `fuxa/project.json`：FUXA 原生 SVG HMI、FUXA Server Tags。
- `fuxa/tag-mapping.json`：設備/指標/警報至 FUXA Tag ID 的可重現對照。
- `fuxa/flows.json`：內建 Node-RED 模擬、控制與 snapshot 流程。

重新產生並檢查：

```powershell
node industrial/fuxa/generate.mjs
node industrial/fuxa/validate.mjs
```

## 啟動與密鑰

從 repo 根目錄建置本專案 image；Dockerfile 以固定的 `frangoteam/fuxa:1.3.6@sha256:c7dcc01167ff43a141334a97ec46191653d9b1b74472703280ae7e05514e33ff` 為 base，只加入 `fuxa/` 匯出檔及啟動器。

環境變數由根目錄 `.env` 提供，不要寫入任何匯出檔或 flow：

- `FUXA_ADMIN_PASSWORD`：首次建立 FUXA 管理者帳號時必填，至少 20 字元；FUXA 之後允許使用者從管理介面更改密碼，環境變數不會蓋回既有帳號。
- `FUXA_SECRET_CODE`：FUXA JWT 簽章密鑰，至少 48 字元。啟動器將它寫入私有 runtime `_appdata/mysettings.json`，作為 FUXA 1.3.6 的設定來源；不要放進 project/flow export。
- `INDUSTRIAL_SHARED_SECRET`：backend 與內建 Node-RED 間的服務密鑰，至少 48 字元。只從 Node-RED `env.get()` 讀取，不存入 flow JSON。
- `INDUSTRIAL_BACKEND_URL`：選填；預設 `http://backend:8080`，只用於容器內部呼叫。

首次啟動前，啟動器以 image 內建 `sqlite3` 與 `bcryptjs` 原子建立 `_appdata/users.fuxap.db`，只儲存 bcrypt hash 與 FUXA 的 `users`/`roles` schema。FUXA 1.3.6 會依「使用者資料庫檔案已存在」跳過其硬編預設管理者流程。既有使用者 DB、專案、flow 與其他資料一律保留；啟動器不替換既有帳號或覆蓋舊 flow。設定為 `secureEnabled: true`、`secureOnlyEditor: false`、`nodeRedEnabled: true`、`nodeRedAuthMode: "secure"`、`nodeRedUnsafeModules: false`，並關閉 Swagger。FUXA v1.3.6 的 viewer GET `/api/project` 仍會回傳權限過濾後的 HMI 資料，所以服務只能留在內部網路；生產不得發布 FUXA port 或 Nginx route。

首次空白 FUXA 專案會透過管理者登入 API 匯入 `project.json`；只在專案內容為空時執行。若已有專案，會保留原樣。Node-RED flow 只在 `_appdata/node-red/flows.json` 不存在時複製，後續修改以持久化檔案為準。

FUXA 1.3.6 內建 `set-tag` 節點的名稱解析會呼叫 `getTagId()`，但該函式只搜尋外接 `devices`，不會搜尋根層 `FuxaServer` Tags。模擬 flow 因此使用同一個官方 Node-RED `functionGlobalContext.fuxa.setTag(tagId, value)` 介面，Tag ID 固定取自上述產生器 mapping；真實容器 smoke 已確認 FUXA 原生 Tag 值跟隨模擬快照更新。

## 持久化路徑

官方 image 的工作目錄為 `/usr/src/app/FUXA/server`：

| 用途 | 容器路徑 |
|---|---|
| FUXA 使用者設定、帳號 DB、Node-RED flow/state | `/usr/src/app/FUXA/server/_appdata` |
| FUXA project DB | `/usr/src/app/FUXA/server/_db` |
| FUXA logs | `/usr/src/app/FUXA/server/_logs` |
| HMI images | `/usr/src/app/FUXA/_images` |
| Node-RED flows | `/usr/src/app/FUXA/server/_appdata/node-red/flows.json` |
| 模擬警報、run、計數器恢復狀態 | `/usr/src/app/FUXA/server/_appdata/industrial-state.json` |

Compose 必須持久掛載前四個路徑。內嵌 Node-RED 的 flow/userDir 位於 `_appdata/node-red`，因此包含在 `_appdata` 持久掛載中。不得用 `down -v`、prune 或覆寫既有資料目錄。

## 網路與 API 邊界

生產 Compose 不得為 `industrial` 設定 `ports`，Nginx 不得反代 FUXA `/api`、`/nodered/` 或 `/dashboard/`。FUXA 1.3.6 的 Node-RED middleware 會讓 `/dashboard` 下的 HTTP nodes 略過登入檢查；因此 Node-RED 所在容器網路必須維持內部，模擬控制節點仍會核對 `X-Industrial-Secret`，沒有密鑰時回 401。FUXA editor、管理 API 與 Node-RED editor 只供授權人員的本機 loopback/SSH tunnel 使用。

Node-RED 僅呼叫以下 backend 內部 API，不直寫 DB：

- `POST /api/internal/industrial/runs`，body `{runId,startedAt}`。
- `POST /api/internal/industrial/snapshots`，每 3 秒完整同步所有有心跳設備；body 包含 UUID `eventId`/`runId`、run 內單調 `sequence` 與 UTC `observedAt`。
- FUXA 內建 Node-RED HTTP-in 私有路徑 `POST /dashboard/industrial/commands`，只接受 backend 代理的 `START`、`PAUSE`、`RAISE_ALARM`、`CLEAR_ALARM`、`SCENARIO`、`RESTORE`、`RESET`。

以上 backend 請求均使用容器環境中的 `X-Industrial-Secret`。S01–S12 由 `simulation-scenarios.json` 定義；警報解除不會刪除歷史。S12 只停止 CV-002 心跳，超過 15 秒後從 snapshot 省略它並保留既有警報；其他五台持續上報。每次 container restart 建立新 run，先恢復持久化中的 active occurrence，再註冊 run 並傳送完整 snapshot。

## 本機人工操作

若需要操作原生 HMI/editor，使用 `industrial/compose.hmi-local.yaml` 作為本機專用 override，讓 FUXA 只綁 `127.0.0.1:1881`；生產環境不可套用此檔。首次管理者帳號名稱為 `admin`，密碼讀 `.env` 的 `FUXA_ADMIN_PASSWORD`。

## 官方來源與版本行為依據

- [FUXA v1.3.6 `usrstorage.js`](https://github.com/frangoteam/FUXA/blob/v1.3.6/server/runtime/users/usrstorage.js)：使用者 DB schema 與首次建立時的預設帳號行為。
- [FUXA v1.3.6 users manager](https://github.com/frangoteam/FUXA/blob/v1.3.6/server/runtime/users/index.js)：DB 檔案不存在才呼叫預設管理者建立流程。
- [FUXA v1.3.6 Node-RED integration](https://github.com/frangoteam/FUXA/blob/v1.3.6/server/integrations/node-red/index.js)：`_appdata/node-red` userDir、`flows.json`、`/nodered/`、`/dashboard` 與 secure middleware。
- [FUXA v1.3.6 `set-tag.js`](https://github.com/frangoteam/FUXA/blob/v1.3.6/server/integrations/node-red/node-red-contrib-fuxa/nodes/fuxa-set-tag.js)：Tag ID/名稱解析與 `msg.topic` fallback 寫入行為。
- [FUXA v1.3.6 Dockerfile](https://github.com/frangoteam/FUXA/blob/v1.3.6/Dockerfile)：官方 image 工作目錄與啟動方式。

FUXA 原始專案採 MIT；FUXA 內建 Node-RED 採 Apache-2.0。原始檔與授權保留於官方上游；本專案不複製第三方程式碼到 export。
