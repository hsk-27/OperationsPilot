# OperationsPilot Architecture

## 1. Consolidated Modular Monolith Design

OperationsPilot unifies multi-vendor commerce operations and enterprise Accounts Payable (AP) automation inside a single Spring Boot 3.3.5 application (`com.operationspilot`), backed by a shared PostgreSQL/Flyway schema and a unified React 18 + TypeScript single-page application.

```
                     +------------------------------------------+
                     |     React 18 + TypeScript Frontend       |
                     |   AP Console | Storefront | Inventory    |
                     +--------------------+---------------------+
                                          | REST / JWT Bearer (/api/v1/*)
                     +--------------------v---------------------+
                     |   Spring Security & Identity Gateway     |
                     | JWT Filter + TenantContext + Rate Limiter|
                     +--------+-------------------------+-------+
                              |                         |
       +----------------------v-------+       +---------v--------------------+
       | Commerce & Fulfilment Core   |       | Procurement & AP Automation  |
       | catalog, cart, order,        |       | supplier, purchaseorder,     |
       | payment, fulfilment, returns,|       | document, ai, invoice,       |
       | inventory, seller, chat      |       | validation, workflow,        |
       +--------------+---------------+       | approval, export, analytics  |
                      |                       +---------+--------------------+
                      |    PO Receipt Stock Restock      |
                      +-----------> PurchaseOrderService-+--> InventoryService
                      |                                  |
                      +------------------+---------------+
                                         |
                      +------------------v---------------+
                      |   Shared Platform Infrastructure |
                      | organization, outbox, audit,     |
                      | notification (in-app + email)    |
                      +------------------+---------------+
                                         |
                      +------------------v---------------+
                      |   Flyway Schema (V1 – V6; prod R__) |
                      |   PostgreSQL 16 / H2 (PG Mode)   |
                      +----------------------------------+
```

---

## 2. Unified Security, Tenancy & RBAC

- **Single User Model:** All commerce actors (`CUSTOMER`, `SELLER`, `ADMIN`) and AP organization members (`OWNER`, `ADMIN`, `OPERATOR`, `APPROVER`, `VIEWER`) share `users` and `organization_memberships`.
- **Stateless JWT + Refresh Session Rotation:** `JwtTokenProvider` validates >= 256-bit HMAC keys and enforces expected `issuer` (`operationspilot`). `JwtAuthenticationFilter` populates `SecurityContextHolder` with `UserPrincipal` (`id`, `email`, `organizationId`, `role`) only for enabled users and sets `TenantContext`, clearing `TenantContext` in a `finally` block per request.
- **Browser Token Storage & Refresh Replay Protection:** The React frontend stores short-lived access tokens strictly in memory (`client.ts` + React state) with single-flight `refreshSessionSingleFlight` coordination, while the backend sets `HttpOnly` `SameSite=Strict` `operationspilot_refresh` cookies, checks allowed `Origin`/`Referer` + `X-Requested-With` on cookie endpoints, locks rows with `PESSIMISTIC_WRITE` during `AuthService.refreshToken` (`findByTokenHashForUpdate`), issues `SecureRandom` refresh tokens, revokes sessions upon user deactivation, and revokes every session on token reuse detection (`SECURITY_ALERT_TOKEN_REUSE`).
- **Integration Credentials Encrypted at Rest:** `AdminSettingsService` encrypts external ERP credentials using AES-256-GCM (`IntegrationSecretCipher`, fresh 12-byte random IV per write) into `integration_configs.encrypted_api_key` (`V4`), returning only `apiKeyMasked` and `hasApiKey` to callers.

Workflow execution currently runs synchronously and persists node/execution state. The unused job-worker code was removed; the legacy `workflow_jobs` table remains in the schema to preserve existing database contents and is not read or written by the application.

---

## 3. Shared Procurement-to-Warehouse Integration

Rather than maintaining duplicate purchase order subsystems:
1. Procurement records live in `purchase_orders` and `purchase_order_lines` (with optional `sku` binding per line).
2. **Outbound to Accounts Payable:** `PurchaseOrderMatchingService` matches incoming supplier invoices against purchase orders using supplier identity, currency alignment, line-item matching, and configurable amount tolerances.
3. **Inbound to Warehouse Inventory:** Receiving a PO (`POST /api/v1/purchase-orders/{id}/receive`) transitions PO status to `RECEIVED` and invokes `InventoryService.receivePurchaseOrderStock(...)` inside the transaction, incrementing `on_hand` stock for every SKU-linked line and writing `InventoryMovement` audit entries (`reasonCode = PO_RECEIPT`).

---

## 4. Transactional Reliability Patterns

- **Deadlock-Free Checkout Locking:** `InventoryService` locks requested SKUs ordered strictly ascending by SKU (`findBySkuInOrderBySkuAscWithLock`) before creating `StockReservation` rows.
- **Transactional Outbox:** `OutboxService` writes domain events (`ORDER_CREATED`, `PAYMENT_SUCCEEDED`, `SHIPMENT_CREATED`, `REFUND_ISSUED`, and AP workflow events) inside the business transaction; `OutboxPollerWorker` polls and dispatches pending rows reliably.
- **Idempotency Controls:** Both `POST /api/v1/orders/checkout` (`Idempotency-Key` header) and `InvoiceExportService` persist idempotency keys to guarantee retry safety.
