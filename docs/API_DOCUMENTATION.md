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
| `POST` | `/auth/guest` | Public (disabled in `prod`) | One-click demo session (`admin@opspilot.io` / `OWNER`; gated by `operationspilot.demo.guest-login-enabled`) |
| `POST` | `/auth/refresh` | Public (CSRF-checked) | Rotate refresh session (`SameSite=Strict` HttpOnly cookie + `X-Requested-With` / allowed Origin, or explicit JSON body) |
| `POST` | `/auth/logout` | Public / Cookie CSRF-checked | Revoke current refresh token session and clear `HttpOnly` cookie |
| `GET` | `/auth/me` | Authenticated | Return active user profile & role |
| `GET` | `/organizations/current` | AP Org Roles | Return active organization & member directory |
| `POST` | `/organizations/current/members` | `OWNER`, `ADMIN` | Invite organization member with assigned role |

---

## 2. Accounts Payable, Procurement & Workflows
| Method | Endpoint | Access | Description |
| :--- | :--- | :--- | :--- |
| `GET/POST/PATCH/DELETE` | `/suppliers` | AP Roles / Ops | Manage supplier profiles, updates, deactivation, and tax identifiers |
| `GET/POST/PATCH` | `/purchase-orders` | AP Roles / Ops | List, create, or update purchase orders with optional warehouse `sku` per line |
| `POST` | `/purchase-orders/{id}/receive` | `OWNER`, `ADMIN`, `OPERATOR` | Verify all tracked SKUs, mark PO `RECEIVED`, and restock linked warehouse SKUs |
| `POST` | `/invoices/upload` | `OWNER`, `ADMIN`, `OPERATOR` | Upload PDF invoice (`<= 10MB`, PDF signature verified) and launch workflow pipeline |
| `GET/PATCH/POST` | `/invoices`, `/invoices/{id}`, `/invoices/{id}/reprocess`, `/invoices/{id}/resolve-review` | AP Roles / Ops | Search, inspect, edit extracted fields, resolve manual review holds, download PDF, reprocess |
| `GET` | `/approvals/inbox`, `/approvals/{taskId}` | AP Roles | Review pending approval task inbox |
| `POST` | `/approvals/{taskId}/decide`, `/approvals/{taskId}/escalate` | `APPROVER`, `ADMIN`, `OWNER` | Record approval decision (`APPROVED`, `REJECTED`, `CHANGES_REQUESTED`) and resume or cancel workflow |
| `GET/POST/PUT` | `/workflows`, `/workflows/{id}/publish` | AP Roles / Admin | Build, validate (DAG & cycle check), and publish workflow definitions |
| `GET/POST` | `/executions/{id}`, `/executions/{id}/retry`, `/executions/{id}/replay` | AP Roles / Ops | Inspect node execution trace, retry failed attempts with history preserved, or replay runs |
| `POST` | `/exports/invoices/{invoiceId}` | `OWNER`, `ADMIN`, `OPERATOR` | Execute idempotent CSV, JSON, or simulated ERP exports |
| `GET` | `/analytics/{overview\|invoices\|workflows\|ai-usage\|approvals}` | AP Roles | Live invoice throughput, workflow cycle duration, AI cost/latency & approval turnaround metrics |
| `POST` | `/integrations/{id}/test` | `OWNER`, `ADMIN` | Rate-limited local simulator check (`SIMULATED`) or authenticated HTTP `HEAD` probe (using decrypted AES-GCM credential in memory) |

---

## 3. Commerce, Inventory & Assistant
| Method | Endpoint | Access | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/products`, `/categories` | Public | Search active catalog products and categories |
| `POST/PUT/DELETE` | `/seller/products` | `SELLER`, `ADMIN` | Seller product publishing and ownership-enforced lifecycle control |
| `GET/POST/PUT/DELETE` | `/cart`, `/cart/items` | Authenticated | Manage single-currency customer shopping cart items |
| `POST` | `/orders/checkout` | `CUSTOMER`, `ADMIN`, `OWNER` | Idempotent checkout (`Idempotency-Key`) with atomic SKU locking |
| `GET` | `/orders`, `/orders/manage` | Authenticated / Ops | Customer order history and operations order queue |
| `POST` | `/payments/initiate` | Authenticated | Pessimistically locked non-blocking payment initiation with single-payment guard |
| `POST` | `/payments/webhooks` | Webhook HMAC | Signature-verified asynchronous webhook handler (`payment.succeeded` & `payment.failed`) |
| `POST/GET` | `/fulfilment/shipments` | `SELLER`, `ADMIN` | Create carrier shipments and confirm delivery |
| `GET/POST` | `/returns`, `/returns/{id}/{decision\|receive}` | Customer / Seller / Admin | Return requests, inspection restock decisions (`RESTOCK`, `QUARANTINE`, `SCRAP`), and refunds |
| `POST` | `/admin/categories`, `/admin/users`, `/admin/reports/*` | `ADMIN` (Platform Super-Admin) | Platform-wide category, user, and revenue governance (isolated from tenant `OWNER`) |
| `GET/POST` | `/inventory`, `/inventory/{sku}`, `/inventory/adjust` | `SELLER`, `ADMIN`, `OWNER`, `OPERATOR` | Warehouse SKU inventory ledger, low-stock report & audit movements |
| `POST/GET/DELETE` | `/chat/message`, `/chat/conversations` | Public / Authenticated | Sidekick conversational AI endpoint |
