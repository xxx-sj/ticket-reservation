package com.ticketreservation.drop;

import com.ticketreservation.common.BusinessException;
import com.ticketreservation.common.ErrorCode;

/**
 * 재고 부족 도메인 예외.
 * BusinessException → GlobalExceptionHandler 에서 D001 / 409 로 변환.
 */
public class InsufficientStockException extends BusinessException {
    public InsufficientStockException(String message) {
        super(ErrorCode.INSUFFICIENT_STOCK, message);
    }
}