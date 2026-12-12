export type Role = 'OWNER' | 'ADMIN' | 'OPERATOR' | 'APPROVER' | 'VIEWER' | 'SELLER' | 'CUSTOMER';

export interface User {
  id: string;
  email: string;
  firstName: string;
  lastName: string;
  fullName?: string;
  role: Role;
  organizationId?: string;
  status: string;
  createdAt: string;
}

export interface Organization {
  id: string;
  name: string;
  slug: string;
  defaultCurrency: string;
  timezone: string;
  status: string;
  createdAt: string;
}

export interface AuthResponse {
  accessToken: string;
  tokenType: string;
  expiresInMs: number;
  user: User;
  organization?: Organization | null;
}

export interface Supplier {
  id: string;
  organizationId: string;
  supplierCode: string;
  name: string;
  taxIdentifier?: string;
  email?: string;
  address?: string;
  defaultCurrency: string;
  status: string;
  createdAt: string;
}

export interface PurchaseOrderLine {
  id: string;
  sku?: string;
  description: string;
  quantity: number;
  unitPrice: number;
  taxRate: number;
  lineTotal: number;
}

export interface PurchaseOrder {
  id: string;
  organizationId: string;
  supplierId?: string;
  purchaseOrderNumber: string;
  issueDate: string;
  currency: string;
  subtotal: number;
  taxAmount: number;
  totalAmount: number;
  status: string;
  createdAt: string;
  lines?: PurchaseOrderLine[];
}

export type ProcessingStatus =
  | 'RECEIVED'
  | 'EXTRACTION_PENDING'
  | 'EXTRACTED'
  | 'VALIDATING'
  | 'NEEDS_REVIEW'
  | 'READY_FOR_APPROVAL'
  | 'PENDING_APPROVAL'
  | 'APPROVED'
  | 'REJECTED'
  | 'EXPORT_PENDING'
  | 'EXPORTED'
  | 'FAILED';

export type ValidationStatus = 'PENDING' | 'PASSED' | 'FAILED' | 'WARNING';
export type ApprovalStatus = 'NOT_REQUIRED' | 'PENDING' | 'APPROVED' | 'REJECTED' | 'CHANGES_REQUESTED';

export interface InvoiceLine {
  id: string;
  description: string;
  quantity: number;
  unitPrice: number;
  taxRate: number;
  lineTotal: number;
}

export interface RuleEvaluation {
  ruleName: string;
  passed: boolean;
  severity: string;
  message: string;
  field?: string;
}

export interface ValidationResult {
  overallStatus: ValidationStatus;
  rulesEvaluated: number;
  passedRules: number;
  failedRules: number;
  warningsCount: number;
  evaluations: RuleEvaluation[];
  reviewReasons: string[];
}

export interface LineMatchResult {
  invoiceLineDescription?: string;
  poLineDescription?: string;
  invoiceQuantity?: number;
  poQuantity?: number;
  invoiceUnitPrice?: number;
  poUnitPrice?: number;
  invoiceLineTotal?: number;
  poLineTotal?: number;
  varianceAmount?: number;
  matched: boolean;
  matchType?: string;
  discrepancyNote?: string;
}

export interface PoMatchResult {
  outcome: 'MATCHED' | 'PARTIALLY_MATCHED' | 'MISMATCHED' | 'NO_PURCHASE_ORDER' | 'NEEDS_REVIEW';
  purchaseOrderNumber?: string;
  supplierMatches: boolean;
  currencyMatches: boolean;
  invoiceTotal?: number;
  poTotal?: number;
  amountDifference?: number;
  message?: string;
  lineMatches?: LineMatchResult[];
  matchedLinesCount?: number;
  totalLinesCount?: number;
}

export interface Invoice {
  id: string;
  organizationId: string;
  supplierId?: string;
  supplierName?: string;
  purchaseOrderId?: string;
  purchaseOrderNumber?: string;
  invoiceNumber: string;
  invoiceDate?: string;
  dueDate?: string;
  currency: string;
  subtotal: number;
  taxAmount: number;
  totalAmount: number;
  validationStatus: ValidationStatus;
  approvalStatus: ApprovalStatus;
  processingStatus: ProcessingStatus;
  documentId?: string;
  workflowExecutionId?: string;
  createdAt: string;
  updatedAt: string;
}

export interface InvoiceDetail extends Invoice {
  lines: InvoiceLine[];
  supplier?: Supplier;
  validationResult?: ValidationResult;
  poMatchResult?: PoMatchResult;
  extractedData?: string;
  originalFilename?: string;
  fileSize?: number;
}

export type NodeType =
  | 'START'
  | 'AI_EXTRACTION'
  | 'VALIDATE_INVOICE'
  | 'MATCH_PURCHASE_ORDER'
  | 'CONDITION'
  | 'APPROVAL'
  | 'NOTIFICATION'
  | 'EXPORT_INVOICE'
  | 'MANUAL_REVIEW'
  | 'END';

export interface WorkflowNode {
  id: string;
  type: NodeType;
  label: string;
  config?: Record<string, unknown>;
  x?: number;
  y?: number;
}

export interface WorkflowEdge {
  id: string;
  source: string;
  target: string;
  conditionBranch?: string;
}

export interface WorkflowGraph {
  nodes: WorkflowNode[];
  edges: WorkflowEdge[];
}

export interface WorkflowDefinition {
  id: string;
  organizationId: string;
  name: string;
  description?: string;
  status: string;
  createdAt: string;
  updatedAt: string;
}

export interface WorkflowVersion {
  id: string;
  workflowDefinitionId: string;
  versionNumber: number;
  graphDefinitionJson: string;
  validationResultJson?: string;
  publishedAt: string;
  createdAt: string;
}

export interface WorkflowExecution {
  id: string;
  organizationId: string;
  workflowDefinitionId: string;
  workflowVersionId: string;
  businessReferenceType: string;
  businessReferenceId: string;
  status: 'QUEUED' | 'RUNNING' | 'WAITING_APPROVAL' | 'WAITING_RETRY' | 'COMPLETED' | 'FAILED' | 'CANCELLED';
  triggerType: string;
  startedAt?: string;
  completedAt?: string;
  errorCode?: string;
  errorMessage?: string;
  createdAt: string;
}

export interface WorkflowNodeExecution {
  id: string;
  workflowExecutionId: string;
  nodeId: string;
  nodeType: string;
  status: 'PENDING' | 'RUNNING' | 'WAITING_APPROVAL' | 'WAITING_RETRY' | 'COMPLETED' | 'FAILED' | 'SKIPPED';
  attemptNumber: number;
  outputSnapshot?: string;
  errorDetails?: string;
  startedAt?: string;
  completedAt?: string;
  durationMs?: number;
  createdAt: string;
}

export interface ApprovalTask {
  id: string;
  organizationId: string;
  workflowExecutionId?: string;
  invoiceId: string;
  assignedUserId?: string;
  assignedRole: string;
  status: 'PENDING' | 'DECIDED' | 'CANCELLED';
  decisionDeadline?: string;
  createdAt: string;
  invoice?: Invoice;
}

export interface ExportRecord {
  id: string;
  organizationId: string;
  invoiceId: string;
  exportFormat: string;
  destination: string;
  idempotencyKey?: string;
  status: string;
  payloadSummary?: string;
  errorMessage?: string;
  exportedAt?: string;
  createdAt: string;
}

export interface AuditEvent {
  id: string;
  organizationId: string;
  actorUserId?: string;
  actorType: string;
  action: string;
  entityType: string;
  entityId: string;
  beforeState?: string;
  afterState?: string;
  metadata?: string;
  correlationId?: string;
  createdAt: string;
}

export interface OverviewAnalytics {
  totalInvoices: number;
  invoicesPendingReview: number;
  pendingApprovals: number;
  approvedInvoices: number;
  rejectedInvoices: number;
  exportedInvoices: number;
  workflowSuccessRate: number;
  avgProcessingTimeSec: number;
  failedExecutions: number;
  totalAiTokens: number;
  estimatedAiCost: number;
  avgAiLatencyMs: number;
}

export interface AppNotification {
  id: string;
  organizationId: string;
  userId?: string;
  title: string;
  message: string;
  type: string;
  read: boolean;
  linkUrl?: string;
  createdAt: string;
}

export interface OrganizationSettings {
  id: string;
  organizationId: string;
  approvalThresholdAmount: number;
  matchingToleranceAmount: number;
  duplicateWindowDays: number;
  autoExportApproved: boolean;
  updatedAt: string;
}

export interface IntegrationConfig {
  id: string;
  organizationId: string;
  name: string;
  integrationType: string;
  endpointUrl?: string;
  authType: string;
  apiKeyMasked?: string;
  hasApiKey?: boolean;
  status: string;
  lastTestedAt?: string;
  lastTestResult?: string;
  createdAt: string;
}

export interface PagedResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  first: boolean;
  last: boolean;
}

export interface ApiResponse<T> {
  success: boolean;
  message: string;
  data: T;
  timestamp: string;
}

export interface CommercePageResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  last: boolean;
}

export interface Category {
  id: string;
  name: string;
  description?: string;
  active: boolean;
}

export interface Product {
  id: string;
  sellerId: string;
  storeName: string;
  categoryId?: string;
  categoryName?: string;
  sku: string;
  availableQuantity: number;
  title: string;
  description: string;
  price: number;
  currency: string;
  active: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface CartItem {
  id: string;
  productId: string;
  sku: string;
  title: string;
  unitPrice: number;
  currency: string;
  quantity: number;
  itemTotal: number;
}

export interface Cart {
  id: string;
  userId: string;
  items: CartItem[];
  totalAmount: number;
  currency: string;
  totalItems: number;
}

export type OrderStatus =
  | 'PENDING_PAYMENT'
  | 'CONFIRMED'
  | 'PROCESSING'
  | 'SHIPPED'
  | 'DELIVERED'
  | 'CANCELLED'
  | 'EXPIRED'
  | 'REFUNDED';

export interface OrderItem {
  id: string;
  sellerId: string;
  storeName: string;
  productId: string;
  sku: string;
  productTitle: string;
  unitPrice: number;
  quantity: number;
  discountAmount: number;
  subtotal: number;
  currency: string;
}

export interface Order {
  id: string;
  orderNumber: string;
  customerId: string;
  status: OrderStatus;
  totalAmount: number;
  currency: string;
  shippingAddress: string;
  items: OrderItem[];
  createdAt: string;
  updatedAt: string;
}

export interface Shipment {
  id: string;
  orderId: string;
  sellerId: string;
  storeName: string;
  carrier: string;
  trackingNumber: string;
  status: 'DISPATCHED' | 'IN_TRANSIT' | 'DELIVERED';
  shippedAt?: string;
  deliveredAt?: string;
  createdAt: string;
}

export interface ReturnRequest {
  id: string;
  orderId: string;
  customerId: string;
  sellerId: string;
  storeName: string;
  sellerSubtotal: number;
  multiSellerOrder: boolean;
  reason: string;
  status: 'REQUESTED' | 'APPROVED' | 'REJECTED' | 'RECEIVED' | 'COMPLETED';
  restockDecision?: 'RESTOCK' | 'QUARANTINE' | 'SCRAP';
  createdAt: string;
  updatedAt: string;
}

export interface InventoryRecord {
  id: string;
  sku: string;
  productId: string;
  sellerId: string;
  onHand: number;
  reserved: number;
  available: number;
  version: number;
  updatedAt: string;
}

export interface InventoryMovement {
  id: string;
  sku: string;
  quantityChange: number;
  previousOnHand: number;
  newOnHand: number;
  reasonCode: string;
  referenceId?: string;
  performedBy: string;
  createdAt: string;
}

export interface OperationalMetrics {
  totalOrders: number;
  totalRevenue: number;
  currency: string;
  ordersByStatus: Record<string, number>;
  lowStockItemCount: number;
  totalRegisteredUsers: number;
  pendingOutboxEvents: number;
}

export interface ChatAction {
  label: string;
  actionType: string;
  payload: string;
}

export interface ChatMessage {
  id: string;
  conversationId: string;
  sessionId: string;
  sender: 'USER' | 'ASSISTANT';
  content: string;
  intent: string;
  suggestedActions: ChatAction[];
  createdAt: string;
}

export interface ChatConversation {
  id: string;
  sessionId: string;
  userRole: string;
  title: string;
  messageCount: number;
  createdAt: string;
  updatedAt: string;
  messages: ChatMessage[];
}
