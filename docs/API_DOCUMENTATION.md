# OperationsPilot API Documentation

Base URL: `http://localhost:8080/api/v1`  
OpenAPI / Swagger UI: `http://localhost:8080/swagger-ui.html`

> **Response Envelopes:** Authentication, Organization, and AP/Procurement endpoints wrap payloads in `ApiResponse<T>` (`{ success, message, data, timestamp }`). Commerce, Inventory, Order, Payment, Fulfilment, Return, and Chat endpoints return domain DTOs or `PageResponse<T>` directly.

---

## 1. Authentication & Organization Tenancy
| Method | Endpoint | Access | Description |
| :--- | :--- | :--- | :--- |
| `POST` | `/auth/register` | Public | Register tenant `OWNER` org or commerce `CUSTOMER`/`SELLER` account |
| `POST` | `/auth/login` | Public | Authenticate user and receive access JWT + refresh token cookie/body |
| `POST` | `/auth/guest` | Public | One-click demo session (`admin@opspilot.io` / `OWNER`) |
| `POST` | `/auth/refresh` | Public | Rotate refresh session with reuse detection |
| `POST` | `/auth/logout` | Authenticated | Revoke current refresh token session |
| `GET` | `/auth/me` | Authenticated | Return active user profile & role |
| `GET` | `/organizations/current` | Authenticated | Return active organization & member directory |
| `POST` | `/organizations/current/members` | `OWNER`, `ADMIN` | Invite organization member with assigned role |

---

## 2. Accounts Payable, Procurement & Workflows
| Method | Endpoint | Access | Description |
| :--- | :--- | :--- | :--- |
| `GET/POST` | `/suppliers` | Authenticated / Ops | Manage supplier profiles and tax identifiers |
| `GET/POST` | `/purchase-orders` | Authenticated / Ops | List or create purchase orders with optional warehouse `sku` per line |
| `POST` | `/purchase-orders/{id}/receive` | `OWNER`, `ADMIN`, `OPERATOR` | Mark PO `RECEIVED` and restock linked warehouse SKUs |
| `POST` | `/invoices/upload` | `OWNER`, `ADMIN`, `OPERATOR` | Upload PDF invoice and launch workflow pipeline |
| `GET/PATCH` | `/invoices`, `/invoices/{id}` | Authenticated / Ops | Search, inspect, edit extracted fields, download PDF, reprocess |
| `GET` | `/approvals`, `/approvals/{id}` | `APPROVER`, `ADMIN`, `OWNER` | Review approval queue |
| `POST` | `/approvals/{id}/{approve\|reject\|request-changes\|escalate}` | `APPROVER`, `ADMIN`, `OWNER` | Record approval decision and resume paused workflow execution |
| `GET/POST` | `/workflows`, `/workflows/{id}/publish` | Authenticated / Admin | Build and publish validated DAG workflow definitions |
| `GET/POST` | `/executions/{id}`, `/executions/{id}/retry` | Authenticated / Ops | Inspect node execution trace and replay failed runs |
| `POST` | `/exports` | `OWNER`, `ADMIN`, `OPERATOR` | Execute idempotent CSV, JSON, or simulated ERP exports |
| `GET` | `/analytics/overview` | Authenticated | Invoice throughput, workflow reliability, AI cost & latency metrics |

---

## 3. Commerce, Inventory & Assistant
| Method | Endpoint | Access | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/products`, `/categories` | Public | Search active catalog products and categories |
| `POST/PUT/DELETE` | `/seller/products` | `SELLER`, `ADMIN`, `OWNER` | Seller product publishing and lifecycle control |
| `GET/POST/PUT/DELETE` | `/cart`, `/cart/items` | Authenticated | Manage customer shopping cart items |
| `POST` | `/orders/checkout` | `CUSTOMER`, `ADMIN`, `OWNER` | Idempotent checkout (`Idempotency-Key`) with atomic SKU locking |
| `GET` | `/orders`, `/orders/manage` | Authenticated / Ops | Customer order history and operations order queue |
| `POST` | `/payments/initiate` | Authenticated | Initiate payment and emit outbox confirmation event |
| `POST` | `/payments/webhooks/mock` | Webhook HMAC | Signature-verified asynchronous payment webhook handler |
| `POST/GET` | `/fulfilment/shipments` | `SELLER`, `ADMIN`, `OWNER` | Create carrier shipments and confirm delivery |
| `GET/POST` | `/returns`, `/returns/{id}/{decision\|receive}` | Customer / Seller / Admin | Return requests, inspection restock decisions, and refunds |
| `GET/POST` | `/inventory`, `/inventory/{sku}`, `/inventory/adjust` | `SELLER`, `ADMIN`, `OWNER`, `OPERATOR` | Warehouse SKU inventory ledger, low-stock report & audit movements |
| `POST/GET/DELETE` | `/chat/message`, `/chat/conversations` | Public / Authenticated | Sidekick conversational AI endpoint |
