# Campaign Budget API Reference

Both local backends serve the same JSON API and share the same PostgreSQL database. Use `http://localhost:8081` or `http://localhost:8082` as the base URL. The local demo requires no authentication. All money values are whole US cents.

## Endpoints

Import the [OpenAPI 3.1 specification](../src/main/resources/static/openapi.yaml) into your API client. Both backends serve it at `/openapi.yaml`, including [backend 1](http://localhost:8081/openapi.yaml) and [backend 2](http://localhost:8082/openapi.yaml).

| Method | Path | Behavior |
| --- | --- | --- |
| GET | `/api/campaigns` | List all campaigns and their balances. |
| GET | `/api/campaigns/{id}` | Get the balances for one campaign, such as `camp-1`. |
| POST | `/api/reservations` | Reserve the full amount, record a decline, or replay an existing request. |
| GET | `/api/reservations` | List reservations, including declines. Add `?campaign_id=camp-1` to filter. A valid filter with no matches returns an empty array. |
| GET | `/api/reservations/{id}` | Get one reservation by its caller-supplied ID. |
| POST | `/api/reservations/{id}/capture` | Move the held amount from reserved to spent. |
| POST | `/api/reservations/{id}/release` | Return the held amount to the available balance. |
| GET | `/actuator/health` | Check application health. |
| GET | `/actuator/health/readiness` | Check whether the backend is ready to serve requests, including database connectivity. |

`GET /` opens the HTML operator dashboard.

## Campaign balances

`GET /api/campaigns/camp-1` returns a campaign object. `GET /api/campaigns` returns an array of the same objects.

```json
{
  "id": "camp-1",
  "name": "Coffee Launch",
  "budget_cents": 1000,
  "reserved_cents": 600,
  "spent_cents": 0,
  "available_cents": 400
}
```

Available budget equals the total budget minus reserved funds and spending.

## Reserve budget

Send `Content-Type: application/json` with `reservation_id`, `campaign_id`, and `amount_cents`. IDs are case-sensitive and accept 1–128 ASCII letters, digits, underscores, or hyphens. The amount must be a positive JSON integer through `9223372036854775807`. Decimal tokens such as `600.0` and strings such as `"600"` are rejected.

```sh
curl -sS http://localhost:8081/api/reservations \
  -H 'Content-Type: application/json' \
  -d '{"reservation_id":"demo-1","campaign_id":"camp-1","amount_cents":600}'
```

An approval returns HTTP 200 and starts in the `reserved` state. The reservation GET endpoints use the same response fields.

```json
{
  "reservation_id": "demo-1",
  "campaign_id": "camp-1",
  "amount_cents": 600,
  "outcome": "approved",
  "state": "reserved",
  "decline_reason": null
}
```

If the available budget is insufficient, the API returns HTTP 200 with `outcome` and `state` set to `declined` and `decline_reason` set to `insufficient_budget`. The recorded decline is permanent for that ID, even if funds become available later. Use a fresh ID for a new attempt.

Reusing an ID with the same campaign and amount returns the recorded outcome and current state without holding more funds. An approved reservation can therefore replay as `reserved`, `captured`, or `released`. Reusing an ID with a different amount or a different existing campaign returns HTTP 409. Malformed requests and unknown campaigns are rejected before checking the reservation ID and leave the ID unbound if it was unused.

## Capture or release

Both operations take the reservation ID in the path and require no request body. Use capture if the purchase succeeded or release if it was abandoned. The examples target different backends to show that either instance can handle the transition. To try both, create a separate reservation with ID `demo-2` before running the release example.

```sh
curl -sS -X POST http://localhost:8082/api/reservations/demo-1/capture
curl -sS -X POST http://localhost:8081/api/reservations/demo-2/release
```

An HTTP 200 response wraps the updated reservation. Repeating the same terminal operation returns `already_captured` or `already_released` without changing balances.

```json
{
  "result": "captured",
  "reservation": {
    "reservation_id": "demo-1",
    "campaign_id": "camp-1",
    "amount_cents": 600,
    "outcome": "approved",
    "state": "captured",
    "decline_reason": null
  }
}
```

| Current state | Capture | Release |
| --- | --- | --- |
| `reserved` | 200 `captured` | 200 `released` |
| `captured` | 200 `already_captured` | 409 `invalid_transition` |
| `released` | 409 `invalid_transition` | 200 `already_released` |
| `declined` | 409 `invalid_transition` | 409 `invalid_transition` |
| ID does not exist | 404 `reservation_not_found` | 404 `reservation_not_found` |

## Errors and retries

Application errors contain a machine-readable `code` and a human-readable `message`.

```json
{
  "code": "reservation_id_conflict",
  "message": "Reservation ID already belongs to different inputs."
}
```

| HTTP status | Code | Meaning |
| --- | --- | --- |
| 400 | `invalid_request` | Invalid JSON, ID, or amount. Correct the request. |
| 404 | `campaign_not_found` | The campaign does not exist. |
| 404 | `reservation_not_found` | No committed reservation exists for the ID at the time of lookup. |
| 409 | `reservation_id_conflict` | The ID already belongs to different business inputs. |
| 409 | `invalid_transition` | The reservation was declined or reached the opposite terminal state. |
| 503 | `temporary_storage_failure` | A temporary database failure prevented the operation from completing normally. |
| 503 | `outcome_unknown` | The database connection failed and the commit outcome may be unknown. |
| 500 | `unexpected_internal_error` | An unexpected server error occurred. |

After a timeout, lost response, or HTTP 503, retry the same endpoint with the same ID and inputs. Use bounded exponential backoff with jitter. A capture or release retry needs only the original reservation ID. Read the reservation with `GET /api/reservations/{id}` if you need to inspect the committed state.

The demo reset is an administrative command. Run `make reset` from the project directory to clear reservations and restore the original campaign balances.
