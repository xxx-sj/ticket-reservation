package com.ticketreservation.common;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 공통 에러 응답 포맷.
 *
 * <pre>
 * { "status": 400, "code": "C001", "message": "...",
 *   "errors": [ { "field": "userId", "message": "must not be blank" } ] }
 * </pre>
 *
 * {@code errors} 는 validation 실패 시에만 채워지며, null 이면 응답에서 생략.
 * code prefix 규칙: D=drop, R=reservation, C=common.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponse(
        int status,
        String code,
        String message,
        List<FieldError> errors
) {
    public ErrorResponse(int status, String code, String message) {
        this(status, code, message, null);
    }

    public record FieldError(String field, String message) {}
}