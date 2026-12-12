# OperationsPilot Project Context

Last reviewed: 2026-12-12

## Product and architecture

OperationsPilot is a Java 21 / Spring Boot 3.3.5 modular monolith with a React 18 / TypeScript frontend. It combines multi-seller commerce (catalog, cart, inventory, orders, payments, shipments, returns) with accounts payable (suppliers, purchase orders, invoice intake, AI extraction, validation, approvals, exports). PostgreSQL is the deployment database; local and test profiles use H2 in PostgreSQL mode. Flyway owns schema changes, with common migrations V1–V6 and a production-only repeatable seed-safety migration.

The frontend talks to REST endpoints under `/api/v1`. The backend uses Spring Data JPA, JWT access tokens, rotating refresh sessions, role checks, organization membership, tenant context, a transactional outbox, and scheduled workers. The API and UI share one user model across commerce and AP roles.

## Where to look

- `backend/src/main/java/com/operationspilot/identity`: login, memberships, refresh sessions, authorization.
- `backend/src/main/java/com/operationspilot/order`, `inventory`, `payment`, `fulfilment`, `returns`, `seller`: commerce lifecycle.
- `backend/src/main/java/com/operationspilot/document`, `invoice`, `ai`, `validation`, `purchaseorder`, `workflow`, `approval`, `export`: AP processing.
- `backend/src/main/resources/db/migration`: common schema and seed migrations; `db/migration-prod`: production-only migration.
- `frontend/src/api`, `context`, `pages`, `types`: API client, authentication state, screens, and API models.
- `docs/ARCHITECTURE.md`, `API_DOCUMENTATION.md`, `TESTING_AND_VERIFICATION.md`, `AI_EVALUATION.md`: subsystem references.
- `docs/PROJECT_AUDIT.md`: fixed findings and remaining risks from the current review.

## Main data flows

1. **Commerce:** customer cart → locked stock reservation → pending order/payment → payment confirmation → one shipment per seller → order delivered after all participating sellers deliver → return/refund.
2. **AP:** PDF upload → document record and private file → text extraction and AI extraction → arithmetic/duplicate validation → PO matching → default workflow routes to review or approval → optional export.
3. **Reliability:** business updates publish outbox events in the same transaction; scheduled workers dispatch outbox records and expire reservations. Workflow execution runs synchronously and persists execution/node state. The unused workflow job worker was removed; its legacy table is retained but untouched.

## Profiles and local commands

- `local` is the H2 interactive demo profile and enables seeded demo access.
- `postgres` is the default Docker Compose development profile. V3 SQL seed accounts remain active there.
- `prod` requires explicit secrets, enables secure cookies/proxy settings, disables guest/demo seeding, and applies the production repeatable migration that disables seeded commerce users/products. Run behind a TLS reverse proxy.
- Backend tests: `cd backend; .\mvnw.cmd test`
- Frontend tests: `cd frontend; npm.cmd test -- --run`
- Frontend typecheck/build: `cd frontend; npm.cmd run build`

## Current review state

The current fixes cover seller-scoped inventory/order/shipment data, payment/cancel and refund concurrency, multi-seller shipment state, seller-scoped returns/refunds, workflow routing/settings, membership-preserving refresh, PO update/receipt consistency, extraction confidence parsing, integration probe allowlisting, and bounded PDF decompression. See the audit for remaining deployment checks and supported-input limits.
