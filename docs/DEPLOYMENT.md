# SmartLine-Ops｜部署計畫（尚未執行）

正式目標：既有 Hetzner CX33 159.69.186.207；/opt/smartline-ops；目標 HTTPS https://159.69.186.207/（尚未驗證，非目前可用網址）。使用者已授權條件式部署；依使用者要求，須先完成本機整合並由使用者親自操作後回覆確認，才可連線或變更正式主機。此文件為操作基準，詳規以 EXECUTION_CONTRACT §6 與 PROJECT_HANDOFF §17 為準。

## 正式部署前使用者驗收門檻

完成程式實作、本機 Docker 整合及必要測試後，先提供本機可操作版本，由使用者親自走過核心流程。只有使用者回覆確認無問題後，才開始連線或變更正式主機；驗收前不得部署、切換正式流量或開放正式登入。

## 前置檢查
1. 在指定 Windows 工作根目錄，git status、remote、branch、commit；docker version、docker compose version；使用本機隔離 DB 與本機 .env（Git ignore）。
2. 實作後執行 docker compose config（不公開渲染的秘密）、build、up -d、ps、health、必要 smoke、E01–E20 與資料驗證。
3. 確認正式 SSH profile/host key、sudo 權限、uname -m、/etc/os-release、free -m、df -h、docker ps、ss -lntp；保護現有服務。不得猜帳密、停其他容器或改 firewall 造成既有 SSH 斷線。
4. CI 以 commit full SHA 建 image、測試並發布 private GHCR；未授權 registry 時用本機 build + docker save/load 安全傳輸。核對部署 image tag/digest。VPS 不 build。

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
- 安全渠道提供首次管理者帳密；不得寫入 README/MD/log/Git。Gemini key、DB password、internal secrets 僅本機/正式 secret 注入。

## 驗收、備份及回滾
- 驗證公開 TLS、各 role、HMI（或固定安全 fallback）、SSE、多告警、Gemini/MCP/RAG、確認維修、語音及文件版本，實際瀏覽器驗證。
- 以 docker stats/free/vmstat/df 檢查資源；5人併發、15分鐘採樣、24h 持續運行按契約，未執行標 NOT_RUN；實機測試同理。
- 每日 pg_dump + 原始文件 + FUXA 配置/flow，使用一致快照策略及 SHA256 manifest；7份輪替。至少一次還原至隔離 DB/目錄，不覆蓋正式。腳本錯誤即非零退出、寫必要紀錄、不印密碼；備份不進 Git。
- 回滾先保存現況，使用前一個已驗證 digest/設定；migration 不相容須從合適備份恢復，禁止無條件降版/刪庫；重大資料恢復須使用者授權。
- 實際部署後記錄 URL、commit、image digest、配置（不含 secret）、操作命令、真實測試與阻塞，不將本文件當成部署成功證據。
