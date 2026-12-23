package dev.akshaj.parcelslots.idempotency;

import java.time.Duration;

import com.aerospike.client.AerospikeException;
import com.aerospike.client.Bin;
import com.aerospike.client.IAerospikeClient;
import com.aerospike.client.Key;
import com.aerospike.client.Record;
import com.aerospike.client.ResultCode;
import com.aerospike.client.policy.RecordExistsAction;
import com.aerospike.client.policy.WritePolicy;

/**
 * Idempotency records in Aerospike. The claim is a CREATE_ONLY write, which the server applies
 * atomically, so exactly one of any number of concurrent requests with the same key gets
 * {@link Started}. Records expire through Aerospike's native TTL: short while in progress, longer
 * once completed.
 */
class AerospikeIdempotencyStore implements IdempotencyStore {

    // Aerospike bin names are limited to 15 characters.
    private static final String STATE = "state";
    private static final String FINGERPRINT = "fp";
    private static final String STATUS = "status";
    private static final String LOCATION = "location";
    private static final String BODY = "body";

    private static final String IN_PROGRESS = "IN_PROGRESS";
    private static final String COMPLETED = "COMPLETED";

    private final IAerospikeClient client;
    private final String namespace;
    private final String set;

    AerospikeIdempotencyStore(IAerospikeClient client, String namespace, String set) {
        this.client = client;
        this.namespace = namespace;
        this.set = set;
    }

    @Override
    public Outcome begin(String key, String fingerprint, Duration lockTtl) {
        Key recordKey = new Key(namespace, set, key);
        WritePolicy createOnly = new WritePolicy(client.getWritePolicyDefault());
        createOnly.recordExistsAction = RecordExistsAction.CREATE_ONLY;
        createOnly.expiration = seconds(lockTtl);

        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                client.put(createOnly, recordKey, new Bin(STATE, IN_PROGRESS), new Bin(FINGERPRINT, fingerprint));
                return new Started();
            } catch (AerospikeException e) {
                if (e.getResultCode() != ResultCode.KEY_EXISTS_ERROR) {
                    throw e;
                }
            }
            Record existing = client.get(null, recordKey);
            if (existing != null) {
                return toOutcome(existing);
            }
            // The record expired between the failed create and the read; try to claim the key again.
        }
        throw new IllegalStateException("Could not claim idempotency key " + key);
    }

    @Override
    public void complete(String key, StoredResponse response, Duration retention) {
        WritePolicy update = new WritePolicy(client.getWritePolicyDefault());
        update.recordExistsAction = RecordExistsAction.UPDATE;
        update.expiration = seconds(retention);
        client.put(update, new Key(namespace, set, key),
                new Bin(STATE, COMPLETED),
                new Bin(STATUS, response.status()),
                new Bin(LOCATION, response.location()),
                new Bin(BODY, response.body()));
    }

    @Override
    public void abandon(String key) {
        client.delete(null, new Key(namespace, set, key));
    }

    private static Outcome toOutcome(Record record) {
        String fingerprint = record.getString(FINGERPRINT);
        if (COMPLETED.equals(record.getString(STATE))) {
            return new Completed(fingerprint, new StoredResponse(
                    record.getInt(STATUS), record.getString(LOCATION), record.getString(BODY)));
        }
        return new InProgress(fingerprint);
    }

    private static int seconds(Duration ttl) {
        return (int) Math.max(1, ttl.toSeconds());
    }
}
