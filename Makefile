# Makefile - top-level entry points for the Payments Resiliency Simulator (SPEC.md/PLAN.md Phase 10).
# `make demo` is the one-command path a reviewer runs to see the whole system working.

.PHONY: demo build down logs test clean

# demo: seed secrets (idempotent - safe to rerun), build images sequentially, start everything and
# wait for every healthcheck to pass, then run a load-test burst to prove it's actually working.
demo: build
	docker compose up -d --wait
	./load-test.sh

# build: builds the 3 custom service images ONE AT A TIME, not via `docker compose build`'s default
# concurrent behavior - building all 3 in parallel was found during Phase 9 to exhaust a
# resource-constrained Docker Desktop VM's memory/swap and stall for many minutes. merchant-api's
# two regions share one Dockerfile/image, so the second build is a near-instant cache hit.
build:
	./scripts/seed-secrets.sh
	docker compose build merchant-api-region-a
	docker compose build merchant-api-region-b
	docker compose build payment-network-authorizer
	docker compose build network-clearing-processor

# down: stop and remove all containers (and the network), leaving images and .env untouched so the
# next `make demo` doesn't need to rebuild or regenerate secrets.
down:
	docker compose down

# logs: tail every service's logs together, interleaved - the fastest way to watch a chaos.sh
# scenario play out live across services.
logs:
	docker compose logs -f

# test: run the full Gradle test suite (all 3 services) - independent of Docker entirely.
test:
	./gradlew test

# clean: full reset - stop containers, remove locally-built images and volumes, and clear Gradle's
# build output. Does NOT remove .env (the generated secrets survive a clean, matching Phase 9's
# "generated once" requirement) - delete .env by hand if a genuinely fresh credential set is wanted.
clean:
	docker compose down --rmi local --volumes
	./gradlew clean
