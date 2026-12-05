-- 保留正式紀錄原確認者；另以事件歷程記錄有權限的續作操作者。
ALTER TABLE maintenance_activity DROP CONSTRAINT maintenance_activity_kind_check;
ALTER TABLE maintenance_activity ADD CONSTRAINT maintenance_activity_kind_check
    CHECK (kind IN ('NOTE','CHECK_RESULT','AI_DIAGNOSIS','STATE_CHANGE','ALARM_LINK','RECORD_CONFIRMED',
                    'REPORT_REQUESTED','DELIVERY_VERIFIED','CONTROL_ACTION','SUBMISSION_RECOVERED'));
