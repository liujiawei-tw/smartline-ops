package com.smartlineops.maintenance;

import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class WorkspaceControlController {

    private final MaintenanceControlService controls;

    /** 只讀預覽由事件關聯 occurrence 與伺服器目前快照產生，不接受前端自帶設備代碼。 */
    @PostMapping("/api/incidents/{id}/alarm-clear/preview")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public MaintenanceControlService.AlarmClearPreview preview(@PathVariable UUID id,
            @RequestBody MaintenanceControlService.AlarmClearPreviewRequest request, Authentication authentication) {
        return controls.preview(id, request, authentication);
    }

    /** 確認只接受該工程師本人、該事件上尚未逾期的伺服器預覽。 */
    @PostMapping("/api/incidents/{id}/alarm-clear/confirm")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public MaintenanceControlService.ControlReceipt confirm(@PathVariable UUID id,
            @RequestBody MaintenanceControlService.AlarmClearConfirmRequest request, Authentication authentication) {
        return controls.confirmAlarmClear(id, request, authentication);
    }

    /** 恢復不會結案；HTTP accepted 僅代表命令受理，結果需等新的設備快照確認。 */
    @PostMapping("/api/incidents/{id}/restore-operation")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public MaintenanceControlService.ControlReceipt restore(@PathVariable UUID id,
            @RequestBody MaintenanceControlService.RestoreRequest request, Authentication authentication) {
        return controls.restore(id, request, authentication);
    }
}
