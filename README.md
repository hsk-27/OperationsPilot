# OperationsPilot

Enterprise Commerce, Warehouse Inventory & Accounts Payable Automation Platform built with **Java 21**, **Spring Boot 3.3.5**, **PostgreSQL / Flyway**, and **React 18 + TypeScript**.

---

## Platform Capabilities

### 1. Multi-Vendor Commerce, Orders & Warehouse Inventory
- **Catalog & Categories:** Searchable product catalog with category filtering, price-range queries, seller store ownership controls, and SKU-level stock visibility.
- **Cart & Idempotent Checkout:** Persistent shopping carts, atomic pessimistic-locked inventory reservations (`ORDER BY sku ASC` lock acquisition to prevent deadlocks), reservation expiry recovery, and `Idempotency-Key` checkout protection.
- **Payment Orchestration & Reconciliation:** Pessimistically locked single-payment checkout confirmation, signature-verified `POST /api/v1/payments/webhooks` (`payment.succeeded` / `payment.failed`) with HMAC-SHA256 validation, transactional outbox publishing, and scheduled stale-payment reconciliation.
- **Production Safety & Local Simulation Boundaries:** Production (`prod`) startup fails fast at initialization via `ProdSecurityValidator` if default or placeholder `DB_PASSWORD`, `JWT_SECRET`, `PAYMENT_WEBHOOK_SECRET`, or `INTEGRATION_ENCRYPTION_KEY` values remain configured, and disables demo seeding (`DEMO_SEED_ENABLED=false`) and guest login (`GUEST_LOGIN_ENABLED=false`). The local profile and default Compose `postgres` profile are development/demo setups; deploy with the `prod` profile behind TLS. External ERP integration credentials are encrypted at rest with AES-256-GCM (`IntegrationSecretCipher`); connectivity probes require an exact deployment host allowlist (`INTEGRATION_PROBE_ALLOWED_HOSTS`) and HTTPS when credentials are present. Browser access tokens live strictly in memory paired with `HttpOnly; SameSite=Strict` refresh cookies and single-flight CSRF-checked rotation, and `ERP_SIMULATOR` / `MockAiProvider` are explicitly marked as simulated in local/test configurations.
- **Fulfilment & Returns Lifecycle:** Carrier shipment dispatch, delivery confirmation, customer return requests, seller inspection/restock policy decisions (`RESTOCK`, `QUARANTINE`, `SCRAP`), and balance-checked refunds.
- **Inventory Audit Ledger:** Real-time on-hand/reserved/available stock tracking, low-stock threshold alerts, manual stock adjustments, and SKU movement audit logs.
- **Sidekick Operations Assistant:** Conversational assistant routing persona-aware queries (`CUSTOMER`, `SELLER`, `ADMIN`, `OWNER`, guest) to live catalog, stock, and order telemetry.

### 2. Procurement, Accounts Payable & Workflow Automation
- **Supplier & Purchase Order Management:** Supplier lifecycle management and shared purchase orders (`purchase_orders` / `purchase_order_lines`) supporting optional SKU mapping so receiving a PO (`POST /api/v1/purchase-orders/{id}/receive`) automatically restocks warehouse SKU inventory.
- **Document Intake & AI Invoice Extraction:** PDF ingestion with magic-byte verification and a stored SHA-256 content fingerprint, paired with structured extraction (`GeminiAiProvider` and deterministic `MockAiProvider`) capturing field-level confidence scores, evidence snippets, token usage, latency, and estimated cost.
- **Deterministic Financial Validation & PO Matching:** Multi-rule arithmetic checks (subtotal + tax = total, line-item consistency, date ordering, duplicate-invoice detection within configurable windows) and configurable 2-way/3-way PO tolerance matching.
- **DAG Workflow Engine & Human Approvals:** Node-based execution graphs (`START`, `AI_EXTRACTION`, `VALIDATION`, `PO_MATCHING`, `CONDITION`, `APPROVAL`, `MANUAL_REVIEW`, `NOTIFICATION`, `EXPORT`, `END`) supporting pause/resume semantics, conditional branching, retries, and node-level execution logs.
- **Accounting Exports, Audit & Notifications:** Idempotent CSV, JSON, and ERP simulator exports, dual transactional audit logging (`audit_logs` + tenant-scoped `audit_events` + `outbox_events`), and persisted in-app notifications with unread counters.

---

## Architecture & Module Map

| Layer | Technology / Modules |
| :--- | :--- |
| **Backend (`backend/`)** | Java 21, Spring Boot 3.3.5, Spring Data JPA, Hibernate 6 (`ddl-auto: validate`), Flyway (`V1`–`V6`, plus a production-only repeatable seed-safety migration), Spring Security JWT + RBAC (`OWNER`, `ADMIN`, `OPERATOR`, `APPROVER`, `VIEWER`, `SELLER`, `CUSTOMER`), AES-256-GCM integration secret encryption, rate limiting (`RateLimitingFilter`), Micrometer + Prometheus |
| **Unified Core Packages (`com.operationspilot.*`)** | `identity`, `organization`, `outbox`, `audit`, `notification`, `common` |
| **Commerce Packages** | `catalog`, `cart`, `inventory`, `order`, `payment`, `fulfilment`, `returns`, `seller`, `reporting`, `chat` |
| **AP & Procurement Packages** | `supplier`, `purchaseorder`, `document`, `ai`, `invoice`, `validation`, `workflow`, `approval`, `export`, `analytics`, `admin` |
| **Frontend (`frontend/`)** | React 18, TypeScript, Vite, TailwindCSS, TanStack Query, React Router, Lucide Icons, Vitest + React Testing Library |

---

## Quick Start

### Option A: One-Click Local Development (H2 PostgreSQL-Compatible In-Memory DB)
**Windows PowerShell:**
```powershell
.\start.ps1
```
**Windows Command Prompt:**
```cmd
start.bat
```
Or start services manually in two terminals:
```bash
# Terminal 1: Backend API on http://localhost:8080
cd backend
./mvnw.cmd spring-boot:run

# Terminal 2: Frontend SPA on http://localhost:5173
cd frontend
npm run dev
```
Interactive API documentation is available at `http://localhost:8080/swagger-ui.html`.

### Option B: Docker Compose (PostgreSQL 16 + Backend + Nginx Frontend)
```bash
cp .env.example .env
# Populate DB_PASSWORD, JWT_SECRET, INTEGRATION_ENCRYPTION_KEY, and PAYMENT_WEBHOOK_SECRET in .env
docker compose up -d --build

# Stop all containers when idle so zero background RAM is consumed:
docker compose down
```
All Compose services use `restart: "no"` with hard laptop-safe memory and CPU caps (`postgres: 256m`, `backend: 512m` with `-XX:+UseSerialGC -Xmx320m`, `frontend: 64m` = 832 MB max active, 0 MB idle when stopped). On Windows/WSL2, closing Docker Desktop or running `docker compose down` + `wsl --shutdown` releases container/VM RAM completely.
The Nginx frontend is served on `http://localhost:80` and proxies `/api/` traffic (up to 15 MB uploads) to `http://backend:8080/api/`. Note: Initial repository commit `5f74625` included sample development templates/seed SQL; always generate unique non-default secrets before deploying externally.
The supplied `.env.example` selects the `postgres` development profile and V3 seeds demo accounts. For production, set `SPRING_PROFILES_ACTIVE=prod`, use TLS at the reverse proxy, and supply the required secure cookie/proxy settings; the production-only repeatable migration disables seeded commerce accounts and products.

---

## Local and Compose Demo Accounts (`Password123!`)

These accounts are for local and default Compose development only. They are disabled by the `prod` profile migration.

| Role | Email | Primary Domain Focus |
| :--- | :--- | :--- |
| `OWNER` | `admin@opspilot.io` | Multi-tenant admin, AP workflows, procurement & warehouse oversight |
| `APPROVER` | `approver@opspilot.io` | Human approval inbox, escalations & decision audits |
| `OPERATOR` | `operator@opspilot.io` | Invoice uploads, extraction reprocessing, PO receipts |
| `VIEWER` | `viewer@opspilot.io` | Read-only financial analytics and audit visibility |
| `ADMIN` | `admin@stockflow.com` | Commerce platform admin, category governance & metrics |
| `SELLER` | `seller@stockflow.com` | Catalog SKU management, shipments & return decisions |
| `CUSTOMER` | `customer@stockflow.com` | Storefront shopping, checkout, order tracking & returns |

---

## Documentation
- [System Architecture](docs/ARCHITECTURE.md)
- [API Documentation](docs/API_DOCUMENTATION.md)
- [Testing & Verification](docs/TESTING_AND_VERIFICATION.md)
- [AI Extraction Evaluation](docs/AI_EVALUATION.md)
- [Project Context (handoff map)](docs/PROJECT_CONTEXT.md)
- [Project Audit (findings and fixes)](docs/PROJECT_AUDIT.md)
