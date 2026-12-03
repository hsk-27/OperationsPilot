# Testing & Verification Strategy

OperationsPilot validates business logic, database schema parity, concurrency safety, security access controls, and frontend builds through automated test suites across backend and frontend workspaces.

---

## 1. Backend Verification (`backend/`)
- **Profile:** `test` (H2 PostgreSQL compatibility mode with Flyway `V1`–`V3` migrations enabled and Hibernate `ddl-auto: validate`).
- **Execution Command:**
  ```bash
  cd backend
  ./mvnw.cmd clean test
  ```
- **Coverage Scope:**
  - **Concurrency & Locking:** `ConcurrentCheckoutIntegrationTest`, `HighConcurrencyLoadTest` (verifying pessimistic sorted SKU locking prevents overselling and deadlocks under multi-threaded checkout contention).
  - **Full Spring Boot Integration:** `FullCommerceIntegrationTest` (Actuator health, seeded auth login, catalog query, cart lifecycle, idempotent checkout & replay, Sidekick chat).
  - **End-to-End Business Pipelines:** `EndToEndCommerceWorkflowTest` (cart -> checkout -> payment -> shipment -> return -> restock -> refund) and `EndToEndOperationalPipelineTest` (invoice upload -> AI extraction -> validation -> PO matching -> DAG workflow execution -> human approval -> export & audit trail).
  - **Shared Procurement & Warehouse Receipt:** `PurchaseOrderServiceTest` verifies PO creation tax/total calculations, duplicate PO protection, status updates, and `receivePurchaseOrder` warehouse SKU restock integration.
  - **Security & Auth:** `AuthServiceTest`, `SecurityAccessControlIntegrationTest`, `GlobalExceptionHandlerTest` (BOLA ownership enforcement, refresh token replay revocation, RFC 7807 `ProblemDetail` mapping).

---

## 2. Frontend Verification (`frontend/`)
- **Type Check & Production Bundle:**
  ```bash
  cd frontend
  npm run build
  ```
- **Component & Routing Unit Tests:**
  ```bash
  cd frontend
  npm test
  ```
