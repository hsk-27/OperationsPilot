package com.operationspilot.common.config;

import com.operationspilot.approval.entity.ApprovalTask;
import com.operationspilot.approval.repository.ApprovalTaskRepository;
import com.operationspilot.identity.domain.Role;
import com.operationspilot.identity.domain.User;
import com.operationspilot.identity.repository.UserRepository;
import com.operationspilot.invoice.entity.ApprovalStatus;
import com.operationspilot.invoice.entity.Invoice;
import com.operationspilot.invoice.entity.InvoiceLine;
import com.operationspilot.invoice.entity.ProcessingStatus;
import com.operationspilot.invoice.entity.ValidationStatus;
import com.operationspilot.invoice.repository.InvoiceRepository;
import com.operationspilot.organization.entity.Organization;
import com.operationspilot.organization.entity.OrganizationMembership;
import com.operationspilot.organization.repository.OrganizationMembershipRepository;
import com.operationspilot.organization.repository.OrganizationRepository;
import com.operationspilot.purchaseorder.entity.PurchaseOrder;
import com.operationspilot.purchaseorder.entity.PurchaseOrderLine;
import com.operationspilot.purchaseorder.repository.PurchaseOrderRepository;
import com.operationspilot.supplier.entity.Supplier;
import com.operationspilot.supplier.repository.SupplierRepository;
import com.operationspilot.workflow.service.WorkflowEngineService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Component
public class DataSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    private final UserRepository userRepository;
    private final OrganizationRepository organizationRepository;
    private final OrganizationMembershipRepository membershipRepository;
    private final SupplierRepository supplierRepository;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final InvoiceRepository invoiceRepository;
    private final ApprovalTaskRepository approvalTaskRepository;
    private final WorkflowEngineService workflowEngineService;
    private final PasswordEncoder passwordEncoder;

    @Value("${operationspilot.demo.seed-enabled:true}")
    private boolean seedEnabled = true;

    public DataSeeder(
            UserRepository userRepository,
            OrganizationRepository organizationRepository,
            OrganizationMembershipRepository membershipRepository,
            SupplierRepository supplierRepository,
            PurchaseOrderRepository purchaseOrderRepository,
            InvoiceRepository invoiceRepository,
            ApprovalTaskRepository approvalTaskRepository,
            WorkflowEngineService workflowEngineService,
            PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.organizationRepository = organizationRepository;
        this.membershipRepository = membershipRepository;
        this.supplierRepository = supplierRepository;
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.invoiceRepository = invoiceRepository;
        this.approvalTaskRepository = approvalTaskRepository;
        this.workflowEngineService = workflowEngineService;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional
    public void run(String... args) {
        if (!seedEnabled) {
            log.info("Demo seed disabled (operationspilot.demo.seed-enabled=false). Skipping DataSeeder.");
            return;
        }
        if (organizationRepository.count() > 0) {
            log.info("Organizations already seeded. Skipping initial tenant seed.");
            return;
        }

        log.info("Seeding unified OperationsPilot tenant, Accounts Payable, and Procurement data...");

        Organization org = new Organization("Global Logistics Enterprise", "global-logistics");
        org.setDefaultCurrency("USD");
        org = organizationRepository.save(org);

        String encodedPass = passwordEncoder.encode("Password123!");

        User owner = createOrAttachOrgUser(org.getId(), "admin@opspilot.io", encodedPass, "Eleanor", "Vance", Role.OWNER);
        User approver = createOrAttachOrgUser(org.getId(), "approver@opspilot.io", encodedPass, "Marcus", "Sterling", Role.APPROVER);
        createOrAttachOrgUser(org.getId(), "operator@opspilot.io", encodedPass, "David", "Chen", Role.OPERATOR);
        createOrAttachOrgUser(org.getId(), "viewer@opspilot.io", encodedPass, "Sophia", "Rodriguez", Role.VIEWER);

        // Attach pre-seeded commerce personas (V3__seed_data.sql) into the unified tenant
        attachExistingUserIfPresent(org.getId(), "admin@stockflow.com", Role.ADMIN);
        attachExistingUserIfPresent(org.getId(), "seller@stockflow.com", Role.SELLER);
        attachExistingUserIfPresent(org.getId(), "customer@stockflow.com", Role.CUSTOMER);

        workflowEngineService.seedDefaultWorkflowForOrganization(org.getId(), owner.getId());

        Supplier s1 = supplierRepository.save(new Supplier(
                org.getId(),
                "SUP-ACME-01",
                "Acme Industrial Supplies Ltd",
                "US-99238472",
                "billing@acme.com",
                "100 Industrial Parkway, Austin, TX",
                "USD"
        ));

        Supplier s2 = supplierRepository.save(new Supplier(
                org.getId(),
                "SUP-CLOUD-02",
                "CloudScale Hosting Inc",
                "US-11823901",
                "accounts@cloudscale.io",
                "500 Server Drive, Seattle, WA",
                "USD"
        ));

        Supplier s3 = supplierRepository.save(new Supplier(
                org.getId(),
                "SUP-APEX-03",
                "Apex Office Essentials",
                "US-44719283",
                "invoices@apexoffice.com",
                "77 Commerce Blvd, Chicago, IL",
                "USD"
        ));

        PurchaseOrder po1 = new PurchaseOrder(org.getId(), s1.getId(), "PO-2026-9001", LocalDate.now().minusDays(10), "USD");
        PurchaseOrderLine po1Line = new PurchaseOrderLine("High-capacity industrial pump unit", BigDecimal.valueOf(2), new BigDecimal("5000.00"), new BigDecimal("18.00"), new BigDecimal("10000.00"));
        po1.addLine(po1Line);
        po1.setSubtotal(new BigDecimal("10000.00"));
        po1.setTaxAmount(new BigDecimal("1800.00"));
        po1.setTotalAmount(new BigDecimal("11800.00"));
        po1 = purchaseOrderRepository.save(po1);

        PurchaseOrder po2 = new PurchaseOrder(org.getId(), s2.getId(), "PO-2026-9002", LocalDate.now().minusDays(5), "USD");
        po2.addLine(new PurchaseOrderLine("Dedicated Kubernetes cloud cluster compute", BigDecimal.ONE, new BigDecimal("3000.00"), new BigDecimal("18.00"), new BigDecimal("3000.00")));
        po2.setSubtotal(new BigDecimal("3000.00"));
        po2.setTaxAmount(new BigDecimal("540.00"));
        po2.setTotalAmount(new BigDecimal("3540.00"));
        po2 = purchaseOrderRepository.save(po2);

        // Warehouse replenishment PO linked directly to Commerce SKU
        PurchaseOrder po3 = new PurchaseOrder(org.getId(), s3.getId(), "PO-2026-9003", LocalDate.now().minusDays(3), "USD");
        PurchaseOrderLine po3Line = new PurchaseOrderLine("Noise Cancelling Headphones Pro (Bulk Replenishment)", BigDecimal.valueOf(10), new BigDecimal("120.00"), BigDecimal.ZERO, new BigDecimal("1200.00"));
        po3Line.setSku("SKU-AUDIO-PRO-BLK");
        po3.addLine(po3Line);
        po3.setSubtotal(new BigDecimal("1200.00"));
        po3.setTaxAmount(BigDecimal.ZERO);
        po3.setTotalAmount(new BigDecimal("1200.00"));
        purchaseOrderRepository.save(po3);

        Invoice inv1 = new Invoice(org.getId(), "INV-ACME-2026-001", null);
        inv1.setSupplierId(s1.getId());
        inv1.setPurchaseOrderId(po1.getId());
        inv1.setInvoiceDate(LocalDate.now().minusDays(8));
        inv1.setDueDate(LocalDate.now().plusDays(22));
        inv1.setCurrency("USD");
        inv1.setSubtotal(new BigDecimal("10000.00"));
        inv1.setTaxAmount(new BigDecimal("1800.00"));
        inv1.setTotalAmount(new BigDecimal("11800.00"));
        inv1.setValidationStatus(ValidationStatus.PASSED);
        inv1.setApprovalStatus(ApprovalStatus.APPROVED);
        inv1.setProcessingStatus(ProcessingStatus.EXPORTED);
        inv1.addLine(new InvoiceLine("High-capacity industrial pump unit", BigDecimal.valueOf(2), new BigDecimal("5000.00"), new BigDecimal("18.00"), new BigDecimal("10000.00")));
        invoiceRepository.save(inv1);

        Invoice inv2 = new Invoice(org.getId(), "INV-CLOUD-2026-442", null);
        inv2.setSupplierId(s2.getId());
        inv2.setPurchaseOrderId(po2.getId());
        inv2.setInvoiceDate(LocalDate.now().minusDays(2));
        inv2.setDueDate(LocalDate.now().plusDays(28));
        inv2.setCurrency("USD");
        inv2.setSubtotal(new BigDecimal("3000.00"));
        inv2.setTaxAmount(new BigDecimal("540.00"));
        inv2.setTotalAmount(new BigDecimal("3540.00"));
        inv2.setValidationStatus(ValidationStatus.PASSED);
        inv2.setApprovalStatus(ApprovalStatus.PENDING);
        inv2.setProcessingStatus(ProcessingStatus.PENDING_APPROVAL);
        inv2.addLine(new InvoiceLine("Dedicated Kubernetes cloud cluster compute", BigDecimal.ONE, new BigDecimal("3000.00"), new BigDecimal("18.00"), new BigDecimal("3000.00")));
        inv2 = invoiceRepository.save(inv2);

        ApprovalTask task = new ApprovalTask(org.getId(), null, null, inv2.getId(), approver.getId(), "APPROVER");
        approvalTaskRepository.save(task);

        Invoice inv3 = new Invoice(org.getId(), "INV-APEX-9912", null);
        inv3.setSupplierId(s3.getId());
        inv3.setInvoiceDate(LocalDate.now().minusDays(1));
        inv3.setDueDate(LocalDate.now().plusDays(14));
        inv3.setCurrency("USD");
        inv3.setSubtotal(new BigDecimal("450.00"));
        inv3.setTaxAmount(new BigDecimal("50.00"));
        inv3.setTotalAmount(new BigDecimal("600.00"));
        inv3.setValidationStatus(ValidationStatus.FAILED);
        inv3.setApprovalStatus(ApprovalStatus.NOT_REQUIRED);
        inv3.setProcessingStatus(ProcessingStatus.NEEDS_REVIEW);
        inv3.addLine(new InvoiceLine("Ergonomic office mesh chairs", BigDecimal.valueOf(3), new BigDecimal("150.00"), BigDecimal.ZERO, new BigDecimal("450.00")));
        invoiceRepository.save(inv3);

        log.info("Unified OperationsPilot seed complete: org={}, AP + Commerce users, 3 suppliers, 3 POs, 3 invoices.", org.getName());
    }

    private User createOrAttachOrgUser(UUID orgId, String email, String encodedPass, String first, String last, Role role) {
        User user = userRepository.findByEmailIgnoreCase(email).orElseGet(() -> {
            User created = new User(email, encodedPass, first, last);
            created.setRole(role);
            return userRepository.save(created);
        });
        if (!membershipRepository.existsByOrganizationIdAndUserId(orgId, user.getId())) {
            membershipRepository.save(new OrganizationMembership(orgId, user.getId(), role));
        }
        return user;
    }

    private void attachExistingUserIfPresent(UUID orgId, String email, Role role) {
        userRepository.findByEmailIgnoreCase(email).ifPresent(user -> {
            if (!membershipRepository.existsByOrganizationIdAndUserId(orgId, user.getId())) {
                membershipRepository.save(new OrganizationMembership(orgId, user.getId(), role));
            }
        });
    }
}
