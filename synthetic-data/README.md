# SmartLine-Ops 合成工廠資料

此資料集描述一座虛構的組裝與檢測工廠，供 SmartLine-Ops 作品集與本機驗收使用。它不連接實體設備、不代表真實工廠量測或維修成效，也不是特定廠牌的維修手冊。設備型號、讀值、警報、歷史維修和技術文件均按已凍結規格確定性生成。

## 固定規格

- 2 條產線、6 台設備、6 個合成型號、30 個型號故障碼。
- seed `20261202`；時間錨點 `2026-12-02T00:00:00Z`；歷史範圍 90 天。
- 70 個維修事件、100 個已清除歷史警報、80 筆維修嘗試、30 筆回饋。
- 30 份原始文件：PDF 10、DOCX 8、XLSX 6、TXT 6；12 個模擬情境及獨立 30 題評估集。
- 文件與 seed 均留在原始檔路徑；評估答案和情境預定真相不進入 runtime seed、文件 chunks 或 RAG。

`specification/` 是生成器讀取的固定規格。`database/seed.json` 只包含可匯入的虛擬工廠及歷史資料。`evaluation/gold.json` 和 `scenarios/scenarios.json` 僅供隔離驗收。PDF 的繁中字型為 Google Fonts Noto Sans TC TrueType，依 SIL Open Font License 1.1 隨附於 `resources/fonts/OFL.txt`。

## 生成與驗證

需求：Java 21、Maven；Maven 依賴為 Apache PDFBox 3.0.8 與 Apache POI OOXML 5.5.1。

```powershell
.scripts\generate\generate.ps1
.scripts\validate\validate.ps1
```

生成器採固定 UUID、seed、時間、文件內容和輸出順序。若目標目錄沒有本生成器的 manifest，但已包含任何資料，生成器會停止且不覆寫；有 manifest 時，只更新先前由生成器管理的檔案，也不會刪除其他檔案。匯入 seed 應採唯一鍵冪等插入；不得以清空資料庫或覆蓋同 code 的人工資料來重跑。
