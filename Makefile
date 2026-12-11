.PHONY: reset test-concurrency test-durability test-e2e

reset:
	docker compose stop backend-1 backend-2
	docker compose exec -T postgres psql -X -v ON_ERROR_STOP=1 -U budget -d budget < scripts/reset.sql
	docker compose up -d --wait --wait-timeout 90 backend-1 backend-2

test-concurrency:
	python3 scripts/acceptance.py concurrency

test-durability:
	python3 scripts/acceptance.py durability

test-e2e:
	python3 scripts/acceptance.py all
