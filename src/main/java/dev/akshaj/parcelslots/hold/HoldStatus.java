package dev.akshaj.parcelslots.hold;

/**
 * HELD is the only non-terminal state. Each transition out of it is a compare-and-set in SQL
 * ({@code where status = 'HELD'}), so exactly one of confirm, release and expire can win.
 */
public enum HoldStatus {
    HELD,
    CONFIRMED,
    RELEASED,
    EXPIRED
}
