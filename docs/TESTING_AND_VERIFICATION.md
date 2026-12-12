# Testing & Verification Strategy

OperationsPilot validates business logic, database schema parity, concurrency safety, security access controls, and frontend builds through automated test suites across backend and frontend workspaces.

---

## 1. Backend Verification (`backend/`)
- **Profile:** `test` (H2 PostgreSQL compatibility mode with common Flyway `V1`–`V6` migrations enabled and Hibernate `ddl-auto: validate`; the production repeatable migration is separately exercised in `ProductionMigrationTest`).
- **Execution Command:**
  ```bash
  cd backend
  ./mvnw.cmd clean test
  ```
- **Coverage Scope:**
  - **Concurrency & Locking:** `ConcurrentCheckoutIntegrationTest`, `HighConcurrencyLoadTest` (verifying pessimistic sorted SKU locking prevents overselling and deadlocks under multi-threaded checkout contention).
  - **Full Spring Boot Integration:** `FullCommerceIntegrationTest` (Actuator health, seeded auth login, catalog query, cart lifecycle, idempotent checkout & replay, Sidekick chat).
  - **End-to-End Business Pipelines:** `EndToEndCommerceWorkflowTest` (cart -> checkout -> payment -> shipment -> return -> restock -> refund), `EndToEndOperationalPipelineTest` (invoice upload -> AI extraction -> validation -> PO matching -> DAG workflow execution -> human approval -> export & audit trail), and `OperationsPilotEndToEndScenariosTest` (full-stack Spring Boot `@SpringBootTest` + `MockMvc` across Scenarios A–H covering AP happy-path, manual review resume, rejection export block, retry attempt history, commerce returns, PO SKU validation, multi-tenant & platform-admin isolation, RBAC, and `ProdSecurityValidator`).
  - **Shared Procurement & Warehouse Receipt:** `PurchaseOrderServiceTest` verifies PO creation tax/total calculations, duplicate PO protection, status updates, and `receivePurchaseOrder` warehouse SKU restock integration.
  - **Security, Auth, CSRF & Secret Encryption:** `AuthServiceTest`, `SecurityHardeningTest`, `SecurityAccessControlIntegrationTest`, `SecurityHardeningIntegrationTest`, `IntegrationSecretCipherTest`, `AdminSettingsServiceTest`, `GlobalExceptionHandlerTest` (BOLA ownership enforcement, JWT issuer/key validation, pessimistic refresh rotation & replay revocation, CSRF header/origin checks on cookie endpoints, AES-256-GCM integration secret lifecycle, rate limiting across auth/refresh/probe endpoints, and `ProdSecurityValidator`).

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
