package dev.akshaj.parcelslots.idempotency;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import dev.akshaj.parcelslots.common.ApiException;
import dev.akshaj.parcelslots.common.ErrorCode;
import dev.akshaj.parcelslots.support.MutableClock;
import dev.akshaj.parcelslots.support.TestProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IdempotencyServiceTest {

    private static final String KEY = "key-0001-abcd";

    public record Request(String value) {
    }

    public record Created(int id) {
    }

    private final MutableClock clock = new MutableClock(Instant.parse("2030-01-15T12:00:00Z"));
    private final ObjectMapper json = JsonMapper.builder().build();
    private final AtomicInteger calls = new AtomicInteger();

    private final Supplier<ResponseEntity<Created>> createThing = () -> {
        int id = calls.incrementAndGet();
        return ResponseEntity.created(URI.create("/things/" + id)).body(new Created(id));
    };

    private IdempotencyService serviceWith(IdempotencyStore store) {
        return new IdempotencyService(store, json, new SimpleMeterRegistry(), TestProperties.defaults());
    }

    private final IdempotencyService service = serviceWith(new InMemoryIdempotencyStore(clock));

    @Test
    void runsOnceAndReplaysTheStoredResponse() {
        ResponseEntity<Created> first = service.execute(KEY, "create", new Request("a"), Created.class, createThing);
        ResponseEntity<Created> retry = service.execute(KEY, "create", new Request("a"), Created.class, createThing);

        assertThat(calls).hasValue(1);
        assertThat(retry.getStatusCode().value()).isEqualTo(201);
        assertThat(retry.getBody()).isEqualTo(first.getBody());
        assertThat(retry.getHeaders().getLocation()).isEqualTo(URI.create("/things/1"));
        assertThat(retry.getHeaders().getFirst(IdempotencyService.REPLAYED_HEADER)).isEqualTo("true");
    }

    @Test
    void theSameKeyOnADifferentOperationIsIndependent() {
        service.execute(KEY, "create", new Request("a"), Created.class, createThing);
        service.execute(KEY, "other-operation", new Request("a"), Created.class, createThing);

        assertThat(calls).hasValue(2);
    }

    @Test
    void rejectsAKeyReusedWithADifferentBody() {
        service.execute(KEY, "create", new Request("a"), Created.class, createThing);

        assertThatThrownBy(() -> service.execute(KEY, "create", new Request("b"), Created.class, createThing))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.IDEMPOTENCY_KEY_REUSED));
        assertThat(calls).hasValue(1);
    }

    @Test
    void rejectsADuplicateWhileTheFirstRequestIsStillRunning() {
        Supplier<ResponseEntity<Created>> duplicateArrivesMidFlight =
                () -> service.execute(KEY, "create", new Request("a"), Created.class, createThing);

        assertThatThrownBy(() -> service.execute(KEY, "create", new Request("a"), Created.class, duplicateArrivesMidFlight))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.REQUEST_IN_PROGRESS));
        assertThat(calls).hasValue(0);
    }

    @Test
    void aFailedRequestFreesTheKeyForARetry() {
        Supplier<ResponseEntity<Created>> slotFull = () -> {
            calls.incrementAndGet();
            throw new ApiException(ErrorCode.SLOT_FULL, "full");
        };

        assertThatThrownBy(() -> service.execute(KEY, "create", new Request("a"), Created.class, slotFull))
                .isInstanceOf(ApiException.class);
        ResponseEntity<Created> retry = service.execute(KEY, "create", new Request("a"), Created.class, createThing);

        assertThat(retry.getStatusCode().value()).isEqualTo(201);
        assertThat(calls).hasValue(2);
    }

    @Test
    void anAbandonedLockExpiresAfterItsTtl() {
        InMemoryIdempotencyStore store = new InMemoryIdempotencyStore(clock);
        store.begin("create:" + KEY, "fingerprint-of-a-crashed-request", Duration.ofSeconds(60));
        IdempotencyService afterCrash = serviceWith(store);

        clock.advance(Duration.ofSeconds(61));
        ResponseEntity<Created> response = afterCrash.execute(KEY, "create", new Request("a"), Created.class, createThing);

        assertThat(response.getStatusCode().value()).isEqualTo(201);
    }

    @Test
    void failsOpenWhenTheStoreIsDown() {
        IdempotencyService withBrokenStore = serviceWith(new IdempotencyStore() {
            @Override
            public Outcome begin(String key, String fingerprint, Duration lockTtl) {
                throw new IllegalStateException("Aerospike unreachable");
            }

            @Override
            public void complete(String key, StoredResponse response, Duration retention) {
            }

            @Override
            public void abandon(String key) {
            }
        });

        ResponseEntity<Created> response = withBrokenStore.execute(KEY, "create", new Request("a"), Created.class, createThing);

        assertThat(response.getStatusCode().value()).isEqualTo(201);
        assertThat(calls).hasValue(1);
    }

    @Test
    void rejectsMalformedKeys() {
        assertThatThrownBy(() -> service.execute("short", "create", new Request("a"), Created.class, createThing))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.IDEMPOTENCY_KEY_INVALID));
        assertThat(calls).hasValue(0);
    }
}
