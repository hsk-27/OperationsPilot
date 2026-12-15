package com.operationspilot.purchaseorder;

import com.operationspilot.common.exception.ApiException;
import com.operationspilot.common.exception.BusinessRuleViolationException;
import com.operationspilot.common.tenant.TenantContext;
import com.operationspilot.inventory.service.InventoryService;
import com.operationspilot.purchaseorder.dto.*;
import com.operationspilot.purchaseorder.dto.CreatePurchaseOrderRequest.CreatePoLineRequest;
import com.operationspilot.purchaseorder.entity.PurchaseOrder;
import com.operationspilot.purchaseorder.repository.PurchaseOrderRepository;
import com.operationspilot.purchaseorder.service.PurchaseOrderService;
import com.operationspilot.supplier.entity.Supplier;
import com.operationspilot.supplier.repository.SupplierRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

public class PurchaseOrderServiceTest {

    private PurchaseOrderService purchaseOrderService;
    private final UUID tenantId = UUID.randomUUID();
    private final UUID supplierId = UUID.randomUUID();
    private final Map<UUID, PurchaseOrder> poStore = new HashMap<>();
    private final Map<UUID, Supplier> supplierStore = new HashMap<>();

    @BeforeEach
    public void setUp() {
        TenantContext.setCurrentTenant(tenantId);
        poStore.clear();
        supplierStore.clear();

        Supplier s = new Supplier(tenantId, "SUP-01", "Acme Supplies");
        s.setId(supplierId);
        supplierStore.put(supplierId, s);

        PurchaseOrderRepository poRepo = (PurchaseOrderRepository) Proxy.newProxyInstance(
                PurchaseOrderRepository.class.getClassLoader(),
                new Class<?>[]{PurchaseOrderRepository.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("save".equals(name)) {
                        PurchaseOrder po = (PurchaseOrder) args[0];
                        if (po.getId() == null) po.setId(UUID.randomUUID());
                        poStore.put(po.getId(), po);
                        return po;
                    }
                    if ("findByIdAndOrganizationId".equals(name)) {
                        UUID id = (UUID) args[0];
                        UUID orgId = (UUID) args[1];
                        PurchaseOrder po = poStore.get(id);
                        if (po != null && orgId.equals(po.getOrganizationId())) {
                            return Optional.of(po);
                        }
                        return Optional.empty();
                    }
                    if ("existsByOrganizationIdAndPurchaseOrderNumber".equals(name)) {
                        UUID orgId = (UUID) args[0];
                        String num = (String) args[1];
                        return poStore.values().stream()
                                .anyMatch(po -> orgId.equals(po.getOrganizationId()) && num.equalsIgnoreCase(po.getPurchaseOrderNumber()));
                    }
                    if ("findByOrganizationId".equals(name)) {
                        UUID orgId = (UUID) args[0];
                        List<PurchaseOrder> list = poStore.values().stream()
                                .filter(po -> orgId.equals(po.getOrganizationId()))
                                .toList();
                        return new PageImpl<>(list);
                    }
                    return null;
                }
        );

        SupplierRepository supRepo = (SupplierRepository) Proxy.newProxyInstance(
                SupplierRepository.class.getClassLoader(),
                new Class<?>[]{SupplierRepository.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("findByIdAndOrganizationId".equals(name)) {
                        UUID id = (UUID) args[0];
                        return Optional.ofNullable(supplierStore.get(id));
                    }
                    return null;
                }
        );

        purchaseOrderService = new PurchaseOrderService(poRepo, supRepo);
    }

    @AfterEach
    public void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Create purchase order with lines and verify total calculations")
    public void testCreatePurchaseOrder() {
        CreatePurchaseOrderRequest req = new CreatePurchaseOrderRequest();
        req.setPurchaseOrderNumber("PO-2026-001");
        req.setSupplierId(supplierId);
        req.setIssueDate(LocalDate.now());
        req.setCurrency("USD");

        CreatePoLineRequest line1 = new CreatePoLineRequest();
        line1.setDescription("Heavy Duty Steel Beam");
        line1.setQuantity(new BigDecimal("10.0000"));
        line1.setUnitPrice(new BigDecimal("200.00"));
        line1.setTaxRate(new BigDecimal("10.00")); // 10% tax = $200

        CreatePoLineRequest line2 = new CreatePoLineRequest();
        line2.setDescription("Industrial Fasteners Pack");
        line2.setQuantity(new BigDecimal("5.0000"));
        line2.setUnitPrice(new BigDecimal("100.00"));
        line2.setTaxRate(new BigDecimal("0.00"));

        req.setLines(List.of(line1, line2));

        PurchaseOrderDto dto = purchaseOrderService.createPurchaseOrder(req);
        assertNotNull(dto.getId());
        assertEquals("PO-2026-001", dto.getPurchaseOrderNumber());
        assertEquals(new BigDecimal("2500.00"), dto.getSubtotal()); // 2000 + 500
        assertEquals(new BigDecimal("200.00"), dto.getTaxAmount()); // 200 + 0
        assertEquals(new BigDecimal("2700.00"), dto.getTotalAmount()); // 2700
    }

    @Test
    @DisplayName("Create duplicate purchase order number throws 409 CONFLICT")
    public void testDuplicatePoNumber() {
        CreatePurchaseOrderRequest req1 = new CreatePurchaseOrderRequest();
        req1.setPurchaseOrderNumber("PO-DUPE");
        req1.setLines(List.of());
        purchaseOrderService.createPurchaseOrder(req1);

        CreatePurchaseOrderRequest req2 = new CreatePurchaseOrderRequest();
        req2.setPurchaseOrderNumber("PO-DUPE");
        req2.setLines(List.of());

        ApiException ex = assertThrows(ApiException.class, () -> purchaseOrderService.createPurchaseOrder(req2));
        assertEquals("DUPLICATE_PO_NUMBER", ex.getCode());
        assertEquals(409, ex.getStatus().value());
    }

    @Test
    @DisplayName("Purchase order totals and receipt status cannot be edited directly")
    public void testUpdatePurchaseOrderRejectsInconsistentTotalsAndStatus() {
        CreatePurchaseOrderRequest req = new CreatePurchaseOrderRequest();
        req.setPurchaseOrderNumber("PO-UPDATE");
        req.setLines(List.of());
        PurchaseOrderDto created = purchaseOrderService.createPurchaseOrder(req);

        UpdatePurchaseOrderRequest updateReq = new UpdatePurchaseOrderRequest();
        updateReq.setStatus("RECEIVED");
        updateReq.setTotalAmount(new BigDecimal("3500.00"));

        assertThrows(BusinessRuleViolationException.class,
                () -> purchaseOrderService.updatePurchaseOrder(created.getId(), updateReq));
        assertEquals("OPEN", purchaseOrderService.getPurchaseOrder(created.getId()).getStatus());
    }

    @Test
    @DisplayName("Receive purchase order restocks warehouse inventory for SKU-linked lines")
    public void testReceivePurchaseOrderRestocksInventory() {
        InventoryService mockInventory = org.mockito.Mockito.mock(InventoryService.class);
        PurchaseOrderRepository poRepo = (PurchaseOrderRepository) Proxy.newProxyInstance(
                PurchaseOrderRepository.class.getClassLoader(),
                new Class<?>[]{PurchaseOrderRepository.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("save".equals(name)) {
                        PurchaseOrder po = (PurchaseOrder) args[0];
                        if (po.getId() == null) po.setId(UUID.randomUUID());
                        poStore.put(po.getId(), po);
                        return po;
                    }
                    if ("findByIdAndOrganizationId".equals(name)) {
                        PurchaseOrder po = poStore.get(args[0]);
                        return Optional.ofNullable(po);
                    }
                    if ("existsByOrganizationIdAndPurchaseOrderNumber".equals(name)) {
                        return false;
                    }
                    return null;
                }
        );
        SupplierRepository supRepo = (SupplierRepository) Proxy.newProxyInstance(
                SupplierRepository.class.getClassLoader(),
                new Class<?>[]{SupplierRepository.class},
                (proxy, method, args) -> Optional.ofNullable(supplierStore.get(args[0]))
        );

        PurchaseOrderService serviceWithInventory = new PurchaseOrderService(poRepo, supRepo, mockInventory);

        CreatePurchaseOrderRequest req = new CreatePurchaseOrderRequest();
        req.setPurchaseOrderNumber("PO-WH-101");
        req.setSupplierId(supplierId);
        req.setCurrency("USD");

        CreatePoLineRequest line = new CreatePoLineRequest();
        line.setSku("SKU-AUDIO-PRO-BLK");
        line.setDescription("Noise Cancelling Headphones Pro");
        line.setQuantity(new BigDecimal("12.0000"));
        line.setUnitPrice(new BigDecimal("140.00"));
        line.setTaxRate(new BigDecimal("0.00"));
        req.setLines(List.of(line));

        PurchaseOrderDto created = serviceWithInventory.createPurchaseOrder(req);
        PurchaseOrderDto received = serviceWithInventory.receivePurchaseOrder(created.getId(), "admin@opspilot.io");

        assertEquals("RECEIVED", received.getStatus());
        org.mockito.Mockito.verify(mockInventory).receivePurchaseOrderStock(
                "SKU-AUDIO-PRO-BLK", 12, "PO-WH-101", "admin@opspilot.io", tenantId
        );
        assertThrows(BusinessRuleViolationException.class,
                () -> serviceWithInventory.receivePurchaseOrder(created.getId(), "admin@opspilot.io"));
    }

    @Test
    @DisplayName("Fractional warehouse quantities are rejected instead of truncated during receipt")
    public void testReceiveRejectsFractionalWarehouseQuantity() {
        InventoryService mockInventory = org.mockito.Mockito.mock(InventoryService.class);
        PurchaseOrderService serviceWithInventory = new PurchaseOrderService(
                purchaseOrderServiceRepository(), supplierRepositoryProxy(), mockInventory);

        CreatePurchaseOrderRequest req = new CreatePurchaseOrderRequest();
        req.setPurchaseOrderNumber("PO-WH-FRACTIONAL");
        req.setSupplierId(supplierId);
        CreatePoLineRequest line = new CreatePoLineRequest();
        line.setSku("SKU-AUDIO-PRO-BLK");
        line.setDescription("Fractional stock line");
        line.setQuantity(new BigDecimal("1.5"));
        line.setUnitPrice(new BigDecimal("10.00"));
        line.setTaxRate(BigDecimal.ZERO);
        req.setLines(List.of(line));

        PurchaseOrderDto created = serviceWithInventory.createPurchaseOrder(req);
        assertThrows(BusinessRuleViolationException.class,
                () -> serviceWithInventory.receivePurchaseOrder(created.getId(), "admin@opspilot.io"));
        org.mockito.Mockito.verifyNoInteractions(mockInventory);
    }

    private PurchaseOrderRepository purchaseOrderServiceRepository() {
        return (PurchaseOrderRepository) Proxy.newProxyInstance(
                PurchaseOrderRepository.class.getClassLoader(),
                new Class<?>[]{PurchaseOrderRepository.class},
                (proxy, method, args) -> {
                    if ("save".equals(method.getName())) {
                        PurchaseOrder po = (PurchaseOrder) args[0];
                        if (po.getId() == null) po.setId(UUID.randomUUID());
                        poStore.put(po.getId(), po);
                        return po;
                    }
                    if ("findByIdAndOrganizationId".equals(method.getName())) {
                        return Optional.ofNullable(poStore.get(args[0]));
                    }
                    if ("existsByOrganizationIdAndPurchaseOrderNumber".equals(method.getName())) return false;
                    return null;
                });
    }

    private SupplierRepository supplierRepositoryProxy() {
        return (SupplierRepository) Proxy.newProxyInstance(
                SupplierRepository.class.getClassLoader(),
                new Class<?>[]{SupplierRepository.class},
                (proxy, method, args) -> "findByIdAndOrganizationId".equals(method.getName())
                        ? Optional.ofNullable(supplierStore.get(args[0])) : null);
    }
}
