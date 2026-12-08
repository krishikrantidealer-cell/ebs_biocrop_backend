package com.ebs.biocrop.entity;

import com.ebs.biocrop.entity.enums.UserRole;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Document(collection = "users")
public class User {

    @Id
    private String id;

    @Indexed(unique = true, name = "uniq_user_phone")
    private String phoneNumber;

    private String email;
    private String passwordHash;
    private String passwordResetTokenHash;
    private LocalDateTime passwordResetExpiresAt;

    private String firstName;
    private String lastName;
    private String shopName;
    private String brandName;
    private String shopImage;
    /** Stable, system-assigned readable code used as the seller prefix in product SKUs. */
    private String sellerCode;
    /** Atomic per-seller counter used to issue stable seller product codes. */
    private Long productCodeSequence;
    /** Atomic per-seller counter used to issue seller order numbers. */
    private Long orderNumberSequence;
    private Boolean isVerified = false;
    private Boolean isProfileComplete = false;
    private UserRole role = UserRole.ROLE_CUSTOMER;
    private List<Address> shippingAddresses = new ArrayList<>();
    private List<Address> warehouseAddresses = new ArrayList<>();
    
    private Address address;
    
    private Boolean isBlocked = false;
    private String notes;
    private List<String> notesHistory = new ArrayList<>();
    private String status;
    private Integer whatsappSequence = 0;
    
    private Boolean isDeleted = false;
    private Integer monthlyTarget;
    private String preferredLanguage;
    private String gstNumber;
    private String panNumber;
    private String licenceNo;
    private List<String> licenceImage = new ArrayList<>();
    private String gstCertificate;
    private String panCard;
    private String aadhaarCard;
    private String agreement;
    // Reserved seller-schema placeholders; payout data is intentionally not collected or exposed yet.
    private Map<String, Object> bankDetails;
    private Map<String, Object> settlementTerms;
    private String pricingModel;
    private Double commissionPercentage;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private Integer tokenVersion = 0;
    private Set<String> permissions = new LinkedHashSet<>();

    private TouchPoint firstTouchAttribution;

    @Version
    private Integer version;

    public User() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
    }

    public User(String phoneNumber, UserRole role) {
        this();
        this.phoneNumber = phoneNumber;
        this.role = role != null ? role : UserRole.ROLE_CUSTOMER;
        if (this.role == UserRole.ROLE_CUSTOMER || this.role == UserRole.ROLE_SELLER) {
            this.status = "ACTIVE";
        }
        if (this.role == UserRole.ROLE_SELLER) {
            this.productCodeSequence = 0L;
            this.orderNumberSequence = 0L;
            this.bankDetails = defaultBankDetails();
            this.settlementTerms = defaultSettlementTerms();
            this.pricingModel = "MARKETPLACE";
            this.commissionPercentage = 0.0;
            this.isVerified = null;
            this.whatsappSequence = null;
        } else if (this.role == UserRole.ROLE_SALES_AGENT || this.role == UserRole.ROLE_MARKETING) {
            if (status == null || status.isBlank()) status = "ACTIVE";
            if (isBlocked == null) isBlocked = false;
            if (isDeleted == null) isDeleted = false;
            isVerified = true;
            isProfileComplete = true;
            whatsappSequence = null;
            productCodeSequence = null;
            orderNumberSequence = null;
        } else if (this.role == UserRole.ROLE_ADMIN) {
            this.isVerified = null;
            this.isProfileComplete = true;
            this.isBlocked = null;
            this.isDeleted = null;
            this.whatsappSequence = null;
        }
    }

    public static User newCustomer(String phoneNumber) {
        return new User(phoneNumber, UserRole.ROLE_CUSTOMER);
    }

    public static User newSeller(String phoneNumber, String email) {
        User seller = new User(phoneNumber, UserRole.ROLE_SELLER);
        seller.setEmail(email);
        return seller;
    }

    private static Map<String, Object> defaultBankDetails() {
        Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("accountHolderName", null);
        details.put("bankName", null);
        details.put("accountNumber", null);
        details.put("ifscCode", null);
        details.put("branch", null);
        details.put("upiId", null);
        details.put("cancelledCheque", null);
        details.put("isVerified", false);
        return details;
    }

    private static Map<String, Object> defaultSettlementTerms() {
        Map<String, Object> terms = new java.util.LinkedHashMap<>();
        terms.put("commissionPercentage", 0);
        terms.put("settlementCycle", null);
        terms.put("payoutStatus", null);
        return terms;
    }

    public static User newAdmin(String phoneNumber, String email) {
        User admin = new User(phoneNumber, UserRole.ROLE_ADMIN);
        admin.setEmail(email);
        return admin;
    }

    // Getters and Setters

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getPhoneNumber() { return phoneNumber; }
    public void setPhoneNumber(String phoneNumber) { this.phoneNumber = phoneNumber; }

    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public String getPasswordResetTokenHash() { return passwordResetTokenHash; }
    public void setPasswordResetTokenHash(String passwordResetTokenHash) { this.passwordResetTokenHash = passwordResetTokenHash; }
    public LocalDateTime getPasswordResetExpiresAt() { return passwordResetExpiresAt; }
    public void setPasswordResetExpiresAt(LocalDateTime passwordResetExpiresAt) { this.passwordResetExpiresAt = passwordResetExpiresAt; }

    public String getFirstName() { return firstName; }
    public void setFirstName(String firstName) { this.firstName = firstName; }

    public String getLastName() { return lastName; }
    public void setLastName(String lastName) { this.lastName = lastName; }

    public String getShopName() { return shopName; }
    public void setShopName(String shopName) { this.shopName = shopName; }
    public String getBrandName() { return brandName; }
    public void setBrandName(String brandName) { this.brandName = brandName; }
    public String getSellerCode() { return sellerCode; }
    public void setSellerCode(String sellerCode) { this.sellerCode = sellerCode; }
    public Long getProductCodeSequence() { return productCodeSequence; }
    public void setProductCodeSequence(Long productCodeSequence) { this.productCodeSequence = productCodeSequence; }
    public Long getOrderNumberSequence() { return orderNumberSequence; }
    public void setOrderNumberSequence(Long orderNumberSequence) { this.orderNumberSequence = orderNumberSequence; }

    public Boolean getIsVerified() { return isVerified; }
    public void setIsVerified(Boolean isVerified) { this.isVerified = isVerified; }

    public Boolean getIsProfileComplete() { return isProfileComplete; }
    public void setIsProfileComplete(Boolean isProfileComplete) { this.isProfileComplete = isProfileComplete; }

    public boolean hasCompleteProfile() {
        if (!hasText(firstName) || !hasText(lastName) || !hasCompleteAddress()) return false;
        return getRole() != UserRole.ROLE_SELLER || hasText(shopName);
    }

    private boolean hasCompleteAddress() {
        return address != null
                && hasText(address.getVillageArea())
                && hasText(address.getAddress2())
                && hasText(address.getCityTehsil())
                && hasText(address.getState())
                && address.getPincode() != null
                && address.getPincode().matches("^[0-9]{6}$");
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public UserRole getRole() { return role; }
    public void setRole(UserRole role) {
        this.role = role != null ? role : UserRole.ROLE_CUSTOMER;
        if (this.role == UserRole.ROLE_SELLER) {
            if (status == null || status.isBlank()) status = "ACTIVE";
            if (productCodeSequence == null) productCodeSequence = 0L;
            if (orderNumberSequence == null) orderNumberSequence = 0L;
            isVerified = null;
            if (isBlocked == null) isBlocked = false;
            if (isDeleted == null) isDeleted = false;
            whatsappSequence = null;
        } else if (this.role == UserRole.ROLE_SALES_AGENT || this.role == UserRole.ROLE_MARKETING) {
            if (status == null || status.isBlank()) status = "ACTIVE";
            if (isBlocked == null) isBlocked = false;
            if (isDeleted == null) isDeleted = false;
            isVerified = true;
            isProfileComplete = true;
            whatsappSequence = null;
            productCodeSequence = null;
            orderNumberSequence = null;
        } else if (this.role == UserRole.ROLE_ADMIN) {
            status = null;
            isVerified = null;
            isProfileComplete = hasCompleteProfile();
            isBlocked = null;
            isDeleted = null;
            whatsappSequence = null;
            productCodeSequence = null;
            orderNumberSequence = null;
        } else {
            if (status == null || status.isBlank()) status = "ACTIVE";
            if (isVerified == null) isVerified = false;
            if (isBlocked == null) isBlocked = false;
            if (isDeleted == null) isDeleted = false;
            if (whatsappSequence == null) whatsappSequence = 0;
            isProfileComplete = hasCompleteProfile();
        }
    }

    public List<Address> getShippingAddresses() { return shippingAddresses; }
    public void setShippingAddresses(List<Address> shippingAddresses) { this.shippingAddresses = shippingAddresses; }

    public List<Address> getWarehouseAddresses() { return warehouseAddresses; }
    public void setWarehouseAddresses(List<Address> warehouseAddresses) {
        this.warehouseAddresses = warehouseAddresses == null ? new ArrayList<>() : new ArrayList<>(warehouseAddresses);
    }

    public Address getAddress() { return address; }
    public void setAddress(Address address) { this.address = address; }

    public Boolean getIsBlocked() { return isBlocked; }
    public void setIsBlocked(Boolean isBlocked) { this.isBlocked = isBlocked; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public List<String> getNotesHistory() { return notesHistory; }
    public void setNotesHistory(List<String> notesHistory) { this.notesHistory = notesHistory; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public Integer getWhatsappSequence() { return whatsappSequence; }
    public void setWhatsappSequence(Integer whatsappSequence) { this.whatsappSequence = whatsappSequence; }
    public Map<String, Object> getBankDetails() { return bankDetails; }
    public void setBankDetails(Map<String, Object> bankDetails) { this.bankDetails = bankDetails; }
    public Map<String, Object> getSettlementTerms() { return settlementTerms; }
    public void setSettlementTerms(Map<String, Object> settlementTerms) { this.settlementTerms = settlementTerms; }
    public String getPricingModel() { return pricingModel; }
    public void setPricingModel(String pricingModel) { this.pricingModel = pricingModel; }
    public Double getCommissionPercentage() { return commissionPercentage; }
    public void setCommissionPercentage(Double commissionPercentage) { this.commissionPercentage = commissionPercentage; }

    public Boolean getIsDeleted() { return isDeleted; }
    public void setIsDeleted(Boolean isDeleted) { this.isDeleted = isDeleted; }

    public Integer getMonthlyTarget() { return monthlyTarget; }
    public void setMonthlyTarget(Integer monthlyTarget) { this.monthlyTarget = monthlyTarget; }

    public String getPreferredLanguage() { return preferredLanguage; }
    public void setPreferredLanguage(String preferredLanguage) { this.preferredLanguage = preferredLanguage; }

    public String getGstNumber() { return gstNumber; }
    public void setGstNumber(String gstNumber) {
        this.gstNumber = gstNumber;
    }

    public String getPanNumber() { return panNumber; }
    public void setPanNumber(String panNumber) {
        this.panNumber = panNumber;
    }

    public String getLicenceNo() { return licenceNo; }
    public void setLicenceNo(String licenceNo) {
        this.licenceNo = licenceNo;
    }

    public List<String> getLicenceImage() { return licenceImage; }
    public void setLicenceImage(List<String> licenceImage) {
        this.licenceImage = licenceImage == null ? new ArrayList<>() : new ArrayList<>(licenceImage);
    }

    public String getGstCertificate() { return gstCertificate; }
    public void setGstCertificate(String gstCertificate) { this.gstCertificate = gstCertificate; }

    public String getPanCard() { return panCard; }
    public void setPanCard(String panCard) { this.panCard = panCard; }

    public String getAadhaarCard() { return aadhaarCard; }
    public void setAadhaarCard(String aadhaarCard) { this.aadhaarCard = aadhaarCard; }

    public String getAgreement() { return agreement; }
    public void setAgreement(String agreement) { this.agreement = agreement; }

    public String getShopImage() { return shopImage; }
    public void setShopImage(String shopImage) { this.shopImage = shopImage; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }

    public Integer getTokenVersion() { return tokenVersion == null ? 0 : tokenVersion; }
    public void setTokenVersion(Integer tokenVersion) { this.tokenVersion = tokenVersion == null ? 0 : tokenVersion; }
    public void incrementTokenVersion() { this.tokenVersion = getTokenVersion() + 1; }

    public Set<String> getPermissions() { return permissions == null ? Set.of() : permissions; }
    public void setPermissions(Set<String> permissions) {
        this.permissions = permissions == null ? new LinkedHashSet<>() : new LinkedHashSet<>(permissions);
    }

    public TouchPoint getFirstTouchAttribution() { return firstTouchAttribution; }
    public void setFirstTouchAttribution(TouchPoint firstTouchAttribution) {
        this.firstTouchAttribution = firstTouchAttribution;
    }
}
