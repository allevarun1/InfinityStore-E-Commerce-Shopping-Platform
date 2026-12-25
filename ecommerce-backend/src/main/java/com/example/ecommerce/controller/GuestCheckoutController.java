package com.example.ecommerce.controller;

import com.example.ecommerce.dto.GuestCheckoutRequest;
import com.example.ecommerce.dto.JwtResponse;
import com.example.ecommerce.dto.OrderResponse;
import com.example.ecommerce.dto.PriceQuote;
import com.example.ecommerce.model.Order;
import com.example.ecommerce.security.CustomerSessions;
import com.example.ecommerce.security.services.UserDetailsImpl;
import com.example.ecommerce.security.services.UserDetailsServiceImpl;
import com.example.ecommerce.service.GuestCheckoutService;
import com.example.ecommerce.service.OrderService;
import com.example.ecommerce.service.payment.PaymentGateway;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Buying without signing in: price of a browser cart, and checkout with name, mobile number and address only. */
@RestController
@RequestMapping("/api/store/guest")
public class GuestCheckoutController {
    /** session lets this browser pay, retry and see the order afterwards. */
    public record Placed(JwtResponse session, OrderResponse order) {
    }

    @Autowired private GuestCheckoutService guests;
    @Autowired private OrderService orderService;
    @Autowired private PaymentGateway paymentGateway;
    @Autowired private CustomerSessions sessions;
    @Autowired private UserDetailsServiceImpl accounts;

    @PostMapping("/quote")
    public ResponseEntity<PriceQuote> quote(@Valid @RequestBody GuestCheckoutRequest.Quote request) {
        return ResponseEntity.ok(guests.quote(request));
    }

    @PostMapping("/checkout")
    public ResponseEntity<Placed> checkout(@Valid @RequestBody GuestCheckoutRequest request,
                                           @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        Order order = guests.checkout(request, key);
        OrderResponse view = OrderResponse.forCustomer(order, orderService.nextStatuses(order));
        if (OrderService.awaitingPayment(order) && "PENDING".equals(order.getPaymentStatus())
                && order.getPaymentReference() != null && !order.getPaymentReference().isBlank()) {
            view = view.withPayment(paymentGateway.checkoutSession(order));
        }
        // Loaded fresh, because a repeated request answers with an order that was saved by an earlier one.
        UserDetailsImpl guest = (UserDetailsImpl) accounts.loadUserByUsername(order.getUser().getUsername());
        return ResponseEntity.ok(new Placed(sessions.open(guest), view));
    }
}
