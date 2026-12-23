package dev.akshaj.parcelslots.idempotency;

import com.aerospike.client.IAerospikeClient;

import org.springframework.boot.health.contributor.AbstractHealthIndicator;
import org.springframework.boot.health.contributor.Health;

/**
 * Reported under {@code /actuator/health} for visibility, but deliberately left out of the readiness
 * group: idempotency fails open, so an Aerospike outage should not pull pods out of the load balancer.
 */
class AerospikeHealthIndicator extends AbstractHealthIndicator {

    private final IAerospikeClient client;

    AerospikeHealthIndicator(IAerospikeClient client) {
        this.client = client;
    }

    @Override
    protected void doHealthCheck(Health.Builder builder) {
        if (client.isConnected()) {
            builder.up().withDetail("nodes", client.getNodes().length);
        } else {
            builder.down().withDetail("reason", "not connected to any Aerospike node");
        }
    }
}
