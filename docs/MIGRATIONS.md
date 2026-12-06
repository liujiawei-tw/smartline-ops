# SmartLine-Ops｜Flyway Migration 維護

[返回文件索引](README.md) · [本機操作](DEVELOPMENT.md)

## 維護原則

已執行的版本化 migration 不得原地修改；後續 schema 變更新增版本。不得關閉 Flyway validate、無條件 repair、改寫歷史 checksum，或刪除資料來通過啟動。原始 SQL 遺失時從原始 Git／建置產物還原，不猜測 SQL 或添加無意義字串配合 checksum。

## 唯讀核對

從專案根目錄執行：

```powershell
python scripts/restore-migration-history.py --verify-only
```

此命令核對已知 V1–V13 檔名與 checksum；通過僅表示這段原文歷史符合，不代表後續 migration 或應用啟動已驗證。CI 保留 migration-history gate，詳見 [實作狀態](IMPLEMENTATION_STATUS.md)。

## 2026-12-05 歷史修復紀錄

以下由原 README 整理，描述當時故障與還原方式，並非一般更新步驟或新的提交／推送授權。依當時紀錄，V1–V13 原始歷史已恢復，對應 CI migration-history 已通過；此為指定版本的歷史結果。

本機已執行 V11 equipment_maintenance_requests、V12 chat_message_requests、V13 pending_equipment_reports；遠端錯將最後一項編為 V11 並缺少原始 V11/V12。這不是相同 migration 內容被修改，**禁止執行 Flyway repair 或改寫歷史 checksum**。上一版 repair-v11-checksum 已撤除。

歷史修復模式（非一般更新命令）從本機 Git 歷史、既有 stash、Maven 建置產物和本專案 backend 容器／映像尋找原文；只有 V1–V13 檔名與 checksum 全數符合時才還原。找不到原文則停止，不重建或猜測 SQL，不修改 DB。保留舊映像與 JAR 供核對；腳本的 `--publish` 涉及提交／推送，正常更新不需執行，亦不由本文件授權。

確認歷史一致後，本機可重新建置並查看後端啟動紀錄：

```powershell
docker compose up -d --build backend
docker compose restart web
docker compose logs --tail=100 backend
```

CI 在原文尚未找回前會阻止映像發布，恢復後才可通過 migration-history gate。對於已經執行遠端錯誤 V11 的其他環境，不得套用本機流程後直接啟動，須先各自核對其 Flyway 歷史。


## 後續操作

checksum 不一致時先核對該環境實際歷史、備份及原始檔；不同環境不可直接套用同一修復。核對後的本機重建依 [開發與本機操作](DEVELOPMENT.md)，正式環境需另依 [部署規範](DEPLOYMENT.md)及使用者當次授權處理。
