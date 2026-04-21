package com.ticketreservation.common;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;

/**
 * 공통 예외 핸들러 — 모든 예외를 {@link ErrorCode} 경유 {@link ErrorResponse} 로 통일.
 *
 * <p>핸들러 체인:
 * <ol>
 *   <li>{@link BusinessException} — 도메인 예외, ErrorCode 는 예외가 보유</li>
 *   <li>{@link MethodArgumentNotValidException} — @Valid 실패 → VALIDATION_FAILED, errors[] 포함</li>
 *   <li>{@link IllegalArgumentException} — 도메인 팩토리 가드 위반 → BAD_REQUEST</li>
 *   <li>{@link Exception} — 잡지 못한 모든 에러 → INTERNAL_ERROR fallback</li>
 * </ol>
 *
 * <p>NOTE: {@code Exception} 캐치-올은 일부 Spring 내장 예외(HttpMessageNotReadableException 등)도
 * 500으로 변환한다. 정밀 처리는 Cycle 4 모니터링 사이클에서
 * ResponseEntityExceptionHandler 확장으로 교체 예정.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ErrorResponse> handleBusiness(BusinessException e) {
        return respond(e.getErrorCode(), e.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException e) {
        List<ErrorResponse.FieldError> fieldErrors = e.getBindingResult().getFieldErrors().stream()
                .map(err -> new ErrorResponse.FieldError(err.getField(), err.getDefaultMessage()))
                .toList();
        ErrorCode code = ErrorCode.VALIDATION_FAILED;
        ErrorResponse body = new ErrorResponse(
                code.getStatus().value(),
                code.getCode(),
                code.getDefaultMessage(),
                fieldErrors
        );
        return ResponseEntity.status(code.getStatus()).body(body);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleIllegalArgument(IllegalArgumentException e) {
        return respond(ErrorCode.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception e) {
        return respond(ErrorCode.INTERNAL_ERROR, ErrorCode.INTERNAL_ERROR.getDefaultMessage());
    }

    private static ResponseEntity<ErrorResponse> respond(ErrorCode code, String message) {
        return ResponseEntity
                .status(code.getStatus())
                .body(new ErrorResponse(code.getStatus().value(), code.getCode(), message));
    }
}