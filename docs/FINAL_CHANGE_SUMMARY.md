# Final Change Summary

Date: 2026-12-12
Scope: cumulative code, test, migration, configuration, and documentation changes made in this chat.

The audit tracker records 22 rectified findings out of 24 tracked items. All identified in-scope code bugs, dead code, and inconsistencies were addressed. The two remaining tracker items are deployment concerns: live PostgreSQL verification and the intentional development seed profile.

## Code changes by area

### Access control, identity, and integration settings

- **Seller inventory isolation** — `backend/src/main/java/com/operationspilot/inventory/controller/InventoryController.java`, `inventory/service/InventoryService.java`, and `inventory/repository/InventoryRepository.java`: scope inventory reads, adjustments, low-stock results, and movement history to the authenticated seller.
- **Seller order isolation** — `backend/src/main/java/com/operationspilot/order/controller/OrderController.java`, `order/service/OrderService.java`, `order/repository/OrderRepository.java`, and `order/dto/OrderResponse.java`: seller management queries return only participating orders and project only that seller's order lines and subtotal.
- **Shipment visibility and multi-seller state** — `backend/src/main/java/com/operationspilot/fulfilment/dto/CreateShipmentRequest.java`, `fulfilment/service/FulfilmentService.java`, and `fulfilment/repository/ShipmentRepository.java`: support seller-scoped shipments, limit seller shipment results, keep an order shipped until all seller shipments are delivered, and make delivery confirmation idempotent.
- **Refresh organization preservation** — `backend/src/main/java/com/operationspilot/identity/domain/RefreshTokenSession.java` and `identity/service/AuthService.java`: persist and preserve the active organization and require active memberships. Schema change: `backend/src/main/resources/db/migration/V5__preserve_refresh_session_organization.sql`.
- **Integration probe boundary** — `backend/src/main/java/com/operationspilot/admin/service/AdminSettingsService.java`: require an exact deployment host allowlist, reject URL user-info/fragments, and require HTTPS when a credential is configured. Config is in `backend/src/main/resources/application.yml`, `docker-compose.yml`, and `.env.example`.

### Orders, payments, returns, and refunds

- **Cancellation/payment race** — `backend/src/main/java/com/operationspilot/order/service/OrderService.java`: lock the order and reject cancellation while payment is pending or uncertain.
- **Refund concurrency and authorization** — `backend/src/main/java/com/operationspilot/returns/service/ReturnsAndRefundsService.java`, `returns/repository/RefundRepository.java`, `ReturnRequestRepository.java`, and `returns/domain/Refund.java`: lock order/return state, enforce seller ownership, track refund-to-return association, cap refunds at order and seller-return balances, block multi-seller seller-issued refunds, and block new refunds while legacy unallocated refunds need reconciliation.
- **Return/refund API and UI** — `backend/src/main/java/com/operationspilot/returns/dto/CreateReturnRequest.java`, `IssueRefundRequest.java`, `RefundResponse.java`, and `ReturnResponse.java`, plus `frontend/src/pages/Orders.tsx`: let customers select a seller for a return, require a received return for a refund, and display the associated store and refund amounts. Multi-seller order refunds require an administrator.
- **Refund schema** — `backend/src/main/resources/db/migration/V6__refund_return_association.sql`: add nullable return association and index while preserving old refund rows.
- **Order status consistency** — `frontend/src/types/index.ts` and `frontend/src/pages/Orders.tsx`: align frontend statuses with backend enum and remove the unreachable `PAYMENT_FAILED` badge branch.

### Accounts payable, workflow, and document handling

- **Purchase order validation/receipt** — `backend/src/main/java/com/operationspilot/purchaseorder/dto/CreatePurchaseOrderRequest.java` and `purchaseorder/service/PurchaseOrderService.java`: prevent generic updates from changing calculated totals or marking orders received; validate positive whole receipt quantities and reject unknown SKUs before changing PO state.
- **Workflow routing and conditions** — `backend/src/main/java/com/operationspilot/workflow/service/WorkflowEngineService.java`, `workflow/service/ConditionEvaluator.java`, `workflow/node/ApprovalNodeExecutor.java`, and `workflow/node/AiExtractionNodeExecutor.java`: validate before approval, recheck after manual review, handle malformed numeric conditions safely, make approval/export settings affect routing, and send unsupported currencies to review.
- **Invoice duplicate window** — `backend/src/main/java/com/operationspilot/validation/service/DeterministicValidationService.java`: compare dates using an absolute window so future-dated matches are considered.
- **AI extraction confidence** — `backend/src/main/java/com/operationspilot/ai/gemini/GeminiAiProvider.java`: use provider confidence/evidence instead of fixed confidence values.
- **PDF resource bound** — `backend/src/main/java/com/operationspilot/document/service/DocumentTextExtractor.java`: cap decompression at 16 MB and fail explicitly if extraction exceeds the cap or produces no text. `document/repository/DocumentRepository.java` also removes the unused checksum finder; the checksum is documented as a fingerprint, not content deduplication.
- **Dead workflow queue code** — deleted `backend/src/main/java/com/operationspilot/workflow/service/JobWorkerService.java`, `workflow/entity/WorkflowJob.java`, and `workflow/repository/WorkflowJobRepository.java`. No producer enqueued these jobs. The old `workflow_jobs` schema table remains untouched to preserve existing database contents.

### Production configuration and frontend loading

- `backend/src/main/resources/application-prod.yml` loads common migrations plus the production-only location. `backend/src/main/resources/db/migration-prod/R__disable_demo_commerce_accounts.sql` disables seeded commerce accounts/products and clears their inventory, avoiding a production version gap when upgrading an existing demo database.
- `frontend/src/App.tsx` lazy-loads page modules. The built initial JavaScript bundle is 312.57 kB (99.21 kB gzip), with no chunk-size warning.
- `frontend/src/pages/Settings.tsx` now uses finite-number checks when saving thresholds and windows, so valid zero values are not replaced by defaults and invalid values still fall back safely.

## Tests and documentation changed

- Added focused tests: `backend/src/test/java/com/operationspilot/document/DocumentTextExtractorTest.java`, `migration/ProductionMigrationTest.java`, and `order/OrderServiceTest.java`.
- Updated regression and end-to-end coverage under `backend/src/test/java/com/operationspilot`: `admin/AdminSettingsServiceTest.java`, `approval/ApprovalServiceTest.java`, `e2e/EndToEndCommerceWorkflowTest.java`, `e2e/EndToEndOperationalPipelineTest.java`, `e2e/OperationsPilotEndToEndScenariosTest.java`, `fulfilment/FulfilmentServiceTest.java`, `identity/AuthServiceTest.java`, `inventory/InventoryServiceTest.java`, `purchaseorder/PurchaseOrderServiceTest.java`, `returns/ReturnsAndRefundsServiceTest.java`, `validation/DeterministicValidationServiceTest.java`, `workflow/ConditionEvaluatorTest.java`, and `workflow/WorkflowRetryReplayTest.java`.
- Updated `README.md`, `docs/ARCHITECTURE.md`, `docs/TESTING_AND_VERIFICATION.md`, `docs/PROJECT_AUDIT.md`, `docs/PROJECT_CONTEXT.md`, `.env.example`, and `docker-compose.yml` to reflect the code, configuration, and limits.

## Verification results

- Backend: `.\mvnw.cmd test` — 172 tests passed, 0 failures, 0 errors. Includes the isolated H2 PostgreSQL-mode production migration test.
- Frontend: `npm.cmd test -- --run` — 11 tests passed.
- Frontend: `npm.cmd run build` — passed; route splitting removed the prior chunk warning.
- `git diff --check` — passed.

## Remaining items and known limits

- **Live PostgreSQL check:** no local PostgreSQL listener, `psql`, or Docker daemon was available, so the production migration still needs verification against PostgreSQL before deployment. No database service was installed or started for this review.
- **Demo seed profile:** Compose's `postgres` profile intentionally contains development demo accounts. Use the documented `prod` profile and explicit production secrets for production.
- **Product limits, not unresolved code defects:** scanned PDFs are not OCR-processed; returns cover all items for a selected seller rather than individual lines/quantities; stored fingerprints do not deduplicate document content.
