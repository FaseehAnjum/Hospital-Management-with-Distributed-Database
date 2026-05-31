package com.dhms.inventory;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Thrown when a sell cannot proceed because the locked row's stock is less
 * than the requested quantity. Mapped to 409 Conflict so the stress-test
 * UI can count "rejected" attempts cleanly.
 */
@ResponseStatus(HttpStatus.CONFLICT)
public class InsufficientStockException extends RuntimeException {
    public InsufficientStockException(String message) {
        super(message);
    }
}
