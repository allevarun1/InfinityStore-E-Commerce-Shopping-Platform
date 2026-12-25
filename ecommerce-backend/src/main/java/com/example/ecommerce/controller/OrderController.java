package com.example.ecommerce.controller;

import com.example.ecommerce.dto.OrderRequest;
import com.example.ecommerce.dto.OrderResponse;
import com.example.ecommerce.dto.PaymentOptions;
import com.example.ecommerce.dto.StatusUpdateRequest;
import com.example.ecommerce.model.Order;
import com.example.ecommerce.model.User;
import com.example.ecommerce.repository.UserRepository;
import com.example.ecommerce.security.services.UserDetailsImpl;
import com.example.ecommerce.service.OrderService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    @Autowired
    private OrderService orderService;

    @Autowired
    private UserRepository userRepository;

    private User getAuthenticatedUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        UserDetailsImpl userDetails = (UserDetailsImpl) authentication.getPrincipal();
        return userRepository.findById(userDetails.getId())
                .orElseThrow(() -> new com.example.ecommerce.service.BusinessException("User not found"));
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.example.ecommerce.service.payment.PaymentGateway paymentGateway;

    private OrderResponse customerView(Order order) {
        return OrderResponse.forCustomer(order, orderService.nextStatuses(order));
    }

    @GetMapping("/payment-options")
    @PreAuthorize("hasRole('CUSTOMER') and !hasRole('ADMIN')")
    public ResponseEntity<PaymentOptions> paymentOptions() {
        return ResponseEntity.ok(orderService.paymentOptions());
    }

    @PostMapping("/checkout")
    @PreAuthorize("hasRole('CUSTOMER') and !hasRole('ADMIN')")
    public ResponseEntity<OrderResponse> placeOrder(
            @Valid @RequestBody OrderRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        User user = getAuthenticatedUser();
        Order order = orderService.placeOrder(user, request, idempotencyKey);
        OrderResponse view = customerView(order);
        // An online order is created on Razorpay inside checkout, so hand the payment-window details back now
        // instead of making the browser ask again.
        if ("ONLINE".equals(order.getPaymentMethod()) && "PENDING".equals(order.getPaymentStatus())
                && order.getPaymentReference() != null && !order.getPaymentReference().isBlank()) {
            view = view.withPayment(paymentGateway.checkoutSession(order));
        }
        return ResponseEntity.ok(view);
    }

    @GetMapping("/history")
    @PreAuthorize("hasRole('CUSTOMER') and !hasRole('ADMIN')")
    public ResponseEntity<List<OrderResponse>> getOrderHistory() {
        User user = getAuthenticatedUser();
        return ResponseEntity.ok(orderService.getOrdersByUser(user).stream().map(this::customerView).toList());
    }

    @GetMapping("/{id}")
    public ResponseEntity<OrderResponse> getOrderById(@PathVariable Long id) {
        try {
            Order order = orderService.getOrderById(id);
            User user = getAuthenticatedUser();
            boolean isAdmin = SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                    .anyMatch(role -> "ROLE_ADMIN".equals(role.getAuthority()));
            if (isAdmin) {
                return ResponseEntity.ok(OrderResponse.forAdmin(order, orderService.nextStatuses(order)));
            }
            if (order.getUser().getId().equals(user.getId())) {
                return ResponseEntity.ok(customerView(order));
            }
            // Do not reveal that the order exists.
            return ResponseEntity.notFound().build();
        } catch (com.example.ecommerce.service.BusinessException e) {
            return ResponseEntity.notFound().build();
        }
    }

    public record PaymentConfirmation(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 64) String razorpayOrderId,
                                      @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 64) String razorpayPaymentId,
                                      @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 256) String razorpaySignature) {
    }

    /** Opens (or reopens) the payment window for an online order that is still unpaid. */
    @PostMapping("/{id}/pay")
    @PreAuthorize("hasRole('CUSTOMER') and !hasRole('ADMIN')")
    public ResponseEntity<com.example.ecommerce.service.payment.PaymentGateway.CheckoutSession> pay(@PathVariable Long id) {
        return ResponseEntity.ok(orderService.paymentSession(getAuthenticatedUser(), id));
    }

    /** The customer is back from the payment window without a result: has the money arrived? */
    @PostMapping("/{id}/pay/check")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<OrderResponse> checkPayment(@PathVariable Long id) {
        Order order = orderService.checkPayment(getAuthenticatedUser(), id);
        return ResponseEntity.ok(OrderResponse.forCustomer(order, orderService.nextStatuses(order)));
    }

    @PostMapping("/{id}/pay/verify")
    @PreAuthorize("hasRole('CUSTOMER') and !hasRole('ADMIN')")
    public ResponseEntity<OrderResponse> verifyPayment(@PathVariable Long id, @Valid @RequestBody PaymentConfirmation body) {
        Order order = orderService.confirmPayment(getAuthenticatedUser(), id,
                body.razorpayOrderId(), body.razorpayPaymentId(), body.razorpaySignature());
        return ResponseEntity.ok(customerView(order));
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasRole('CUSTOMER') and !hasRole('ADMIN')")
    public ResponseEntity<OrderResponse> cancelOrder(@PathVariable Long id) {
        User user = getAuthenticatedUser();
        return ResponseEntity.ok(customerView(orderService.cancelByCustomer(user, id)));
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<OrderResponse>> getAllOrders() {
        return ResponseEntity.ok(orderService.getAllOrders().stream()
                .map(o -> OrderResponse.forAdmin(o, orderService.nextStatuses(o))).toList());
    }

    @PutMapping("/{id}/status")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<OrderResponse> updateOrderStatus(
            @PathVariable Long id,
            @Valid @RequestBody StatusUpdateRequest request) {
        Order order = orderService.updateOrderStatus(id, request.getStatus());
        return ResponseEntity.ok(OrderResponse.forAdmin(order, orderService.nextStatuses(order)));
    }
}
