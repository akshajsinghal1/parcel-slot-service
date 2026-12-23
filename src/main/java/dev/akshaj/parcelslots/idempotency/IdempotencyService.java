package dev.akshaj.parcelslots.idempotency;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import dev.akshaj.parcelslots.common.ApiException;
import dev.akshaj.parcelslots.common.ErrorCode;
import dev.akshaj.parcelslots.config.SlotProperties;
import dev.akshaj.parcelslots.idempotency.IdempotencyStore.Completed;
import dev.akshaj.parcelslots.idempotency.IdempotencyStore.InProgress;
import dev.akshaj.parcelslots.idempotency.IdempotencyStore.Outcome;
import dev.akshaj.parcelslots.idempotency.IdempotencyStore.Started;
import dev.akshaj.parcelslots.idempotency.IdempotencyStore.StoredResponse;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

/**
 * Makes a state-changing endpoint safe to retry. The first request with a key runs; later requests with
 * the same key and body get the stored response back with {@code Idempotent-Replayed: true}.
 *
 * <p>Only successful responses are stored. A failed request rolled back its transaction, so letting the
 * retry run again is safe and gives it a chance to succeed (for example, if capacity freed up).
 *
 * <p>The store is a duplicate filter, not the source of truth: if Aerospike is unreachable the request
 * runs anyway (fail open), because SQL constraints still prevent overbooking and double booking.
 */
@Service
public class IdempotencyService {

    public static final String HEADER = "Idempotency-Key";
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);
    private static final Pattern VALID_KEY = Pattern.compile("[A-Za-z0-9_-]{8,64}");

    private final IdempotencyStore store;
    private final ObjectMapper json;
    private final MeterRegistry meters;
    private final Duration lockTtl;
    private final Duration retention;

    IdempotencyService(IdempotencyStore store, ObjectMapper json, MeterRegistry meters, SlotProperties properties) {
        this.store = store;
        this.json = json;
        this.meters = meters;
        this.lockTtl = properties.idempotency().lockTtl();
        this.retention = properties.idempotency().retention();
    }

    public <T> ResponseEntity<T> execute(String idempotencyKey, String operation, Object request,
            Class<T> responseType, Supplier<ResponseEntity<T>> action) {
        if (idempotencyKey == null || !VALID_KEY.matcher(idempotencyKey).matches()) {
            throw new ApiException(ErrorCode.IDEMPOTENCY_KEY_INVALID,
                    "Idempotency-Key must be 8-64 letters, digits, '-' or '_'");
        }
        String key = operation + ":" + idempotencyKey;
        String fingerprint = fingerprint(operation, request);

        Outcome outcome;
        try {
            outcome = store.begin(key, fingerprint, lockTtl);
        } catch (RuntimeException e) {
            count("store_unavailable");
            log.warn("Idempotency store unavailable; running {} without duplicate protection", operation, e);
            return action.get();
        }

        return switch (outcome) {
            case Started started -> runAndRecord(key, action);
            case InProgress inProgress when !inProgress.fingerprint().equals(fingerprint) -> throw reused(idempotencyKey);
            case InProgress inProgress -> {
                count("in_progress");
                throw new ApiException(ErrorCode.REQUEST_IN_PROGRESS,
                        "A request with Idempotency-Key " + idempotencyKey + " is still running; retry shortly");
            }
            case Completed completed when !completed.fingerprint().equals(fingerprint) -> throw reused(idempotencyKey);
            case Completed completed -> replay(completed.response(), responseType);
        };
    }

    private <T> ResponseEntity<T> runAndRecord(String key, Supplier<ResponseEntity<T>> action) {
        ResponseEntity<T> response;
        try {
            response = action.get();
        } catch (RuntimeException e) {
            quietly(() -> store.abandon(key));
            throw e;
        }
        if (response.getStatusCode().is2xxSuccessful()) {
            URI location = response.getHeaders().getLocation();
            StoredResponse stored = new StoredResponse(response.getStatusCode().value(),
                    location == null ? null : location.toString(), json.writeValueAsString(response.getBody()));
            quietly(() -> store.complete(key, stored, retention));
        } else {
            quietly(() -> store.abandon(key));
        }
        count("executed");
        return response;
    }

    private <T> ResponseEntity<T> replay(StoredResponse stored, Class<T> responseType) {
        count("replayed");
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(stored.status()).header(REPLAYED_HEADER, "true");
        if (stored.location() != null) {
            builder.location(URI.create(stored.location()));
        }
        return builder.body(json.readValue(stored.body(), responseType));
    }

    private ApiException reused(String idempotencyKey) {
        count("key_reused");
        return new ApiException(ErrorCode.IDEMPOTENCY_KEY_REUSED,
                "Idempotency-Key " + idempotencyKey + " was already used with a different request body");
    }

    /** The operation already committed; a store hiccup here must not turn success into an error. */
    private void quietly(Runnable storeCall) {
        try {
            storeCall.run();
        } catch (RuntimeException e) {
            count("store_error");
            log.warn("Idempotency store write failed; the key will expire on its own", e);
        }
    }

    private String fingerprint(String operation, Object request) {
        try {
            byte[] canonical = (operation + "\n" + json.writeValueAsString(request)).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    private void count(String result) {
        meters.counter("slots.idempotency", "result", result).increment();
    }
}
