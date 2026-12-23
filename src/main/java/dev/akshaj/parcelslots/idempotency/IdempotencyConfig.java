package dev.akshaj.parcelslots.idempotency;

import java.time.Clock;

import com.aerospike.client.AerospikeClient;
import com.aerospike.client.Host;
import com.aerospike.client.IAerospikeClient;
import com.aerospike.client.policy.ClientPolicy;
import dev.akshaj.parcelslots.config.SlotProperties;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Chooses the idempotency store with {@code slots.idempotency.store}: {@code aerospike} (default) or {@code in-memory}. */
@Configuration(proxyBeanMethods = false)
class IdempotencyConfig {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "slots.idempotency.store", havingValue = "aerospike", matchIfMissing = true)
    static class AerospikeStoreConfig {

        @Bean(destroyMethod = "close")
        IAerospikeClient aerospikeClient(SlotProperties properties) {
            SlotProperties.AerospikeSettings aerospike = properties.aerospike();
            ClientPolicy policy = new ClientPolicy();
            // Start even when Aerospike is down; IdempotencyService fails open until it comes back.
            policy.failIfNotConnected = false;
            policy.timeout = 1_000;
            policy.readPolicyDefault.totalTimeout = 500;
            policy.writePolicyDefault.totalTimeout = 500;
            return new AerospikeClient(policy, new Host(aerospike.host(), aerospike.port()));
        }

        @Bean
        IdempotencyStore idempotencyStore(IAerospikeClient aerospikeClient, SlotProperties properties) {
            return new AerospikeIdempotencyStore(aerospikeClient, properties.aerospike().namespace(),
                    properties.aerospike().set());
        }

        @Bean
        AerospikeHealthIndicator aerospikeHealthIndicator(IAerospikeClient aerospikeClient) {
            return new AerospikeHealthIndicator(aerospikeClient);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "slots.idempotency.store", havingValue = "in-memory")
    static class InMemoryStoreConfig {

        @Bean
        IdempotencyStore idempotencyStore(Clock clock) {
            return new InMemoryIdempotencyStore(clock);
        }
    }
}
