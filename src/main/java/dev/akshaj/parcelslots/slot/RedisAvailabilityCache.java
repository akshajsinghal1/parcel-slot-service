package dev.akshaj.parcelslots.slot;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import dev.akshaj.parcelslots.config.SlotProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Cache-aside availability cache in Redis, stored as JSON with a short TTL. Writes evict the key after
 * commit; the TTL bounds staleness if an eviction is ever missed.
 */
@Component
class RedisAvailabilityCache implements AvailabilityCache {

    private static final Logger log = LoggerFactory.getLogger(RedisAvailabilityCache.class);
    private static final TypeReference<List<SlotAvailability>> SLOT_LIST = new TypeReference<>() {
    };

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final Duration ttl;
    private final Counter hits;
    private final Counter misses;
    private final Counter errors;

    RedisAvailabilityCache(StringRedisTemplate redis, ObjectMapper json, SlotProperties properties, MeterRegistry meters) {
        this.redis = redis;
        this.json = json;
        this.ttl = properties.cache().ttl();
        this.hits = meters.counter("slots.availability.cache", "result", "hit");
        this.misses = meters.counter("slots.availability.cache", "result", "miss");
        this.errors = meters.counter("slots.availability.cache", "result", "error");
    }

    @Override
    public Optional<List<SlotAvailability>> get(String hubId, LocalDate date) {
        try {
            String cached = redis.opsForValue().get(key(hubId, date));
            if (cached == null) {
                misses.increment();
                return Optional.empty();
            }
            hits.increment();
            return Optional.of(json.readValue(cached, SLOT_LIST));
        } catch (RuntimeException e) {
            errors.increment();
            log.warn("Availability cache read failed for {} {}; reading from the database", hubId, date, e);
            return Optional.empty();
        }
    }

    @Override
    public void put(String hubId, LocalDate date, List<SlotAvailability> slots) {
        try {
            redis.opsForValue().set(key(hubId, date), json.writeValueAsString(slots), ttl);
        } catch (RuntimeException e) {
            errors.increment();
            log.warn("Availability cache write failed for {} {}", hubId, date, e);
        }
    }

    @Override
    public void evict(String hubId, LocalDate date) {
        try {
            redis.delete(key(hubId, date));
        } catch (RuntimeException e) {
            errors.increment();
            log.warn("Availability cache eviction failed for {} {}; entry expires within {}", hubId, date, ttl, e);
        }
    }

    private static String key(String hubId, LocalDate date) {
        return "slots:availability:" + hubId + ":" + date;
    }
}
