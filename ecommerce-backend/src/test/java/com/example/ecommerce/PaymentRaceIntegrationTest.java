package com.example.ecommerce;

import com.example.ecommerce.model.Order;
import com.example.ecommerce.model.Product;
import com.example.ecommerce.model.User;
import com.example.ecommerce.service.OrderService;
import com.example.ecommerce.service.payment.PaymentGateway;
import com.example.ecommerce.service.payment.PaymentGateway.PaymentResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Payment news can arrive twice at once, or just as the 45-minute clean-up runs. The money and the stock must stay right. */
class PaymentRaceIntegrationTest extends IntegrationTestSupport {
    private static final AtomicInteger N = new AtomicInteger();

    @Autowired OrderService orderService;
    @MockBean PaymentGateway gateway;

    @BeforeEach
    void provider() {
        when(gateway.enabled()).thenReturn(true);
        when(gateway.testMode()).thenReturn(false);
        when(gateway.initiate(any())).thenAnswer(i -> new PaymentResult(PaymentResult.Status.PENDING, "order_race_" + N.incrementAndGet()));
        when(gateway.capture(anyString(), anyString(), anyLong())).thenAnswer(i -> { Thread.sleep(300); return true; });
    }

    private Order placeOnline(User user, Product p) {
        addToCart(user, p, 1);
        return orderService.placeOrder(user, request("ONLINE"), null);
    }

    @Test
    void theSameWebhookTwiceAtTheSameMomentCountsOnce() throws Exception {
        User user = customer();
        Product p = product("899.00", 5);
        Order order = placeOnline(user, p);
        long before = orders.count();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> calls = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            calls.add(pool.submit(() -> { start.await(); orderService.paymentCaptured(order.getPaymentReference(), "pay_twice"); return null; }));
        }
        start.countDown();
        for (Future<?> f : calls) f.get(30, TimeUnit.SECONDS);
        pool.shutdown();

        assertEquals("PAID", orders.findById(order.getId()).orElseThrow().getPaymentStatus());
        assertEquals(before, orders.count(), "no second order");
        assertEquals(4, stockOf(p), "stock goes down once");
        verify(gateway, times(1)).capture(eq("pay_twice"), anyString(), anyLong());
        verify(mail, times(1)).sendOrderPlaced(eq(user.getEmail()), any());
    }

    @Test
    void aPaymentThatLandsDuringTheCleanUpKeepsTheOrder() {
        User user = customer();
        Product p = product("899.00", 5);
        Order order = placeOnline(user, p);
        Order stale = orders.findById(order.getId()).orElseThrow();
        stale.setOrderDate(LocalDateTime.now().minus(OrderService.PAYMENT_WINDOW).minusMinutes(1));
        orders.save(stale);
        // Razorpay says "not paid yet" to the clean-up, and the webhook arrives right after that answer.
        when(gateway.findCapturedPayment(order.getPaymentReference())).thenAnswer(i -> {
            CompletableFuture.runAsync(() -> orderService.paymentCaptured(order.getPaymentReference(), "pay_just_in_time")).get(20, TimeUnit.SECONDS);
            return null;
        });

        orderService.releaseUnpaidOnlineOrders();

        Order after = orders.findById(order.getId()).orElseThrow();
        assertEquals("PAID", after.getPaymentStatus());
        assertEquals("PENDING", after.getStatus(), "a paid order is not cancelled");
        assertEquals(4, stockOf(p), "the sold saree does not go back on sale");
    }

    @Test
    void aReturningCustomerSeesThePaymentEvenBeforeTheWebhook() {
        User user = customer();
        Product p = product("899.00", 5);
        Order order = placeOnline(user, p);
        assertEquals("PENDING", orderService.checkPayment(user, order.getId()).getPaymentStatus(), "nothing paid yet");

        when(gateway.findCapturedPayment(order.getPaymentReference())).thenReturn("pay_upi_app");
        assertEquals("PAID", orderService.checkPayment(user, order.getId()).getPaymentStatus());
        orderService.paymentCaptured(order.getPaymentReference(), "pay_upi_app"); // the late webhook changes nothing
        assertEquals("PAID", orderService.checkPayment(user, order.getId()).getPaymentStatus());
        verify(mail, times(1)).sendOrderPlaced(eq(user.getEmail()), any());
        assertEquals(4, stockOf(p));
        assertThrows(com.example.ecommerce.service.BusinessException.class, () -> orderService.checkPayment(customer(), order.getId()));
    }
}
