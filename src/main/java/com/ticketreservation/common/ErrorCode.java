package com.ticketreservation.common;

import org.springframework.http.HttpStatus;

/**
 * 앱 에러 코드 + HTTP 상태 + 기본 메시지.
 *
 * <p>prefix 규칙: D=drop, R=reservation, C=common.
 * 도메인 추가 시 prefix 확장 (O=order, P=payment, M=member 등).
 */
public enum ErrorCode {
    INSUFFICIENT_STOCK(HttpStatus.CONFLICT,             "D001", "재고가 부족합니다"),
    DROP_NOT_FOUND    (HttpStatus.NOT_FOUND,            "D002", "상품을 찾을 수 없습니다"),
    VALIDATION_FAILED (HttpStatus.BAD_REQUEST,          "C001", "요청 유효성 검증에 실패했습니다"),
    BAD_REQUEST       (HttpStatus.BAD_REQUEST,          "C002", "잘못된 요청입니다"),
    INTERNAL_ERROR    (HttpStatus.INTERNAL_SERVER_ERROR, "C999", "서버 오류가 발생했습니다");

    private final HttpStatus status;
    private final String code;
    private final String defaultMessage;

    ErrorCode(HttpStatus status, String code, String defaultMessage) {
        this.status = status;
        this.code = code;
        this.defaultMessage = defaultMessage;
    }

    public HttpStatus getStatus() { return status; }
    public String getCode() { return code; }
    public String getDefaultMessage() { return defaultMessage; }
}