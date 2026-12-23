package dev.akshaj.parcelslots.idempotency;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Single-process store for tests and local runs without Aerospike ({@code slots.idempotency.store=in-memory}).
 * Not suitable for more than one replica: each replica would have its own map.
 */
public class InMemoryIdempotencyStore implements IdempotencyStore {

    private record Entry(String fingerprint, StoredResponse response, Instant expiresAt) {
    }

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final Clock clock;

    public InMemoryIdempotencyStore(Clock clock) {
        this.clock = clock;
    }

    @Override
    public Outcome begin(String key, String fingerprint, Duration lockTtl) {
        Instant now = clock.instant();
        Entry claim = new Entry(fingerprint, null, now.plus(lockTtl));
        Entry winner = entries.compute(key, (k, current) ->
                current == null || !current.expiresAt().isAfter(now) ? claim : current);
        if (winner == claim) {
            return new Started();
        }
        return winner.response() == null
                ? new InProgress(winner.fingerprint())
                : new Completed(winner.fingerprint(), winner.response());
    }

    @Override
    public void complete(String key, StoredResponse response, Duration retention) {
        entries.computeIfPresent(key, (k, current) ->
                new Entry(current.fingerprint(), response, clock.instant().plus(retention)));
    }

    @Override
    public void abandon(String key) {
        entries.remove(key);
    }
}
