package com.ticketreservation.drop;

import com.ticketreservation.common.BusinessException;
import com.ticketreservation.common.ErrorCode;

public class DropNotFoundException extends BusinessException {
    public DropNotFoundException(Long id) {
        super(ErrorCode.DROP_NOT_FOUND, "DropItem not found: " + id);
    }
}