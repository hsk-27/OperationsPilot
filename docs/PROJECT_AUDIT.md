# OperationsPilot Audit

Reviewed 2026-12-12. Findings are grouped by subsystem and status so this can be used as a compact follow-up checklist. “Fixed” means code or documentation was changed in this review. “Open” means the issue is confirmed but needs a broader product or deployment decision.

## 1. Security and data isolation

### Fixed

- **Seller inventory BOLA:** seller-role inventory routes previously used global SKU queries and stock mutation paths. Inventory lookup, adjustment, low-stock, and movement history now take the authenticated seller scope. Regression coverage is in `InventoryServiceTest`.
- **Seller order data leakage:** `/orders/manage` previously returned every order and every seller's items to a seller. Seller pages now query orders containing that seller and project only their lines and subtotal.
- **Shipment tracking leakage:** a participating seller could query all shipments for a multi-seller order. The order shipment query now filters the result to the caller's seller while retaining full results for the customer/admin.
- **Refresh membership drift:** refresh sessions stored no selected organization, and refresh selected the first membership. Sessions now retain organization ID; login/refresh require active memberships and refresh preserves the original active organization.
- **Integration probe boundary:** arbitrary hosts are no longer probed. Connectivity checks require an exact deployment allowlist (`INTEGRATION_PROBE_ALLOWED_HOSTS`), reject URL user-info/fragments, and require HTTPS when a credential is configured. The deployment allowlist is passed through Compose; an empty value blocks network probes.

### Open

- **Development seed credentials:** Compose intentionally defaults to the `postgres` demo profile with `Password123!` seed accounts. The README and `.env.example` label it development-only; the `prod` profile applies a repeatable migration that disables the seeded commerce accounts/products. This is a deployment choice, not a production default to reuse.

### Known boundary

- The demo seed profile remains convenient for local development. Production must use the `prod` profile and explicit secrets.

## 2. Commerce state and money

### Fixed

- **Order cancellation/payment race:** cancellation now locks the order and rejects cancellation while a payment is pending or uncertain, preventing a late payment confirmation from charging a cancelled order.
- **Multi-seller fulfilment:** shipment creation accepts one shipment per participating seller, and the order remains `SHIPPED` until every seller's shipment is delivered. Delivery confirmation is idempotent.
- **Refund race and scope:** refund creation now locks the order while checking the remaining order balance. Seller-initiated order-wide refunds are rejected for multi-seller orders.
- **Seller-scoped returns and refunds:** customers can select a store for each return; only that seller's return is routed to its seller. Each refund requires a received return ID, persists that association, and is capped by both the order balance and that seller's subtotal. Multi-seller refunds are admin-only; unallocated legacy refunds block further refunds pending reconciliation.
- **API/UI order status drift:** the frontend order status union now matches the backend enum; the unreachable `PAYMENT_FAILED` badge branch was removed.

### Known limit

- One return covers all items from the selected seller in an order. Selecting individual lines or quantities needs an order-line return model; the UI states the current whole-store scope.

## 3. Accounts payable and workflow

### Fixed

- **Default PO approval bypass:** the default graph now checks validation and PO match status before approval. Manual-review resume rechecks both after edits.
- **Fail-open numeric conditions:** absent or malformed numeric values no longer compare as less-than; settings can be referenced from conditions.
- **Unused workflow settings:** approval threshold and auto-export settings now drive default routing; unsupported currencies go to human review.
- **Duplicate-date window:** duplicate invoice matching now uses an absolute date window, so future-dated duplicates are included.
- **PO state/receipt inconsistency:** clients can no longer mark a PO received through a generic update or alter calculated totals. SKU receipt quantities must be positive whole numbers and receipt rejects unknown SKUs before changing PO status.
- **Untrusted Gemini confidence values:** extraction now consumes model-returned confidence/evidence fields instead of assigning fixed confidence scores.
- **PDF decompression growth:** stream inflation is capped at 16 MB total per document. Exceeding the cap or extracting no text fails the workflow rather than passing empty/partial text to AI.
- **Dead workflow worker:** no application path enqueued `WorkflowJob` rows. The unused worker, entity, and repository were removed; the legacy table stays in prior schemas to avoid deleting persisted data. Workflow execution is explicitly synchronous.
- **Checksum contract:** SHA-256 is documented as a stored fingerprint, not content deduplication. The stale deduplication wording and unused finder were removed; no deduplication behavior is promised.

### Known limit

- **Scanned PDF input:** the current extractor reads text streams and does not OCR scans. Scanned/complex PDFs fail explicitly instead of being sent as empty text. Add OCR/full parsing only if that input class is required.

## 4. Deployment, migrations, and verification

### Fixed

- Production Flyway locations include common versioned migrations and a repeatable production-only seed-safety migration. This avoids a version gap when a database first used with the `postgres` profile is later started with `prod`.
- `ProductionMigrationTest` runs the common migrations plus the production repeatable migration in H2 PostgreSQL mode and checks the seeded account/product/inventory changes.
- Frontend routes now lazy-load page modules; the initial production bundle is split by route.

### Open

- **PostgreSQL execution:** the production migration is exercised in H2 PostgreSQL-compatibility mode, but Docker Desktop's database daemon was unavailable during this review, so no live PostgreSQL migration run was possible. Validate against PostgreSQL before deployment.

## 5. Verification performed

- Backend: `.\mvnw.cmd test` — 172 tests passed, 0 failures/errors. This includes the isolated H2 migration check.
- Frontend: `npm.cmd test -- --run` — 11 tests passed.
- Frontend: `npm.cmd run build` — passed; route splitting reduced the initial JS bundle to 312.57 kB (99.21 kB gzip), with no chunk warning.
- PostgreSQL was unavailable locally (no Docker daemon, `psql`, or listener on port 5432); the live deployment migration check remains open.
- `git diff --check` passed; the working-tree review shows only project source, tests, migrations, configuration, and documentation changes.
