package com.example.ecommerce;

import com.example.ecommerce.model.Order;
import com.example.ecommerce.service.payment.PaymentGateway;
import com.example.ecommerce.service.payment.RazorpayPaymentGateway;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.util.UUID;

/**
 * Runs the shop on this computer for browser checks (e2e/guest-checkout.e2e.mjs) without contacting Razorpay. Signatures
 * and webhooks go through the real Razorpay code with throw-away secrets; only the calls to Razorpay's servers are replaced.
 * It is in the test sources, so it is never part of the deployed server.
 */
public class LocalShopWithFakePayments {
    static final String KEY_SECRET = "local-key-secret";
    static final String WEBHOOK_SECRET = "local-webhook-secret";

    public static void main(String[] args) {
        SpringApplication.from(EcommerceApplication::main).with(FakePayments.class).run(args);
    }

    @TestConfiguration
    static class FakePayments {
        @Bean
        @Primary
        PaymentGateway fakeRazorpay() {
            return new RazorpayPaymentGateway("local_fake_key", KEY_SECRET, WEBHOOK_SECRET) {
                @Override public PaymentResult initiate(Order order) {
                    return new PaymentResult(PaymentResult.Status.PENDING, "order_local_" + UUID.randomUUID().toString().substring(0, 12));
                }
                @Override public boolean capture(String paymentId, String providerOrderId, long amountPaise) { return true; }
                @Override public String findCapturedPayment(String providerOrderId) { return null; }
                @Override public String refund(String paymentId, long amountPaise) { return "rfnd_local"; }
            };
        }
    }
}
