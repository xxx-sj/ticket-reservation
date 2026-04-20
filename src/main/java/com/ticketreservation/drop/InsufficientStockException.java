package com.ticketreservation.drop;

/**
 * 재고 부족 도메인 예외.
 * drop 패키지 내부에서 던지며, 상위 계층(common)에서 RFC 7807로 변환한다.
 */
public class InsufficientStockException extends RuntimeException {
    public InsufficientStockException(String message) {
        super(message);
    }
}