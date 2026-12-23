package dev.akshaj.parcelslots;

import java.time.Instant;

import dev.akshaj.parcelslots.support.MutableClock;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Pins "now" to a fixed instant far from real time, so slot dates and hold expiry are deterministic.
 * 12:00 UTC on 2030-01-15 is early morning at every US hub, so all of 2030-01-16's windows are open.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestClockConfiguration {

    public static final Instant START = Instant.parse("2030-01-15T12:00:00Z");

    @Bean
    @Primary
    MutableClock testClock() {
        return new MutableClock(START);
    }
}
