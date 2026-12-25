package com.example.ecommerce.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "orders")
public class Order {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "order_date", nullable = false)
    private LocalDateTime orderDate;

    @Column(nullable = false)
    private String status; // PENDING, SHIPPED, DELIVERED, CANCELLED

    /** When the delivery status last changed (null for orders placed before this was recorded). */
    @Column(name = "status_changed_at")
    private LocalDateTime statusChangedAt;

    // Final amount payable (subtotal - discount + tax + shipping) when pricingVersion >= 1.
    // Legacy orders (pricingVersion null) stored the tax-exclusive subtotal here.
    @Column(name = "total_price", nullable = false, precision = 12, scale = 2)
    private BigDecimal totalPrice;

    @Column(name = "pricing_version")
    private Integer pricingVersion;

    @Column(name = "subtotal_amount", precision = 12, scale = 2)
    private BigDecimal subtotalAmount;

    @Column(name = "discount_amount", precision = 12, scale = 2)
    private BigDecimal discountAmount;

    @Column(name = "tax_amount", precision = 12, scale = 2)
    private BigDecimal taxAmount;

    @Column(name = "shipping_amount", precision = 12, scale = 2)
    private BigDecimal shippingAmount;

    @Column(length = 3)
    private String currency;

    @Column(name = "coupon_code", length = 40)
    private String couponCode;

    @Column(name = "offer_label", length = 60)
    private String offerLabel;

    @Column(name = "offer_discount_amount", precision = 12, scale = 2)
    private BigDecimal offerDiscountAmount;

    @Column(name = "coupon_discount_amount", precision = 12, scale = 2)
    private BigDecimal couponDiscountAmount;

    // True when the payment was recorded by the non-production test adapter.
    // Such orders must never be counted as real sales.
    @Column(name = "test_payment")
    private Boolean testPayment;

    @Column(name = "payment_reference", length = 100)
    private String paymentReference;

    // The provider's id for the captured payment (Razorpay pay_...), needed for refunds.
    @Column(name = "payment_id", length = 64)
    private String paymentId;

    @Column(name = "idempotency_key", length = 100, unique = true)
    private String idempotencyKey;

    @Column(name = "shipping_address", nullable = false, length = 500)
    private String shippingAddress;

    @Column(name = "phone_number")
    private String phoneNumber;

    @Column(name = "payment_method", nullable = false)
    private String paymentMethod = "COD";

    @Column(name = "payment_status", nullable = false)
    private String paymentStatus = "PENDING";

    @Column(name = "tracking_number")
    private String trackingNumber;

    /** When the paid-order WhatsApp alert reached the shop owner / the customer; null = not sent (yet). */
    @Column(name = "wa_owner_at")
    private LocalDateTime whatsappOwnerAt;

    @Column(name = "wa_customer_at")
    private LocalDateTime whatsappCustomerAt;

    /** Last WhatsApp send problem, shown in admin with a Resend button. */
    @Column(name = "wa_error", length = 300)
    private String whatsappError;

    /** When the "new paid order" phone notifications went out (once per order). */
    @Column(name = "push_paid_at")
    private LocalDateTime pushPaidAt;

    // The ad or link that brought the shopper (only when they accepted cookies), and the delivery area for reports.
    @Column(name = "utm_source", length = 100) private String utmSource;
    @Column(name = "utm_medium", length = 100) private String utmMedium;
    @Column(name = "utm_campaign", length = 150) private String utmCampaign;
    @Column(name = "utm_content", length = 150) private String utmContent;
    @Column(name = "fbclid", length = 500) private String fbclid;
    @Column(name = "ship_city", length = 60) private String shipCity;
    @Column(name = "ship_state", length = 60) private String shipState;
    @Column(name = "ship_pincode", length = 6) private String shipPincode;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    private List<OrderItem> orderItems = new ArrayList<>();

    public String getCouponCode() { return couponCode; }
    public void setCouponCode(String couponCode) { this.couponCode = couponCode; }
    public BigDecimal getCouponDiscountAmount() { return couponDiscountAmount; }
    public void setCouponDiscountAmount(BigDecimal couponDiscountAmount) { this.couponDiscountAmount = couponDiscountAmount; }

    public Order() {}

    public Order(User user, LocalDateTime orderDate, String status, BigDecimal totalPrice, String shippingAddress, String phoneNumber) {
        this.user = user;
        this.orderDate = orderDate;
        this.status = status;
        this.totalPrice = totalPrice;
        this.shippingAddress = shippingAddress;
        this.phoneNumber = phoneNumber;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    public LocalDateTime getOrderDate() {
        return orderDate;
    }

    public void setOrderDate(LocalDateTime orderDate) {
        this.orderDate = orderDate;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public BigDecimal getTotalPrice() {
        return totalPrice;
    }

    public void setTotalPrice(BigDecimal totalPrice) {
        this.totalPrice = totalPrice;
    }

    public String getShippingAddress() {
        return shippingAddress;
    }

    public void setShippingAddress(String shippingAddress) {
        this.shippingAddress = shippingAddress;
    }

    public String getPhoneNumber() {
        return phoneNumber;
    }

    public void setPhoneNumber(String phoneNumber) {
        this.phoneNumber = phoneNumber;
    }

    public List<OrderItem> getOrderItems() {
        return orderItems;
    }

    public void setOrderItems(List<OrderItem> orderItems) {
        this.orderItems = orderItems;
    }

    public String getPaymentMethod() {
        return paymentMethod;
    }

    public void setPaymentMethod(String paymentMethod) {
        this.paymentMethod = paymentMethod;
    }

    public String getPaymentStatus() {
        return paymentStatus;
    }

    public void setPaymentStatus(String paymentStatus) {
        this.paymentStatus = paymentStatus;
    }

    public String getTrackingNumber() {
        return trackingNumber;
    }

    public void setTrackingNumber(String trackingNumber) {
        this.trackingNumber = trackingNumber;
    }

    public Integer getPricingVersion() { return pricingVersion; }
    public void setPricingVersion(Integer pricingVersion) { this.pricingVersion = pricingVersion; }
    public BigDecimal getSubtotalAmount() { return subtotalAmount; }
    public void setSubtotalAmount(BigDecimal subtotalAmount) { this.subtotalAmount = subtotalAmount; }
    public BigDecimal getDiscountAmount() { return discountAmount; }
    public void setDiscountAmount(BigDecimal discountAmount) { this.discountAmount = discountAmount; }
    public BigDecimal getTaxAmount() { return taxAmount; }
    public void setTaxAmount(BigDecimal taxAmount) { this.taxAmount = taxAmount; }
    public BigDecimal getShippingAmount() { return shippingAmount; }
    public void setShippingAmount(BigDecimal shippingAmount) { this.shippingAmount = shippingAmount; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public boolean isTestPayment() { return Boolean.TRUE.equals(testPayment); }
    public void setTestPayment(Boolean testPayment) { this.testPayment = testPayment; }
    public String getPaymentReference() { return paymentReference; }
    public void setPaymentReference(String paymentReference) { this.paymentReference = paymentReference; }
    public String getPaymentId() { return paymentId; }
    public void setPaymentId(String paymentId) { this.paymentId = paymentId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }

    public LocalDateTime getStatusChangedAt() { return statusChangedAt; }
    public void setStatusChangedAt(LocalDateTime statusChangedAt) { this.statusChangedAt = statusChangedAt; }

    public String getOfferLabel() { return offerLabel; }
    public void setOfferLabel(String offerLabel) { this.offerLabel = offerLabel; }
    public BigDecimal getOfferDiscountAmount() { return offerDiscountAmount; }
    public void setOfferDiscountAmount(BigDecimal offerDiscountAmount) { this.offerDiscountAmount = offerDiscountAmount; }
    public LocalDateTime getWhatsappOwnerAt() { return whatsappOwnerAt; }
    public void setWhatsappOwnerAt(LocalDateTime v) { this.whatsappOwnerAt = v; }
    public LocalDateTime getWhatsappCustomerAt() { return whatsappCustomerAt; }
    public void setWhatsappCustomerAt(LocalDateTime v) { this.whatsappCustomerAt = v; }
    public String getWhatsappError() { return whatsappError; }
    public void setWhatsappError(String v) { this.whatsappError = v; }
    public LocalDateTime getPushPaidAt() { return pushPaidAt; }
    public String getUtmSource() { return utmSource; }
    public void setUtmSource(String v) { this.utmSource = v; }
    public String getUtmMedium() { return utmMedium; }
    public void setUtmMedium(String v) { this.utmMedium = v; }
    public String getUtmCampaign() { return utmCampaign; }
    public void setUtmCampaign(String v) { this.utmCampaign = v; }
    public String getUtmContent() { return utmContent; }
    public void setUtmContent(String v) { this.utmContent = v; }
    public String getFbclid() { return fbclid; }
    public void setFbclid(String v) { this.fbclid = v; }
    public String getShipCity() { return shipCity; }
    public void setShipCity(String v) { this.shipCity = v; }
    public String getShipState() { return shipState; }
    public void setShipState(String v) { this.shipState = v; }
    public String getShipPincode() { return shipPincode; }
    public void setShipPincode(String v) { this.shipPincode = v; }
}
