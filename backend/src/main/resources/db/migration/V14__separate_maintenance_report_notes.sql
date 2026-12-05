-- 新紀錄正文及補充獨立儲存；NULL 表示歷史合併格式，不猜測或改寫歷史內容。
ALTER TABLE maintenance_records ADD COLUMN report_notes text;
