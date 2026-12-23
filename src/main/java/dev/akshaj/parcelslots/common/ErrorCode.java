package dev.akshaj.parcelslots.common;

import org.springframework.http.HttpStatus;

/**
 * Every business error the API can return. The name is sent to clients as the {@code code} field of an
 * RFC 9457 problem response, so clients can branch on it without parsing messages.
 */
public enum ErrorCode {
    NOT_FOUND(HttpStatus.NOT_FOUND, "Resource not found"),
    SLOT_FULL(HttpStatus.CONFLICT, "Delivery slot is full"),
    SLOT_CLOSED(HttpStatus.CONFLICT, "Delivery slot is closed"),
    HOLD_EXPIRED(HttpStatus.GONE, "Hold has expired"),
    HOLD_NOT_ACTIVE(HttpStatus.CONFLICT, "Hold is not active"),
    ORDER_ALREADY_BOOKED(HttpStatus.CONFLICT, "Order already has a booking"),
    IDEMPOTENCY_KEY_INVALID(HttpStatus.BAD_REQUEST, "Invalid Idempotency-Key header"),
    IDEMPOTENCY_KEY_REUSED(HttpStatus.valueOf(422), "Idempotency-Key reused with a different request"),
    REQUEST_IN_PROGRESS(HttpStatus.CONFLICT, "Request with this Idempotency-Key is still in progress");

    private final HttpStatus status;
    private final String title;

    ErrorCode(HttpStatus status, String title) {
        this.status = status;
        this.title = title;
    }

    public HttpStatus status() {
        return status;
    }

    public String title() {
        return title;
    }
}
