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

### New versions without lost requests
A deployment starts each new pod before it stops an old one, so the number of copies never drops. Stopping a pod is
the harder part: Kubernetes only keeps *new* connections away from it. Clients go on using the ones they have open, and
Tomcat drops requests on those as soon as its graceful shutdown begins. So a stopping replica first keeps answering for
10 seconds with `Connection: close`, which moves its clients to other replicas (`ConnectionDraining`).

`scripts/test-rolling-update.sh` replaces every copy at 200 requests per second and fails if one gets lost. Over six runs
of 22,000 requests each, the usual `preStop` pause with graceful shutdown lost 13 of them, and this way none.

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

![The dashboard during a five-minute load test](docs/dashboard.png)

*Five minutes of `load/booking-load.js`. Holds expired after one minute in this run, so that expiry shows up too.*

**Kubernetes:** turn on Kubernetes in Docker Desktop, then run `./scripts/deploy-local.ps1` followed by
`kubectl -n parcel-slots port-forward service/parcel-slot-service 8080:80`.

## CI/CD

- **GitHub Actions** (`.github/workflows/ci.yml`): unit and integration tests, image build, deploy to a
  throwaway kind cluster with a smoke test, then publish the image to GHCR from `main`.
- **Jenkins** (`Jenkinsfile`): start it with `docker compose --profile ci up -d --build jenkins`, open
  http://localhost:8081 and finish the setup wizard. Then create a Pipeline job from SCM with Git URL
  `file:///workspace/parcel-slot-service` and branch `*/main`. To deploy as well, let one normal build finish, run
  `./scripts/deploy-local.ps1` once, and add a `kubeconfig` secret-file credential. Its server must be
  `https://kubernetes.docker.internal:6443`, because 127.0.0.1 is Jenkins itself there. Then build with `DEPLOY` ticked.
- **System tests** (`.github/workflows/system-tests.yml`): the parts above that `ci.yml` leaves out, run for real
  when they change. They replace every copy of the app under traffic, put it through a rush hour in Kubernetes, build
  and deploy it from Jenkins, and check that every panel of the dashboard has data and that the logs can be searched.

## Load test

`load/booking-load.js` mixes 200 availability reads per second with 20 checkouts per second. After placing a hold,
shoppers pay, pay and cancel, give up, or just leave, and some send the same request twice:

```bash
docker run --rm -i --network parcel-slots_default -e BASE_URL=http://app:8080 grafana/k6:2.3.0 run - < load/booking-load.js
```

Five minutes of it on a 4-CPU GitHub machine, which also ran the databases, came to 75,024 requests with none failed
and a p95 of 3 ms. `scripts/check-capacity.sql` then found no overbooked slot, and every reserved unit belonged to
exactly one hold or booking.

`scripts/test-autoscaling.py` puts the app in Kubernetes through a rush hour, with a new version going out in the
middle of it. It needs metrics-server in the cluster. One run on a 4-CPU GitHub machine, which also ran the databases
and the load generator:

| phase | requests per second | copies | median | p95 | failed | not sent |
|---|---|---|---|---|---|---|
| quiet | 51 | 2 to 3 | 2.3 ms | 10.4 ms | 0 | 7 |
| ramp | 536 | 3 to 5 | 2.1 ms | 111.4 ms | 0 | 671 |
| rush | 1025 | 5 to 6 | 1.3 ms | 11.3 ms | 0 | 139 |
| deploy | 1010 | 6 to 6 | 14.9 ms | 151.7 ms | 0 | 2790 |
| quiet-again | 51 | 6 to 2 | 1.6 ms | 3.5 ms | 0 | 0 |

*Not sent* counts shoppers that k6 had to skip because the app answered too slowly at that moment. The deployment is the
hardest part, because six new copies start on the same four CPUs. Over seven runs, its p95 was between 105 and 294 ms.

These tests found two mistakes, which are fixed now. `deployment.yaml` asked for 2 copies, so deploying during the rush
cut the app from 6 copies to 2. And a stopping copy could lose a request, which happened to 2 of 456,801 in one run.

## Next steps

- Compare expiry against the database clock (`SYSUTCDATETIME()`) to remove clock skew between replicas.
- A transactional outbox, if other services need capacity-change events.
- A least-privilege SQL login instead of `sa`, secrets from a vault, and TLS to SQL Server with real certificates.
- OAuth2 resource-server auth and per-client rate limiting.
