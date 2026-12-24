package dev.akshaj.parcelslots.config;

import java.time.Duration;
import java.time.LocalTime;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * All tunables for the service, bound from the {@code slots.*} properties.
 */
@ConfigurationProperties("slots")
public record SlotProperties(
        @DefaultValue("PT10M") Duration holdTtl,
        @DefaultValue ReaperSettings reaper,
        @DefaultValue CalendarSettings calendar,
        @DefaultValue CacheSettings cache,
        @DefaultValue IdempotencySettings idempotency,
        @DefaultValue AerospikeSettings aerospike,
        @DefaultValue ShutdownSettings shutdown) {

    /** How often expired holds are swept, and how many per sweep. */
    public record ReaperSettings(
            @DefaultValue("PT30S") Duration interval,
            @DefaultValue("200") int batchSize) {
    }

    /**
     * Rolling slot calendar: every hub gets these delivery windows for today plus {@code daysAhead} days,
     * topped up on {@code cron}. Windows are written as {@code "08:00-10:00"}.
     */
    public record CalendarSettings(
            @DefaultValue("14") int daysAhead,
            @DefaultValue("0 15 0 * * *") String cron,
            List<String> windows) {

        public CalendarSettings {
            windows = windows == null ? List.of() : List.copyOf(windows);
        }

        public List<Window> parsedWindows() {
            return windows.stream().map(Window::parse).toList();
        }
    }

    public record Window(LocalTime start, LocalTime end) {

        static Window parse(String text) {
            String[] parts = text.split("-");
            if (parts.length != 2) {
                throw new IllegalArgumentException("Delivery window must look like 08:00-10:00, got: " + text);
            }
            Window window = new Window(LocalTime.parse(parts[0].trim()), LocalTime.parse(parts[1].trim()));
            if (!window.end().isAfter(window.start())) {
                throw new IllegalArgumentException("Delivery window must end after it starts: " + text);
            }
            return window;
        }
    }

    /** Time-to-live of cached slot availability in Redis. */
    public record CacheSettings(@DefaultValue("PT30S") Duration ttl) {
    }

    /**
     * {@code store} is {@code aerospike} (default) or {@code in-memory}. {@code lockTtl} bounds how long an
     * in-flight request blocks retries; {@code retention} is how long a completed response can be replayed.
     */
    public record IdempotencySettings(
            @DefaultValue("aerospike") String store,
            @DefaultValue("PT60S") Duration lockTtl,
            @DefaultValue("PT24H") Duration retention) {
    }

    public record AerospikeSettings(
            @DefaultValue("localhost") String host,
            @DefaultValue("3000") int port,
            @DefaultValue("test") String namespace,
            @DefaultValue("idempotency") String set) {
    }

    /** How long clients are asked to close their connections before the web server stops. Zero skips it. */
    public record ShutdownSettings(@DefaultValue("PT0S") Duration drainTime) {
    }
}
