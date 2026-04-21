package com.ticketreservation.common;

/**
 * 도메인 예외의 공통 상위 클래스.
 * {@link ErrorCode} 를 필드로 가져 {@link GlobalExceptionHandler} 에서 일괄 변환된다.
 */
public abstract class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    protected BusinessException(ErrorCode errorCode) {
        super(errorCode.getDefaultMessage());
        this.errorCode = errorCode;
    }

    protected BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}