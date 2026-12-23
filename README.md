# Parcel Slot Service

[![CI](https://github.com/akshajsinghal1/parcel-slot-service/actions/workflows/ci.yml/badge.svg)](https://github.com/akshajsinghal1/parcel-slot-service/actions/workflows/ci.yml)

Delivery-slot booking for a large-parcel logistics network. At checkout, a shopper picks a two-hour
delivery window. The service holds one unit of that window's truck capacity while they pay, then turns
the hold into a booking. Holds that are never confirmed expire and give their capacity back.

**Stack:** Java 21 · Spring Boot 4.1 (Web MVC, Data JPA, Actuator) · Microsoft SQL Server 2022 · Redis 8 ·
Aerospike 8 · Flyway · Docker · Kubernetes (Kustomize) · GitHub Actions · Jenkins · Prometheus + Grafana ·
Elasticsearch + Kibana · JUnit 5, Mockito, Testcontainers · k6

```mermaid
flowchart LR
    C[Checkout client] -->|REST + Idempotency-Key| API[parcel-slot-service<br/>Spring Boot, N replicas]
    API -->|holds, bookings, capacity| SQL[(SQL Server)]
    API -->|availability cache| R[(Redis)]
    API -->|idempotency keys| A[(Aerospike)]
    API -->|/actuator/prometheus| P[Prometheus] --> G[Grafana]
    API -->|ECS JSON logs| F[Filebeat] --> E[(Elasticsearch)] --> K[Kibana]
```

## API

| Method | Path | Purpose |
|---|---|---|
| GET | `/api/v1/hubs` | List delivery hubs |
| GET | `/api/v1/hubs/{hubId}/slots?date=YYYY-MM-DD` | Windows for a day, with remaining capacity |
| POST | `/api/v1/holds` | Hold one unit of a slot for 10 minutes (needs `Idempotency-Key`) |
| GET | `/api/v1/holds/{holdId}` | Hold status |
| DELETE | `/api/v1/holds/{holdId}` | Release a hold (shopper abandoned checkout) |
| POST | `/api/v1/bookings` | Confirm a hold into a booking (needs `Idempotency-Key`) |
| GET | `/api/v1/bookings/{bookingId}` | Booking details |
| POST | `/api/v1/bookings/{bookingId}/cancel` | Cancel a booking and return its capacity |

Errors are [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) problem responses with a stable `code`
(`SLOT_FULL`, `HOLD_EXPIRED`, `ORDER_ALREADY_BOOKED`, ...). Swagger UI is at `/swagger-ui.html`.

## Design decisions

### No overbooking, without application-level locks
Capacity is taken with one conditional update:

```sql
UPDATE delivery_slot SET reserved = reserved + 1 WHERE id = ? AND reserved < capacity
```

One row updated means the caller got a unit; zero means the slot is full. The database does the check
and the increment atomically, so it stays correct across any number of replicas. A
`CHECK (reserved <= capacity)` constraint backs it up. `OverbookingIT` races 50 concurrent requests for
10 units and asserts exactly 10 succeed.

Alternatives considered: optimistic locking with `@Version` (retry storms on a popular slot),
`SELECT ... WITH (UPDLOCK)` then update (holds the lock across two round trips), or a Redis counter
(fast, but a second source of truth to reconcile with SQL).

### Holds are a state machine with compare-and-set transitions
`HELD → CONFIRMED | RELEASED | EXPIRED`. Every transition is `UPDATE ... WHERE status = 'HELD'`, so when
confirm, release and expiry race on the same hold, exactly one wins. For the same reason the expiry
reaper runs on every replica without a distributed lock.

### Idempotency keys in Aerospike
Checkout clients retry on timeouts, and without protection a retry places a second hold.

- The first request with a key claims it with a `CREATE_ONLY` write, which Aerospike applies atomically.
- The claim expires after 60 seconds if the request dies midway. A completed response is kept for 24 hours.
- A retry with the same key and body gets the stored response back, with `Idempotent-Replayed: true`.
- The same key with a different body gets `422`. A duplicate that arrives while the first request is
  still running gets `409` and `Retry-After`.
- Only successful responses are stored. A failed request rolled back its transaction, so a retry may run again.

Trade-offs:

- **Two writes.** The response is recorded after the SQL commit. If that write fails, a retry can run
  again once the claim expires and place a second hold. The damage is bounded: the extra hold expires
  in 10 minutes, and SQL still blocks overbooking and double booking. Keeping the keys in SQL, in the
  same transaction, would close the gap at the cost of more database writes.
- **Fail open.** If Aerospike is down, requests run without duplicate protection rather than failing checkout.
- **Why both Redis and Aerospike?** The Redis data is disposable cache. The Aerospike data is state
  worth keeping: it is persisted, expires natively by TTL, and has predictable latency at scale.

### Cache-aside availability in Redis
Reads go to Redis first and fall back to SQL on a miss. A change to a slot's capacity evicts its cache
entry *after the transaction commits*, so a rolled-back hold never touches the cache. A 30-second TTL
bounds staleness if an eviction is lost. The cache is advisory: capacity is enforced by the conditional
update, never by cached numbers. If Redis is down, reads fall back to SQL.

### Health checks that don't take the whole service down
The Kubernetes readiness probe checks only SQL Server. Redis and Aerospike failures degrade the service
gracefully, so they must not pull every pod out of the load balancer at once.

### SQL Server specifics
- A filtered unique index (`WHERE status = 'CONFIRMED'`) allows one active booking per order while keeping
  cancelled history.
- UUID primary keys are `NONCLUSTERED`, with rows clustered on `created_at`, so random keys don't split pages
  on every insert.
- `DATETIMEOFFSET` for instants. Flyway owns the schema and Hibernate only validates against it.

### Code structure
Packages are organised by feature (`slot`, `hold`, `booking`, `idempotency`). Caching and idempotency
storage sit behind interfaces, so unit tests swap in an in-memory store. Entities with app-assigned UUIDs
implement `Persistable`, so Spring Data doesn't run a SELECT before every INSERT. Time comes from an
injected `Clock`, so tests can expire holds without sleeping.

## Running it

You need JDK 21 and Docker.

```bash
./mvnw test                  # unit tests, no Docker needed
./mvnw verify                # plus integration tests against real containers (Testcontainers)
./mvnw spring-boot:test-run  # run the app with SQL Server, Redis and Aerospike started automatically
```

Full stack with Docker Compose. Copy `.env.example` to `.env` and set a password first:

```bash
docker compose up -d --build

# Tomorrow's delivery windows, each with a slotId
curl "http://localhost:8080/api/v1/hubs/HUB-EAST-1/slots?date=$(date -u -d '+1 day' +%F)"

# Hold one of them: put its slotId in place of SLOT_ID
curl -X POST http://localhost:8080/api/v1/holds -H 'Content-Type: application/json' \
     -H 'Idempotency-Key: demo-0001' -d '{"slotId": SLOT_ID, "orderId": "ORDER-1"}'
```

Running SQL Server means accepting Microsoft's SQL Server EULA (Developer edition, free for development and test).

**Observability:** `docker compose --profile observability up -d`, then open the *Parcel Slot Service*
dashboard in Grafana at http://localhost:3001. **Logs:** `docker compose --profile logging up -d`, then
create a `filebeat-*` data view in Kibana at http://localhost:5601.

**Kubernetes:** turn on Kubernetes in Docker Desktop, then run `./scripts/deploy-local.ps1` followed by
`kubectl -n parcel-slots port-forward service/parcel-slot-service 8080:80`.

## CI/CD

- **GitHub Actions** (`.github/workflows/ci.yml`): unit and integration tests, image build, deploy to a
  throwaway kind cluster with a smoke test, then publish the image to GHCR from `main`.
- **Jenkins** (`Jenkinsfile`): start it with `docker compose --profile ci up -d --build jenkins`, open
  http://localhost:8081 and finish the setup wizard. Then create a Pipeline job from SCM with Git URL
  `file:///workspace/parcel-slot-service`. Deploying needs a `kubeconfig` secret-file credential.

## Load test

`load/booking-load.js` mixes 200 availability reads per second with 20 hold attempts per second:

```bash
docker run --rm -i --network parcel-slots_default -e BASE_URL=http://app:8080 grafana/k6:2.3.0 run - < load/booking-load.js
```

## Next steps

- Compare expiry against the database clock (`SYSUTCDATETIME()`) to remove clock skew between replicas.
- A transactional outbox, if other services need capacity-change events.
- A least-privilege SQL login instead of `sa`, secrets from a vault, and TLS to SQL Server with real certificates.
- OAuth2 resource-server auth and per-client rate limiting.
