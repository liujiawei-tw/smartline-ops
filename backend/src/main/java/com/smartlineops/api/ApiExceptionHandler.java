package com.smartlineops.api;

import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@Slf4j
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiDtos.ErrorResponse> handleApiException(ApiException exception, HttpServletRequest request) {
        return response(exception.getStatus(), exception.getCode(), exception.getMessage(), Map.of(), request);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiDtos.ErrorResponse> handleValidation(MethodArgumentNotValidException exception,
                                                                   HttpServletRequest request) {
        Map<String, String> errors = exception.getBindingResult().getFieldErrors().stream()
                .collect(Collectors.toMap(FieldError::getField, FieldError::getDefaultMessage, (first, ignored) -> first));
        return response(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "請檢查輸入欄位。", errors, request);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiDtos.ErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException exception,
                                                                     HttpServletRequest request) {
        return response(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "查詢參數格式不正確。", Map.of(), request);
    }

    // 請求格式或必填欄位錯誤屬於用戶端錯誤，不應由通用 handler 回 500。
    @ExceptionHandler({HttpMessageNotReadableException.class, MissingServletRequestParameterException.class, MissingServletRequestPartException.class})
    public ResponseEntity<ApiDtos.ErrorResponse> handleMalformedRequest(Exception exception, HttpServletRequest request) {
        return response(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "請檢查請求格式及必填欄位。", Map.of(), request);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiDtos.ErrorResponse> handleUploadLimit(MaxUploadSizeExceededException exception, HttpServletRequest request) {
        return response(HttpStatus.PAYLOAD_TOO_LARGE, "UPLOAD_TOO_LARGE", "檔案超過上傳大小限制。", Map.of(), request);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiDtos.ErrorResponse> handleUnsupportedMedia(HttpMediaTypeNotSupportedException exception, HttpServletRequest request) {
        return response(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "不支援此請求內容格式。", Map.of(), request);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiDtos.ErrorResponse> handleUnsupportedMethod(HttpRequestMethodNotSupportedException exception, HttpServletRequest request) {
        return response(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "不支援此操作方法。", Map.of(), request);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiDtos.ErrorResponse> handleMissingResource(NoResourceFoundException exception, HttpServletRequest request) {
        return response(HttpStatus.NOT_FOUND, "NOT_FOUND", "找不到指定資源。", Map.of(), request);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiDtos.ErrorResponse> handleConflict(DataIntegrityViolationException exception,
                                                                  HttpServletRequest request) {
        return response(HttpStatus.CONFLICT, "CONFLICT", "資料與目前狀態衝突，請重新整理後再試。", Map.of(), request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiDtos.ErrorResponse> handleForbidden(AccessDeniedException exception,
                                                                  HttpServletRequest request) {
        return response(HttpStatus.FORBIDDEN, "FORBIDDEN", "目前帳號沒有執行此操作的權限。", Map.of(), request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiDtos.ErrorResponse> handleUnexpected(Exception exception, HttpServletRequest request) {
        UUID requestId = requestId(request);
        log.error("未處理的 API 錯誤 requestId={} errorType={}", requestId, exception.getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ApiDtos.ErrorResponse("INTERNAL_ERROR", "系統暫時無法完成要求。", requestId, Map.of()));
    }

    private ResponseEntity<ApiDtos.ErrorResponse> response(HttpStatus status, String code, String message,
                                                            Map<String, String> fields,
                                                            HttpServletRequest request) {
        return ResponseEntity.status(status)
                .body(new ApiDtos.ErrorResponse(code, message, requestId(request), fields));
    }

    private UUID requestId(HttpServletRequest request) {
        Object existing = request.getAttribute("requestId");
        if (existing instanceof UUID id) {
            return id;
        }
        UUID created = UUID.randomUUID();
        request.setAttribute("requestId", created);
        return created;
    }
}
