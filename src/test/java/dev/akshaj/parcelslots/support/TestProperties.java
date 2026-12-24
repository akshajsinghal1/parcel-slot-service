package dev.akshaj.parcelslots.support;

import java.time.Duration;
import java.util.List;

import dev.akshaj.parcelslots.config.SlotProperties;

/** Property values for unit tests that build services by hand instead of starting Spring. */
public final class TestProperties {

    public static final Duration HOLD_TTL = Duration.ofMinutes(10);

    private TestProperties() {
    }

    public static SlotProperties defaults() {
        return new SlotProperties(
                HOLD_TTL,
                new SlotProperties.ReaperSettings(Duration.ofSeconds(30), 200),
                new SlotProperties.CalendarSettings(14, "-", List.of("08:00-10:00", "10:00-12:00")),
                new SlotProperties.CacheSettings(Duration.ofSeconds(30)),
                new SlotProperties.IdempotencySettings("in-memory", Duration.ofSeconds(60), Duration.ofHours(24)),
                new SlotProperties.AerospikeSettings("localhost", 3000, "test", "idempotency"),
                new SlotProperties.ShutdownSettings(Duration.ZERO));
    }
}
