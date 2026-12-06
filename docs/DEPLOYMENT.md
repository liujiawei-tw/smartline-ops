# SmartLine-Ops｜部署與維運

[返回專案介紹](../README.md) · [文件索引](README.md) · [實作狀態](IMPLEMENTATION_STATUS.md)

## 已保存的環境紀錄（2026-12-05）

依 [實作狀態](IMPLEMENTATION_STATUS.md)的「登入品牌 favicon 與 CX33 更新」紀錄，線上入口為 [https://159.69.186.207:9443/](https://159.69.186.207:9443/)，Web 映像為 `5b07d0a25a50d1e6164fffe4709bfeb3080ec917`，Backend／Industrial 保持 `cfe917a`。該次核對包含首頁、favicon、CSRF API 與 Nginx 設定，不代表完整角色流程、Gemini、語音或 E2E 通過。本次文件整理未重新連線主機，亦未核對憑證續期及備份排程。

下方保留的是較早部署計畫與範本，其 80／443 設計及「尚未部署」敘述屬當時基準，不代表目前 9443 環境；不得直接以範本覆寫既有主機設定。後續變更仍需使用者當次明確授權。

## 原部署計畫與操作基準

> 2026-12-05 Fluid Workspace 整合基準 `b39d9c5`，由 `feature/maintenance-workflow-refinement` 整合至 `main`（使用者明確授權）。[CI 47500158028](https://github.com/liujiawei-tw/smartline-ops/actions/runs/47500158028)：migration-history PASS；verify FAIL（100 項後端測試，1 failure、1 error）；browser-acceptance FAIL（已記錄 262 筆 PASS 檢查，正式紀錄確認等待回應逾時）；publish-images SKIPPED。第五階段尚未完整通過，正式部署未執行。 舊正式部署 gate 仍有效。CI 產出 image 不代表已部署；本輪 API 調整需要以同一已驗收 commit 的 Web/Backend 映像配套更新，禁止混用新舊寫入契約。

正式目標：既有 Hetzner CX33 159.69.186.207；/opt/smartline-ops；目標 HTTPS https://159.69.186.207/（尚未驗證，非目前可用網址）。使用者已授權條件式部署；依使用者要求，須先完成本機整合並由使用者親自操作後回覆確認，才可連線或變更正式主機。此文件為操作基準，詳規以 EXECUTION_CONTRACT §6 與 PROJECT_HANDOFF §17 為準。

## 正式部署前使用者驗收門檻

完成程式實作、本機 Docker 整合及必要測試後，先提供本機可操作版本，由使用者親自走過核心流程。只有使用者回覆確認無問題後，才開始連線或變更正式主機；驗收前不得部署、切換正式流量或開放正式登入。

## 前置檢查
1. 在指定 Windows 工作根目錄，git status、remote、branch、commit；docker version、docker compose version；使用本機隔離 DB 與本機 .env（Git ignore）。
2. 實作後執行 docker compose config（不公開渲染的秘密）、build、up -d、ps、health、必要 smoke、E01–E20 與資料驗證。
3. 確認正式 SSH profile/host key、sudo 權限、uname -m、/etc/os-release、free -m、df -h、docker ps、ss -lntp；保護現有服務。不得猜帳密、停其他容器或改 firewall 造成既有 SSH 斷線。
4. CI 以 commit full SHA 建 image、測試並發布 private GHCR；未授權 registry 時用本機 build + docker save/load 安全傳輸。核對部署 image tag/digest。VPS 不 build。

## 已備妥的正式端工件（尚未執行）

- `.github/workflows/ci.yml`：PR 與 feature branch push 會執行 Maven、前端 build、正文一致性 Node test、audit、合成資料驗證及 Node.js 語法檢查。只有通過 verify 的 feature branch push job 擁有 `packages: write`，會以完整 commit SHA 發布 Backend、Industrial、Web 三個 private GHCR images，並在 Actions summary 列出 digest；不會自動部署。`main` 不會發布 image。
- `compose.prod.yaml` 使用 `.env` 中 CI 回報的完整 digest、固定 PostgreSQL digest、正式 secrets 及 `/opt/smartline-ops/config/seed/seed.json`、`config/seed-documents` 唯讀 seed mounts。首次發版須把這兩項 seed 從同一驗收 commit 的本機 checkout 複製到主機；VPS 不建置 image。
- `.env.prod.example` 只列環境變數名稱，不含可用憑證。安全複製為正式 `.env`，填入已驗證的完整 image digest 與主機端 secrets，並將檔案權限設為 `600`。真正的 `.env`、`.env.prod` 仍由 Git 忽略。
- HTTP bootstrap 使用 `compose.prod.yaml` 加 `compose.prod.bootstrap.yaml`；overlay 只保留 80/tcp 的 ACME challenge，其他 HTTP 路徑回 404。先執行 `docker compose -f compose.prod.yaml -f compose.prod.bootstrap.yaml config -q`，再依下方 Certbot 步驟 staging 驗證、正式簽發。正式憑證安裝完成後，改用單獨 `compose.prod.yaml` 啟用 HTTPS；正式 Nginx 設定僅由 `/api/` 轉送至 backend，沒有公開 actuator、FUXA、Node-RED、MCP 或資料庫路徑。
- `deployment/backup.sh` 會先確認 backend/industrial 原本在 running，再暫停這兩個可寫入服務，取得 DB dump、7 張關鍵表筆數及 knowledge/FUXA 檔案的一致快照與 SHA256 清單；完成後自動啟動服務，並只輪替含有專案來源標記且超過保留數的備份。執行期間 API、SSE 與模擬會短暫中斷，請安排維護時段。`deployment/restore-verify.sh` 僅將資料還原到 `--network none`、沒有 published port 的暫存 PostgreSQL 容器，核對表筆數並在結束時清除自己建立的暫存容器/檔案。

已在 `aac6b4a` 執行 GitHub Actions：verify 與 private GHCR 三映像發布均 PASS；workflow digest 在該 Actions run summary。`546f278` 首次驗證曾因 Windows checkout 換行轉換造成 hash 失敗，現由 `.gitattributes` 修正並通過重跑。VPS Compose、Certbot、備份或還原腳本尚未實際執行；設定檔可解析或 image 已發布都不代表正式部署已成功。

## 正式檔案與啟動
```text
/opt/smartline-ops/
  compose.prod.yaml
  .env                  # chmod 600；不得提交
  config/
  data/postgres/
  data/knowledge/
  data/fuxa/
  backups/
  acme/
```
- compose project smartline-ops，web/backend/db/industrial 四服務。只有 web 80/443，其他僅 Docker internal network；SSH 依既有授權。FUXA editor / Node-RED / MCP / DB 不暴露。
- 確認 data bind mount 權限，容器非 root where supported，restart unless-stopped，mem_limit、healthcheck、log rotate。若主機 80/443 已占用，只在安全且已授權的前提整合既有代理，否則報 blocker。
- Bootstrap Nginx HTTP 只開 ACME challenge，Certbot >=5.4，依官方文件使用 --preferred-profile shortlived --webroot --webroot-path /opt/smartline-ops/acme --ip-address 159.69.186.207 先 staging 再 production。正確掛載 /etc/letsencrypt/live 與 archive，部署 hook nginx -t + reload；證書6日、renew timer 與 dry-run 必測。無 TLS 不開公開登入/語音，不能以自簽憑證冒充正式。
- 先備份已存在的 DB 與文件，執行 docker compose -f compose.prod.yaml pull（或 load 已驗證 image），docker compose -f compose.prod.yaml up -d；migration 正常且 health ready 後，以明確初始化 script 匯入 seed，重跑不可覆寫使用者資料。
- 平台密碼不放 ENV；新空資料庫在 migration 後由受控主機命令建立第一位管理員（`scripts/create-initial-admin.ps1 -ComposeFile compose.prod.yaml`，或同一容器的 `InitialAdminCli` 標準輸入介面）。已有帳號時拒絕首次初始化；後續透過 `/users` 管理。安全渠道提供帳密，不得寫入 README/MD/log/Git。Gemini key、DB password、internal secrets 仍使用 secret 注入。

## 驗收、備份及回滾
- 驗證公開 TLS、各 role、HMI（或固定安全 fallback）、SSE、多警報、Gemini/MCP/RAG、確認維修、語音及文件版本，實際瀏覽器驗證。
- 以 docker stats/free/vmstat/df 檢查資源；5人併發、15分鐘採樣、24h 持續運行按契約，未執行標 NOT_RUN；實機測試同理。
- 每日 pg_dump + 原始文件 + FUXA 配置/flow，使用一致快照策略及 SHA256 manifest；7份輪替。至少一次還原至隔離 DB/目錄，不覆蓋正式。腳本錯誤即非零退出、寫必要紀錄、不印密碼；備份不進 Git。
- 回滾先保存現況，使用前一個已驗證 digest/設定；migration 不相容須從合適備份恢復，禁止無條件降版/刪庫；重大資料恢復須使用者授權。
- 實際部署後記錄 URL、commit、image digest、配置（不含 secret）、操作命令、真實測試與阻塞，不將本文件當成部署成功證據。

本輪僅獲授權整合 GitHub main，並非正式部署授權；最新驗收未通過，禁止把本輪 commit 視為已發布／可正式部署映像。保留既有部署前 gate。
