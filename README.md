# Campaign Budget Reservations

Reserve campaign budget in whole cents, then capture it as spend or release it back to the available balance. Two independent Spring Boot processes share one PostgreSQL database.

## Run locally

Docker with Compose v2 and free localhost ports 8081 and 8082 are required for the demo. The image uses Java 21 and Maven 3.9.11 to build Spring Boot 3.5.16. PostgreSQL runs on `postgres:17.9-alpine`. The host needs Java 21 for Maven commands and Python 3.9+ and Make for the acceptance commands.

```sh
docker compose up --build -d --wait
```

Open the operator dashboard at [localhost:8081](http://localhost:8081/) or [localhost:8082](http://localhost:8082/). Both instances serve the same API and show the same persisted data. The dashboard includes all four reservation states and can filter by campaign. The readiness endpoints are `/actuator/health` and `/actuator/health/readiness`.

| Campaign ID | Name | Budget (cents) |
| --- | --- | ---: |
| camp-1 | Coffee Launch | 1,000 |
| camp-2 | Weekend Shoes | 2,000 |
| camp-3 | Book Club | 500 |

Flyway creates the schema and seeds the campaigns once. The local demo password is built into the defaults. Use `.env.example` as a starting point if you want to set `BUDGET_DB_PASSWORD` before the first launch. PostgreSQL is accessible only on the Compose network. `docker compose down` stops the stack and preserves the volume.

### Generate random campaigns

Choose **Generate campaigns** on the dashboard. Enter a starting suffix, an inclusive budget range in positive whole cents, and the number of campaigns to create (1–1,000). The generator creates IDs such as `camp-4`, skips existing IDs without changing them, and continues until it creates the requested count. Generated campaigns start with nothing spent or reserved.

### Submit random reservations

Choose **Random reservations** on the dashboard. Enter a campaign suffix range, an amount range in positive whole cents, and a request limit (1–1,000). The page chooses a random count from 1 through the limit and sends requests to both configured backend ports in alternating order. For a one-request run it chooses one backend at random. Each attempt uses a fresh reservation ID. Missing campaigns show up in the results as `campaign_not_found`. Each approval places a real hold in the local demo database.

### Reset the demo

```sh
make reset
```

After the first startup has completed, this command stops both backends, clears application data and restores the three campaigns in a single transaction, then starts both backends and waits for readiness. It targets the Compose database and verifies the database and role before truncating. Discard old request IDs after a reset.

## API

Import the [OpenAPI 3.1 specification](src/main/resources/static/openapi.yaml) into your API client. Both backends serve it at `/openapi.yaml`, including [backend 1](http://localhost:8081/openapi.yaml) and [backend 2](http://localhost:8082/openapi.yaml).

The [API reference](docs/api-reference.md) includes request and response examples, state transitions, and retry behavior.

| Method | Path | Response |
| --- | --- | --- |
| POST | `/api/reservations` | Reservation, including a persisted business decline |
| POST | `/api/reservations/{id}/capture` | Transition result and reservation |
| POST | `/api/reservations/{id}/release` | Transition result and reservation |
| GET | `/api/campaigns` | All campaign balances |
| GET | `/api/campaigns/{id}` | Campaign balance |
| GET | `/api/reservations` | Reservations, optionally filtered by `campaign_id` |
| GET | `/api/reservations/{id}` | Reservation by ID |

```sh
curl -sS -X POST http://localhost:8081/api/reservations \
  -H 'Content-Type: application/json' \
  -d '{"reservation_id":"r1","campaign_id":"camp-1","amount_cents":600}'
curl -sS -X POST http://localhost:8082/api/reservations/r1/capture

curl -sS -X POST http://localhost:8082/api/reservations \
  -H 'Content-Type: application/json' \
  -d '{"reservation_id":"r2","campaign_id":"camp-1","amount_cents":200}'
curl -sS -X POST http://localhost:8081/api/reservations/r2/release

curl -sS http://localhost:8081/api/campaigns
curl -sS 'http://localhost:8082/api/reservations?campaign_id=camp-1'
```

Example reserve response (HTTP 200):

```json
{"reservation_id":"r1","campaign_id":"camp-1","amount_cents":600,"state":"reserved","decline_reason":null,"outcome":"approved"}
```

For insufficient funds, both `state` and `outcome` are `declined` and `decline_reason` is `insufficient_budget`. Capture and release wrap the same reservation shape in `{"result":"captured","reservation":{...}}`, with result values `captured`, `released`, `already_captured`, and `already_released`. Campaign responses include `id`, `name`, `budget_cents`, `reserved_cents`, `spent_cents`, and `available_cents`.

IDs accept 1–128 ASCII letters, digits, underscores, and hyphens. They are case-sensitive. Amounts accept integer JSON tokens from 1 through 9,223,372,036,854,775,807. Request validation and campaign lookup take precedence over checking whether the reservation ID has been used. A valid retry with the same campaign and amount returns the current state. A declined reservation stays declined after funds become available.

Errors have the shape `{"code":"reservation_id_conflict","message":"Reservation ID already belongs to different inputs."}`.

| HTTP status | Codes |
| --- | --- |
| 400 | `invalid_request` |
| 404 | `campaign_not_found`, `reservation_not_found` |
| 409 | `reservation_id_conflict`, `invalid_transition` |
| 503 | `temporary_storage_failure`, `outcome_unknown` |
| 500 | `unexpected_internal_error` |

On a timeout, connection failure, or uncertain commit, retry the same operation with the same ID and inputs, using bounded exponential backoff and jitter. A transition on a reservation whose creation is still uncommitted may return 404.

## Verify

```sh
./mvnw test
./mvnw verify -Pintegration
make test-concurrency
make test-durability
make test-e2e
```

The integration profile uses a dedicated PostgreSQL Testcontainers database, tests the HTTP endpoints, and uses database triggers to force rollbacks after the first write in each transaction. It also tests a real PostgreSQL lock timeout and checks the operator HTML.

The acceptance harness uses a separate Compose project named `budget-acceptance`, a disposable volume, and ports 18081 and 18082. Run one acceptance command at a time. The harness runs all 11 concurrency scenarios from the plan and checks persisted records and campaign totals on an independent PostgreSQL connection. In the two-hold race it also verifies both named backend sessions are blocked in PostgreSQL before releasing the test lock. The durability test discards a committed response, restarts both backends, and checks cross-backend replay and unchanged persisted balances before releasing the hold and retrying the decline.

## Transaction design and limits

```mermaid
flowchart LR
    Operator --> A["Spring Boot · 8081"]
    Harness --> A
    Harness --> B["Spring Boot · 8082"]
    A --> DB[(PostgreSQL)]
    B --> DB
    DB --- V[Persistent volume]
```

Each write uses one READ COMMITTED transaction. It locks the campaign before checking budget or changing a reservation state. PostgreSQL's global reservation primary key decides cross-campaign ID races. The losing insert has no balance effect and reads the winning record in a fresh statement. State changes re-read the reservation after the campaign lock and update both tables before commit. The operator view reads balances and reservations in a single REPEATABLE READ snapshot.

PostgreSQL's normal durable commit settings and a named volume preserve acknowledged outcomes across backend restarts. A failure before commit rolls back both writes. A lost response after commit can be replayed safely. Campaign locks serialize writes to a hot campaign. Different campaigns can proceed independently, except when competing for the same global reservation ID.

The demo is localhost-only and has no authentication, campaign editing, expiry, partial operations, or external integrations. It runs a single database with local storage. High availability, backup, and permanent disk loss recovery are outside the demo scope.

See [decision notes](docs/decision-notes.md) and [AI work log](docs/ai-work-log.md) for interview preparation.
