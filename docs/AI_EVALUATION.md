# AI Extraction & Deterministic Validation Evaluation

OperationsPilot combines structured LLM extraction (`GeminiAiProvider` and deterministic `MockAiProvider`) with strict deterministic post-extraction guardrails.

---

## 1. Structured Invoice Extraction
Each PDF extraction records:
- Core header fields (`invoiceNumber`, `supplierName`, `supplierTaxId`, `invoiceDate`, `dueDate`, `currency`, `subtotal`, `taxAmount`, `totalAmount`)
- Structured line items (`description`, `quantity`, `unitPrice`, `taxRate`, `lineTotal`)
- Field-level confidence metrics, source evidence snippets, model name, token usage, latency (`ms`), and estimated USD compute cost.

`MockAiProvider` runs deterministically in `local` and `test` profiles without external network calls, verified by `MockAiProviderTest` and `AiExtractionBenchmarkTest`.

---

## 2. Deterministic Guardrails
Extracted outputs never bypass financial controls:
1. **`DeterministicValidationService`:** Enforces arithmetic equality (`subtotal + tax = total`), non-negative amounts, line-item math consistency, date ordering, supplier match, and duplicate invoice detection over configurable day windows.
2. **`PurchaseOrderMatchingService`:** Compares invoice totals, supplier IDs, currencies, and line quantities/prices against approved `PurchaseOrder` records using tenant-configured matching tolerances (`matchingToleranceAmount`).
3. **Human-in-the-Loop Escalation:** Invoices above `approvalThresholdAmount` or flagged with `WARNING`/`FAILED` checks pause in the `WorkflowEngineService` (`ApprovalTask`) until an authorized `APPROVER`, `ADMIN`, or `OWNER` issues a decision.
