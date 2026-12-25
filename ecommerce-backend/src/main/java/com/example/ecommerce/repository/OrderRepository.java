package com.example.ecommerce.repository;

import com.example.ecommerce.model.Order;
import com.example.ecommerce.model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import org.springframework.stereotype.Repository;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

@Repository
public interface OrderRepository extends JpaRepository<Order, Long> {
    /** Claims the owner / customer WhatsApp alert for this order; 1 = this caller sends it, 0 = already sent. */
    @Modifying
    @Transactional
    @Query("update Order o set o.whatsappOwnerAt = :at where o.id = :id and o.whatsappOwnerAt is null")
    int claimWhatsappOwner(@Param("id") Long id, @Param("at") LocalDateTime at);

    @Modifying
    @Transactional
    @Query("update Order o set o.whatsappCustomerAt = :at where o.id = :id and o.whatsappCustomerAt is null")
    int claimWhatsappCustomer(@Param("id") Long id, @Param("at") LocalDateTime at);

    @Modifying
    @Transactional
    @Query("update Order o set o.pushPaidAt = :at where o.id = :id and o.pushPaidAt is null")
    int claimPushPaid(@Param("id") Long id, @Param("at") LocalDateTime at);

    @Modifying
    @Transactional
    @Query("update Order o set o.whatsappOwnerAt = null where o.id = :id")
    int releaseWhatsappOwner(@Param("id") Long id);

    @Modifying
    @Transactional
    @Query("update Order o set o.whatsappCustomerAt = null where o.id = :id")
    int releaseWhatsappCustomer(@Param("id") Long id);

    @Modifying
    @Transactional
    @Query("update Order o set o.whatsappError = :error where o.id = :id")
    int setWhatsappError(@Param("id") Long id, @Param("error") String error);

    List<Order> findByUserOrderByOrderDateDesc(User user);

    List<Order> findAllByOrderByOrderDateDesc();

    Optional<Order> findByUserAndIdempotencyKey(User user, String idempotencyKey);

    boolean existsByUser(User user);

    @Query("select count(o) from Order o where o.user.id = :userId and o.couponCode = :code and o.status <> 'CANCELLED'")
    long countActiveByUserAndCoupon(@Param("userId") Long userId, @Param("code") String code);

    /** Orders by this customer that still count against a coupon (not cancelled). */
    @Query("select count(o) from Order o where o.user.id = :userId and o.status <> 'CANCELLED'")
    long countActiveByUser(@Param("userId") Long userId);

    Optional<Order> findByTrackingNumber(String trackingNumber);

    long countByStatus(String status);

    @Query("select count(o) > 0 from Order o join o.orderItems i where o.user.id = :userId and i.product.id = :productId and o.status = 'DELIVERED'")
    boolean hasDelivered(@Param("userId") Long userId, @Param("productId") Long productId);

    @Query("select distinct o from Order o left join fetch o.orderItems where o.orderDate >= :from order by o.orderDate")
    List<Order> findSince(@Param("from") java.time.LocalDateTime from);

    boolean existsByUserAndOrderDateAfter(User user, java.time.LocalDateTime after);

    List<Order> findByStatus(String status);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id")
    Optional<Order> lockById(@Param("id") Long id);

    Optional<Order> findByPaymentReference(String paymentReference);

    /** Only the id, so the order itself is first read under lockById and is never a stale copy. */
    @Query("select o.id from Order o where o.paymentReference = :reference")
    List<Long> findIdsByPaymentReference(@Param("reference") String reference);

    Optional<Order> findByIdempotencyKey(String idempotencyKey);

    /** Unpaid online orders for this mobile number, whoever placed them (each one holds stock). */
    long countByPhoneNumberAndPaymentMethodAndPaymentStatusAndStatus(String phoneNumber, String paymentMethod, String paymentStatus, String status);

    @Query("select count(o) from Order o where o.phoneNumber = :phone and o.couponCode = :code and o.status <> 'CANCELLED'")
    long countActiveByPhoneAndCoupon(@Param("phone") String phone, @Param("code") String code);

    @Query("select distinct o from Order o left join fetch o.orderItems where o.orderDate >= :from and o.orderDate < :to order by o.orderDate")
    List<Order> findBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** How many online orders this customer has placed and not yet paid (each one holds stock). */
    long countByUserAndPaymentMethodAndPaymentStatusAndStatus(com.example.ecommerce.model.User user, String paymentMethod, String paymentStatus, String status);

    /** Online orders still waiting for payment that were placed before the cut-off. */
    @Query("select o.id from Order o where o.paymentMethod = 'ONLINE' and o.paymentStatus = 'PENDING' and o.status = 'PENDING' and o.orderDate < :before")
    List<Long> findUnpaidOnlineIdsBefore(@Param("before") java.time.LocalDateTime before);
}
