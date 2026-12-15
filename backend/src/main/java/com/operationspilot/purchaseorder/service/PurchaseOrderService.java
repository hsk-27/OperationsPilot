package com.operationspilot.purchaseorder.service;

import com.operationspilot.common.exception.ApiException;
import com.operationspilot.common.exception.BusinessRuleViolationException;
import com.operationspilot.common.exception.ResourceNotFoundException;
import com.operationspilot.common.response.PagedResponse;
import com.operationspilot.common.tenant.TenantContext;
import com.operationspilot.inventory.repository.InventoryRepository;
import com.operationspilot.inventory.service.InventoryService;
import com.operationspilot.purchaseorder.dto.CreatePurchaseOrderRequest;
import com.operationspilot.purchaseorder.dto.PurchaseOrderDto;
import com.operationspilot.purchaseorder.dto.UpdatePurchaseOrderRequest;
import com.operationspilot.purchaseorder.entity.PurchaseOrder;
import com.operationspilot.purchaseorder.entity.PurchaseOrderLine;
import com.operationspilot.purchaseorder.repository.PurchaseOrderRepository;
import com.operationspilot.supplier.repository.SupplierRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

@Service
public class PurchaseOrderService {

    private final PurchaseOrderRepository purchaseOrderRepository;
    private final SupplierRepository supplierRepository;
    private final InventoryService inventoryService;
    private InventoryRepository inventoryRepository;

    public PurchaseOrderService(PurchaseOrderRepository purchaseOrderRepository, SupplierRepository supplierRepository) {
        this(purchaseOrderRepository, supplierRepository, null);
    }

    @Autowired
    public PurchaseOrderService(PurchaseOrderRepository purchaseOrderRepository,
                                SupplierRepository supplierRepository,
                                @Autowired(required = false) InventoryService inventoryService) {
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.supplierRepository = supplierRepository;
        this.inventoryService = inventoryService;
    }

    @Autowired(required = false)
    public void setInventoryRepository(InventoryRepository inventoryRepository) {
        this.inventoryRepository = inventoryRepository;
    }

    @Transactional(readOnly = true)
    public PagedResponse<PurchaseOrderDto> getPurchaseOrders(Pageable pageable) {
        UUID orgId = TenantContext.requireCurrentTenant();
        Page<PurchaseOrder> page = purchaseOrderRepository.findByOrganizationId(orgId, pageable);
        return PagedResponse.from(page.map(PurchaseOrderDto::from));
    }

    @Transactional(readOnly = true)
    public PurchaseOrderDto getPurchaseOrder(UUID id) {
        UUID orgId = TenantContext.requireCurrentTenant();
        PurchaseOrder po = purchaseOrderRepository.findByIdAndOrganizationId(id, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("PurchaseOrder", id));
        return PurchaseOrderDto.from(po);
    }

    @Transactional
    public PurchaseOrderDto createPurchaseOrder(CreatePurchaseOrderRequest request) {
        UUID orgId = TenantContext.requireCurrentTenant();
        String poNumber = request.getPurchaseOrderNumber().trim();

        if (purchaseOrderRepository.existsByOrganizationIdAndPurchaseOrderNumber(orgId, poNumber)) {
            throw new ApiException("Purchase order number '" + poNumber + "' already exists", HttpStatus.CONFLICT, "DUPLICATE_PO_NUMBER");
        }

        if (request.getSupplierId() != null) {
            supplierRepository.findByIdAndOrganizationId(request.getSupplierId(), orgId)
                    .orElseThrow(() -> new ResourceNotFoundException("Supplier", request.getSupplierId()));
        }

        PurchaseOrder po = new PurchaseOrder(
                orgId,
                request.getSupplierId(),
                poNumber,
                request.getIssueDate(),
                request.getCurrency()
        );

        BigDecimal subtotal = BigDecimal.ZERO;
        BigDecimal taxTotal = BigDecimal.ZERO;

        if (request.getLines() != null) {
            for (var lineReq : request.getLines()) {
                BigDecimal lineAmount = lineReq.getQuantity().multiply(lineReq.getUnitPrice()).setScale(2, RoundingMode.HALF_UP);
                BigDecimal lineTax = lineReq.getTaxRate() != null && lineReq.getTaxRate().compareTo(BigDecimal.ZERO) > 0
                        ? lineAmount.multiply(lineReq.getTaxRate()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO;

                subtotal = subtotal.add(lineAmount);
                taxTotal = taxTotal.add(lineTax);

                PurchaseOrderLine line = new PurchaseOrderLine(
                        lineReq.getDescription(),
                        lineReq.getQuantity(),
                        lineReq.getUnitPrice(),
                        lineReq.getTaxRate(),
                        lineAmount
                );
                line.setSku(lineReq.getSku());
                po.addLine(line);
            }
        }

        po.setSubtotal(subtotal);
        po.setTaxAmount(taxTotal);
        po.setTotalAmount(subtotal.add(taxTotal));

        po = purchaseOrderRepository.save(po);
        return PurchaseOrderDto.from(po);
    }

    @Transactional
    public PurchaseOrderDto updatePurchaseOrder(UUID id, UpdatePurchaseOrderRequest request) {
        UUID orgId = TenantContext.requireCurrentTenant();
        PurchaseOrder po = loadLockedPurchaseOrder(id, orgId);

        if (!"OPEN".equalsIgnoreCase(po.getStatus())) {
            throw new BusinessRuleViolationException("Only OPEN purchase orders can be updated");
        }

        if (request.getStatus() != null && !request.getStatus().isBlank()) {
            if (!"CANCELLED".equalsIgnoreCase(request.getStatus().trim())) {
                throw new BusinessRuleViolationException("Use the receive endpoint to mark a purchase order RECEIVED");
            }
            po.setStatus("CANCELLED");
        }
        if (request.getTotalAmount() != null) {
            if (request.getTotalAmount().compareTo(po.getTotalAmount()) != 0) {
                throw new BusinessRuleViolationException("Purchase order totals are calculated from line items and cannot be edited directly");
            }
        }
        if (request.getSupplierId() != null) {
            supplierRepository.findByIdAndOrganizationId(request.getSupplierId(), orgId)
                    .orElseThrow(() -> new ResourceNotFoundException("Supplier", request.getSupplierId()));
            po.setSupplierId(request.getSupplierId());
        }
        po.setUpdatedAt(Instant.now());
        po = purchaseOrderRepository.save(po);
        return PurchaseOrderDto.from(po);
    }

    @Transactional
    public PurchaseOrderDto receivePurchaseOrder(UUID id, String performedBy) {
        UUID orgId = TenantContext.requireCurrentTenant();
        PurchaseOrder po = loadLockedPurchaseOrder(id, orgId);

        if ("RECEIVED".equalsIgnoreCase(po.getStatus())) {
            throw new BusinessRuleViolationException("Purchase order " + po.getPurchaseOrderNumber() + " has already been received");
        }
        if ("CANCELLED".equalsIgnoreCase(po.getStatus())) {
            throw new BusinessRuleViolationException("Cannot receive a cancelled purchase order");
        }

        // Fail loudly before marking PO RECEIVED if any SKU-linked line references an unknown or out-of-tenant inventory SKU
        if (inventoryRepository != null && po.getLines() != null) {
            for (PurchaseOrderLine line : po.getLines()) {
                if (line.getSku() != null && !line.getSku().isBlank()) {
                    String normalizedSku = line.getSku().toUpperCase().trim();
                    var invOpt = inventoryRepository.findBySku(normalizedSku);
                    if (invOpt.isEmpty()) {
                        throw new BusinessRuleViolationException(
                                "Cannot receive PO line referencing unknown warehouse SKU: " + normalizedSku);
                    }
                    if (inventoryService != null && !inventoryService.isInventoryAccessibleToOrganization(invOpt.get(), orgId)) {
                        throw new BusinessRuleViolationException(
                                "Cannot receive PO line referencing SKU outside organization warehouse scope: " + normalizedSku);
                    }
                }
            }
        }

        if (inventoryService != null && po.getLines() != null) {
            for (PurchaseOrderLine line : po.getLines()) {
                if (line.getSku() != null && !line.getSku().isBlank() && line.getQuantity() != null) {
                    int qty;
                    try {
                        qty = line.getQuantity().intValueExact();
                    } catch (ArithmeticException ex) {
                        throw new BusinessRuleViolationException(
                                "Warehouse SKU receipt quantities must be whole numbers: " + line.getSku());
                    }
                    if (qty <= 0) {
                        throw new BusinessRuleViolationException("Warehouse SKU receipt quantities must be positive: " + line.getSku());
                    }
                    boolean stocked = inventoryService.receivePurchaseOrderStock(
                            line.getSku(), qty, po.getPurchaseOrderNumber(), performedBy, orgId);
                    if (!stocked && inventoryRepository != null) {
                        throw new BusinessRuleViolationException(
                                "Failed to receive warehouse stock for SKU: " + line.getSku());
                    }
                }
            }
        }

        po.setStatus("RECEIVED");
        po.setUpdatedAt(Instant.now());
        po = purchaseOrderRepository.save(po);

        return PurchaseOrderDto.from(po);
    }

    private PurchaseOrder loadLockedPurchaseOrder(UUID id, UUID orgId) {
        var locked = purchaseOrderRepository.findByIdAndOrganizationIdWithLock(id, orgId);
        if (locked != null && locked.isPresent()) {
            return locked.get();
        }
        return purchaseOrderRepository.findByIdAndOrganizationId(id, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("PurchaseOrder", id));
    }
}
