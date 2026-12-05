package com.ebs.biocrop.entity;

import org.springframework.data.mongodb.core.mapping.Field;
import java.math.BigDecimal;

/** One independently addressable purchase line and its immutable checkout-time values. */
public class OrderItem {
    @Field(write = Field.Write.ALWAYS) private String itemOrderId;
    @Field(write = Field.Write.ALWAYS) private String sellerFulfillmentId;
    @Field(write = Field.Write.ALWAYS) private String sellerId;
    @Field(write = Field.Write.ALWAYS) private String productId;
    @Field(write = Field.Write.ALWAYS) private String categoryId;
    @Field(write = Field.Write.ALWAYS) private String variantId;
    @Field(write = Field.Write.ALWAYS) private String productCode;
    @Field(write = Field.Write.ALWAYS) private String productSku;
    @Field(write = Field.Write.ALWAYS) private String variantSku;
    @Field(write = Field.Write.ALWAYS) private VariantSnapshot variantSnapshot = new VariantSnapshot();
    @Field(write = Field.Write.ALWAYS) private Order.ProductSnapshot productSnapshot = new Order.ProductSnapshot();
    @Field(write = Field.Write.ALWAYS) private Integer quantity = 0;
    @Field(write = Field.Write.ALWAYS) private BigDecimal listPrice = BigDecimal.ZERO;
    @Field(write = Field.Write.ALWAYS) private BigDecimal discountAmount = BigDecimal.ZERO;
    @Field(write = Field.Write.ALWAYS) private BigDecimal discountPercentage;
    @Field(write = Field.Write.ALWAYS) private BigDecimal unitPrice = BigDecimal.ZERO;
    @Field(write = Field.Write.ALWAYS) private BigDecimal taxAmount;
    @Field(write = Field.Write.ALWAYS) private BigDecimal lineTotal = BigDecimal.ZERO;
    @Field(write = Field.Write.ALWAYS) private BigDecimal sellerWillGet = BigDecimal.ZERO;
    @Field(write = Field.Write.ALWAYS) private BigDecimal advanceAllocatedAtCheckout = BigDecimal.ZERO;
    @Field(write = Field.Write.ALWAYS) private BigDecimal codDueAtCheckout = BigDecimal.ZERO;
    @Field(write = Field.Write.ALWAYS) private String itemStatus = "PENDING_PAYMENT";
    @Field(write = Field.Write.ALWAYS) private Order.ItemCancellation cancellation = new Order.ItemCancellation();

    public String getItemOrderId() { return itemOrderId; }
    public void setItemOrderId(String value) { itemOrderId = value; }
    @org.springframework.data.annotation.Transient @com.fasterxml.jackson.annotation.JsonIgnore public String getId() { return itemOrderId; }
    public void setId(String value) { itemOrderId = value; }
    public String getSellerFulfillmentId() { return sellerFulfillmentId; }
    public void setSellerFulfillmentId(String value) { sellerFulfillmentId = value; }
    public String getSellerId() { return sellerId; }
    public void setSellerId(String value) { sellerId = value; }
    public String getProductId() { return productId; }
    public void setProductId(String value) { productId = value; }
    public String getCategoryId() { return categoryId; }
    public void setCategoryId(String value) { categoryId = value; }
    public String getVariantId() { return variantId; }
    public void setVariantId(String value) { variantId = value; }
    public String getProductCode() { return productCode; }
    public void setProductCode(String value) { productCode = value; }
    public String getProductSku() { return productSku; }
    public void setProductSku(String value) { productSku = value; }
    public String getVariantSku() { return variantSku; }
    public void setVariantSku(String value) { variantSku = value; }
    public VariantSnapshot getVariantSnapshot() { return variantSnapshot; }
    public void setVariantSnapshot(VariantSnapshot value) { variantSnapshot = value == null ? new VariantSnapshot() : value; }
    public Order.ProductSnapshot getProductSnapshot() { return productSnapshot; }
    public void setProductSnapshot(Order.ProductSnapshot value) { productSnapshot = value == null ? new Order.ProductSnapshot() : value; }
    public Integer getQuantity() { return quantity; }
    public void setQuantity(Integer value) { quantity = value == null ? 0 : value; }
    public BigDecimal getListPrice() { return listPrice; }
    public void setListPrice(BigDecimal value) { listPrice = zero(value); }
    public BigDecimal getDiscountAmount() { return discountAmount; }
    public void setDiscountAmount(BigDecimal value) { discountAmount = zero(value); }
    public BigDecimal getDiscountPercentage() { return discountPercentage; }
    public void setDiscountPercentage(BigDecimal value) { discountPercentage = value; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public void setUnitPrice(BigDecimal value) { unitPrice = zero(value); }
    public BigDecimal getTaxAmount() { return taxAmount; }
    public void setTaxAmount(BigDecimal value) { taxAmount = value; }
    public BigDecimal getLineTotal() { return lineTotal; }
    public void setLineTotal(BigDecimal value) { lineTotal = zero(value); }
    public BigDecimal getSellerWillGet() { return sellerWillGet; }
    public void setSellerWillGet(BigDecimal value) { sellerWillGet = zero(value); }
    public BigDecimal getAdvanceAllocatedAtCheckout() { return advanceAllocatedAtCheckout; }
    public void setAdvanceAllocatedAtCheckout(BigDecimal value) { advanceAllocatedAtCheckout = zero(value); }
    public BigDecimal getCodDueAtCheckout() { return codDueAtCheckout; }
    public void setCodDueAtCheckout(BigDecimal value) { codDueAtCheckout = zero(value); }
    public String getItemStatus() { return itemStatus; }
    public void setItemStatus(String value) { itemStatus = value; }
    public Order.ItemCancellation getCancellation() { return cancellation; }
    public void setCancellation(Order.ItemCancellation value) { cancellation = value == null ? new Order.ItemCancellation() : value; }

    private static BigDecimal zero(BigDecimal value) { return value == null ? BigDecimal.ZERO : value; }

    /** Variant identity and packaging values copied at checkout so catalog edits cannot rewrite order history. */
    public static class VariantSnapshot {
        @Field(write = Field.Write.ALWAYS) private String label;
        @Field(write = Field.Write.ALWAYS) private String unit;
        @Field(write = Field.Write.ALWAYS) private Integer packSize;
        @Field(write = Field.Write.ALWAYS) private String packSizeUnit;
        @Field(write = Field.Write.ALWAYS) private Integer packQuantity;
        @Field(write = Field.Write.ALWAYS) private BigDecimal swg = BigDecimal.ZERO;
        @Field(write = Field.Write.ALWAYS) private Double lengthCm;
        @Field(write = Field.Write.ALWAYS) private Double breadthCm;
        @Field(write = Field.Write.ALWAYS) private Double heightCm;
        @Field(write = Field.Write.ALWAYS) private Double productWeightGrams;

        public String getLabel() { return label; }
        public void setLabel(String value) { label = value; }
        public String getUnit() { return unit; }
        public void setUnit(String value) { unit = value; }
        public Integer getPackSize() { return packSize; }
        public void setPackSize(Integer value) { packSize = value; }
        public String getPackSizeUnit() { return packSizeUnit; }
        public void setPackSizeUnit(String value) { packSizeUnit = value; }
        public Integer getPackQuantity() { return packQuantity; }
        public void setPackQuantity(Integer value) { packQuantity = value; }
        public BigDecimal getSwg() { return swg; }
        public void setSwg(BigDecimal value) { swg = value == null ? BigDecimal.ZERO : value; }
        public Double getLengthCm() { return lengthCm; }
        public void setLengthCm(Double value) { lengthCm = value; }
        public Double getBreadthCm() { return breadthCm; }
        public void setBreadthCm(Double value) { breadthCm = value; }
        public Double getHeightCm() { return heightCm; }
        public void setHeightCm(Double value) { heightCm = value; }
        public Double getProductWeightGrams() { return productWeightGrams; }
        public void setProductWeightGrams(Double value) { productWeightGrams = value; }

        /** Copies normalized cm dimensions and gram weight from a catalog variant at checkout. */
        public static void applyPackageFromVariant(VariantSnapshot snapshot, ProductVariant variant) {
            if (snapshot == null || variant == null) return;
            if (variant.getProductWeight() != null && Double.isFinite(variant.getProductWeight()) && variant.getProductWeight() > 0) {
                String wUnit = variant.getProductWeightUnit() == null ? "g" : variant.getProductWeightUnit().trim().toLowerCase(java.util.Locale.ROOT);
                double grams = "kg".equals(wUnit) ? variant.getProductWeight() * 1000.0 : variant.getProductWeight();
                snapshot.setProductWeightGrams(Math.round(grams * 100.0) / 100.0);
            }
            if (variant.getDimensions() != null) {
                for (ProductDimensions d : variant.getDimensions()) {
                    if (d == null || d.getLength() == null || d.getWidth() == null || d.getHeight() == null) continue;
                    if (d.getLength() <= 0 || d.getWidth() <= 0 || d.getHeight() <= 0) continue;
                    double factor = toCmFactor(d.getUnit());
                    snapshot.setLengthCm(round2(d.getLength() * factor));
                    snapshot.setBreadthCm(round2(d.getWidth() * factor));
                    snapshot.setHeightCm(round2(d.getHeight() * factor));
                    break;
                }
            }
        }

        private static double toCmFactor(String unit) {
            if (unit == null || unit.isBlank()) return 1.0;
            String u = unit.trim().toLowerCase(java.util.Locale.ROOT);
            return switch (u) {
                case "mm", "millimeter", "millimeters" -> 0.1;
                case "m", "meter", "meters" -> 100.0;
                case "in", "inch", "inches" -> 2.54;
                default -> 1.0; // cm
            };
        }

        private static double round2(double v) {
            return Math.round(v * 100.0) / 100.0;
        }
    }
}
