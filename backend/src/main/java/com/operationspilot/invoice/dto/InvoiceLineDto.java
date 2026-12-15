package com.operationspilot.invoice.dto;

import com.operationspilot.invoice.entity.InvoiceLine;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;

public class InvoiceLineDto {
    private UUID id;
    @Size(max = 500, message = "Line description cannot exceed 500 characters")
    private String description;
    @DecimalMin(value = "0.00", message = "Quantity must be non-negative")
    private BigDecimal quantity;
    @DecimalMin(value = "0.00", message = "Unit price must be non-negative")
    private BigDecimal unitPrice;
    @DecimalMin(value = "0.00", message = "Tax rate must be non-negative")
    private BigDecimal taxRate;
    @DecimalMin(value = "0.00", message = "Line total must be non-negative")
    private BigDecimal lineTotal;

    public InvoiceLineDto() {}

    public static InvoiceLineDto from(InvoiceLine line) {
        InvoiceLineDto dto = new InvoiceLineDto();
        dto.setId(line.getId());
        dto.setDescription(line.getDescription());
        dto.setQuantity(line.getQuantity());
        dto.setUnitPrice(line.getUnitPrice());
        dto.setTaxRate(line.getTaxRate());
        dto.setLineTotal(line.getLineTotal());
        return dto;
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public void setQuantity(BigDecimal quantity) {
        this.quantity = quantity;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }

    public void setUnitPrice(BigDecimal unitPrice) {
        this.unitPrice = unitPrice;
    }

    public BigDecimal getTaxRate() {
        return taxRate;
    }

    public void setTaxRate(BigDecimal taxRate) {
        this.taxRate = taxRate;
    }

    public BigDecimal getLineTotal() {
        return lineTotal;
    }

    public void setLineTotal(BigDecimal lineTotal) {
        this.lineTotal = lineTotal;
    }
}
