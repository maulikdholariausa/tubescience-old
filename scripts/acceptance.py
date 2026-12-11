#!/usr/bin/env python3
"""Exercise two Compose backends against a private PostgreSQL volume."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
import json
import os
from pathlib import Path
import select
import subprocess
from threading import Barrier
import time
from urllib.error import HTTPError
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[1]
# Fixed, separate localhost ports make the acceptance stack easy to identify.
PORTS = (18081, 18082)
DOCKER_ENV = {**os.environ, "BUDGET_PORT_1": str(PORTS[0]), "BUDGET_PORT_2": str(PORTS[1])}
COMPOSE = ["docker", "compose", "-p", "budget-acceptance"]
PSQL = [*COMPOSE, "exec", "-T", "postgres", "psql", "-XAtq", "-v", "ON_ERROR_STOP=1",
        "-U", "budget", "-d", "budget"]
SEED = {"camp-1": 1000, "camp-2": 2000, "camp-3": 500}


def compose(*args):
    subprocess.run([*COMPOSE, *args], cwd=ROOT, env=DOCKER_ENV, check=True, timeout=600)


def db(sql):
    return subprocess.run(PSQL, input=sql, text=True, stdout=subprocess.PIPE, cwd=ROOT,
                          env=DOCKER_ENV, check=True, timeout=20).stdout.strip()


def reset():
    # This stack is private to the harness and has no outstanding traffic here.
    db((ROOT / "scripts/reset.sql").read_text())
    snapshot({})


def call(backend, path, method="GET", payload=None):
    data = json.dumps(payload).encode() if payload is not None else None
    request = Request(f"http://127.0.0.1:{PORTS[backend]}{path}", data, method=method,
                      headers={"Content-Type": "application/json"} if data else {})
    start = time.monotonic()
    try:
        response = urlopen(request, timeout=22)
    except HTTPError as error:
        response = error
    with response:
        body = json.load(response)
        print(f"{PORTS[backend]} {method} {path} {payload or ''} {start:.3f}–"
              f"{time.monotonic():.3f} {response.status} {body}", flush=True)
        return response.status, body


def reserve(backend, rid, amount, campaign="camp-1"):
    return call(backend, "/api/reservations", "POST",
                {"reservation_id": rid, "campaign_id": campaign, "amount_cents": amount})


def settle(backend, rid, action):
    return call(backend, f"/api/reservations/{rid}/{action}", "POST")


def expected_record(rid, amount, state, campaign="camp-1"):
    declined = state == "declined"
    return {"reservation_id": rid, "campaign_id": campaign, "amount_cents": amount,
            "state": state, "outcome": "declined" if declined else "approved",
            "decline_reason": "insufficient_budget" if declined else None}


def check_reserve(response, rid, amount, state, campaign="camp-1"):
    assert response == (200, expected_record(rid, amount, state, campaign)), response
    return campaign, amount, state


def check_transition(response, rid, amount, state, result, campaign="camp-1"):
    assert response == (200, {"result": result,
                             "reservation": expected_record(rid, amount, state, campaign)}), response


def check_error(response, expected_status, code):
    status, body = response
    assert status == expected_status and body["code"] == code and body["message"], response


def snapshot(expected):
    rows = db("""
        BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
        SELECT json_build_array(id, budget_cents, reserved_cents, spent_cents,
                                budget_cents-reserved_cents-spent_cents)
        FROM campaigns ORDER BY id;
        SELECT json_build_array(id, campaign_id, amount_cents, state, decline_reason)
        FROM reservations ORDER BY id;
        COMMIT;
    """).splitlines()
    balances, records = {}, {}
    for row in map(json.loads, rows):
        if isinstance(row[1], int):
            cid, budget, reserved, spent, available = row
            balances[cid] = (budget, reserved, spent, available)
        else:
            rid, cid, amount, state, reason = row
            assert reason == ("insufficient_budget" if state == "declined" else None), row
            records[rid] = (cid, amount, state)
    assert records == expected, (records, expected)
    assert set(balances) == set(SEED), balances
    for cid, (budget, reserved, spent, available) in balances.items():
        assert budget == SEED[cid]
        assert reserved == sum(a for c, a, s in records.values() if c == cid and s == "reserved")
        assert spent == sum(a for c, a, s in records.values() if c == cid and s == "captured")
        assert min(reserved, spent, available) >= 0 and budget == reserved + spent + available
    return balances, records


@contextmanager
def row_lock():
    with subprocess.Popen(PSQL, cwd=ROOT, env=DOCKER_ENV, stdin=subprocess.PIPE,
                          stdout=subprocess.PIPE) as proc:
        proc.stdin.write(b"BEGIN; SELECT id FROM campaigns WHERE id='camp-1' FOR UPDATE;\n")
        proc.stdin.flush()
        try:
            readable, _, _ = select.select([proc.stdout], [], [], 5)
            assert readable and proc.stdout.readline().strip() == b"camp-1", "could not lock campaign"
            yield
        finally:
            proc.communicate(b"ROLLBACK;\n", timeout=5)
            assert proc.returncode == 0


def verify_blocked():
    deadline = time.monotonic() + 8
    while time.monotonic() < deadline:
        names = db("""
            SELECT DISTINCT application_name FROM pg_stat_activity
            WHERE application_name IN ('budget-backend-1', 'budget-backend-2')
              AND cardinality(pg_blocking_pids(pid)) > 0 ORDER BY application_name;
        """)
        if names.splitlines() == ["budget-backend-1", "budget-backend-2"]:
            print("Verified PostgreSQL lock wait in both backend sessions", flush=True)
            return
        time.sleep(0.05)
    raise AssertionError("both backends did not block on PostgreSQL locks")


def race(*jobs, blocked=False):
    gate = Barrier(len(jobs) + 1)

    def start(job):
        gate.wait(timeout=5)
        return job()

    with ThreadPoolExecutor(max_workers=len(jobs)) as pool:
        futures = [pool.submit(start, job) for job in jobs]
        if blocked:
            with row_lock():
                gate.wait(timeout=5)
                verify_blocked()
        else:
            gate.wait(timeout=5)
        return [future.result(timeout=23) for future in futures]


def concurrency():
    print("C1: competing batch and replay")
    reset()
    results = race(*(lambda i=i: reserve(i % 2, f"batch-{i}", 100) for i in range(20)))
    expected = {}
    for i, response in enumerate(results):
        state = response[1]["state"]
        assert state in {"reserved", "declined"}
        rid = f"batch-{i}"
        expected[rid] = check_reserve(response, rid, 100, state)
    assert sum(s == "reserved" for _, _, s in expected.values()) == 10
    before = snapshot(expected)
    for i, original in enumerate(results):
        assert reserve(1 - i % 2, f"batch-{i}", 100) == original
    assert snapshot(expected) == before

    print("C2: two competing holds, with proven lock overlap")
    reset()
    results = race(lambda: reserve(0, "one", 700), lambda: reserve(1, "two", 700), blocked=True)
    states = [body["state"] for _, body in results]
    assert sorted(states) == ["declined", "reserved"]
    snapshot({rid: check_reserve(result, rid, 700, state)
              for rid, result, state in zip(("one", "two"), results, states)})

    print("C3–C6: global ID replay and conflicts")
    cases = [
        (600, "camp-1", 600, "camp-1", "reserved"),
        (400, "camp-1", 600, "camp-1", None),
        (400, "camp-1", 600, "camp-2", None),
        (1100, "camp-1", 1100, "camp-1", "declined"),
    ]
    for a, ca, b, cb, replay_state in cases:
        reset()
        results = race(lambda: reserve(0, "same", a, ca), lambda: reserve(1, "same", b, cb))
        expected = {}
        for response, amount, cid in zip(results, (a, b), (ca, cb)):
            if replay_state is None and response[0] == 409:
                check_error(response, 409, "reservation_id_conflict")
            else:
                expected["same"] = check_reserve(response, "same", amount, replay_state or "reserved", cid)
        assert sorted(status for status, _ in results) == ([200, 200] if replay_state else [200, 409])
        snapshot(expected)

    print("C7–C9: repeated and opposing transitions")
    for left, right in (("capture", "capture"), ("release", "release"), ("capture", "release")):
        reset()
        snapshot({"held": check_reserve(reserve(0, "held", 600), "held", 600, "reserved")})
        results = race(lambda: settle(0, "held", left), lambda: settle(1, "held", right))
        if left == right:
            state = left + "d"
            assert sorted(body["result"] for _, body in results) == ["already_" + state, state]
            for response in results:
                check_transition(response, "held", 600, state, response[1]["result"])
        else:
            assert sorted(status for status, _ in results) == [200, 409]
            for response, action in zip(results, (left, right)):
                if response[0] == 200:
                    state = action + "d"
                    check_transition(response, "held", 600, state, state)
                else:
                    check_error(response, 409, "invalid_transition")
        snapshot({"held": ("camp-1", 600, state)})

    print("C10: reserve racing a release")
    reset()
    snapshot({"full": check_reserve(reserve(0, "full", 1000), "full", 1000, "reserved")})
    new, old = race(lambda: reserve(0, "new", 600), lambda: settle(1, "full", "release"))
    check_transition(old, "full", 1000, "released", "released")
    state = new[1]["state"]
    assert state in {"reserved", "declined"}
    expected = {"full": ("camp-1", 1000, "released"),
                "new": check_reserve(new, "new", 600, state)}
    snapshot(expected)
    assert reserve(1, "new", 600) == new
    snapshot(expected)

    print("C11: independent campaigns")
    reset()
    a, b = race(lambda: reserve(0, "coffee", 1000),
                lambda: reserve(1, "shoes", 2000, "camp-2"))
    snapshot({"coffee": check_reserve(a, "coffee", 1000, "reserved"),
              "shoes": check_reserve(b, "shoes", 2000, "reserved", "camp-2")})


def durability():
    reset()
    # Drain and discard the committed response body, simulating loss to the caller.
    payload = json.dumps({"reservation_id": "lost", "campaign_id": "camp-1",
                          "amount_cents": 600}).encode()
    request = Request(f"http://127.0.0.1:{PORTS[0]}/api/reservations", payload,
                      {"Content-Type": "application/json"})
    with urlopen(request, timeout=22) as response:
        assert response.status == 200
        response.read()
    expected = {"lost": ("camp-1", 600, "reserved")}
    snapshot(expected)
    expected["decline"] = check_reserve(reserve(0, "decline", 500), "decline", 500, "declined")
    snapshot(expected)
    for rid, action in (("charge", "capture"), ("return", "release")):
        expected[rid] = check_reserve(reserve(0, rid, 200, "camp-2"), rid, 200, "reserved", "camp-2")
        snapshot(expected)
        state = action + "d"
        check_transition(settle(0, rid, action), rid, 200, state, state, "camp-2")
        expected[rid] = ("camp-2", 200, state)
        snapshot(expected)

    before = snapshot(expected)
    compose("restart", "backend-1", "backend-2")
    compose("up", "-d", "--wait", "--wait-timeout", "90", "backend-1", "backend-2")
    for rid, (cid, amount, state) in expected.items():
        check_reserve(reserve(1, rid, amount, cid), rid, amount, state, cid)
        assert snapshot(expected) == before
    check_error(reserve(1, "lost", 601), 409, "reservation_id_conflict")
    assert snapshot(expected) == before
    check_transition(settle(1, "lost", "release"), "lost", 600, "released", "released")
    expected["lost"] = ("camp-1", 600, "released")
    snapshot(expected)
    check_reserve(reserve(1, "decline", 500), "decline", 500, "declined")
    snapshot(expected)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("suite", choices=["concurrency", "durability", "all"])
    suite = parser.parse_args().suite
    if subprocess.check_output([*COMPOSE, "ps", "-aq"], cwd=ROOT, env=DOCKER_ENV, text=True).strip():
        parser.error("the budget-acceptance Compose stack already exists; stop that run first")
    try:
        compose("up", "--build", "-d", "--wait", "--wait-timeout", "90")
        for backend in (0, 1):
            assert call(backend, "/actuator/health/readiness") == (200, {"status": "UP"})
        if suite in ("concurrency", "all"):
            concurrency()
        if suite in ("durability", "all"):
            durability()
        print("Acceptance suite passed")
    finally:
        compose("down", "--volumes")


if __name__ == "__main__":
    main()
