package dev.akshaj.parcelslots.idempotency;

import java.time.Duration;

/**
 * Remembers which Idempotency-Keys have been used and what they returned.
 *
 * <p>Lifecycle of a key: {@link #begin} claims it atomically (first writer wins), then the caller either
 * {@link #complete}s it with the response to replay, or {@link #abandon}s it so a retry can run again.
 */
public interface IdempotencyStore {

    /** Atomically claims {@code key}, or reports what an earlier request with the same key did. */
    Outcome begin(String key, String fingerprint, Duration lockTtl);

    /** Stores the response so retries within {@code retention} get the same answer. */
    void complete(String key, StoredResponse response, Duration retention);

    /** Forgets the key; used when the operation failed and left no side effects. */
    void abandon(String key);

    record StoredResponse(int status, String location, String body) {
    }

    sealed interface Outcome {
    }

    /** The caller now owns the key and must complete or abandon it. */
    record Started() implements Outcome {
    }

    /** Another request with this key is still running. */
    record InProgress(String fingerprint) implements Outcome {
    }

    /** A request with this key already finished; replay its response. */
    record Completed(String fingerprint, StoredResponse response) implements Outcome {
    }
}
