package com.example.ecommerce;

import com.example.ecommerce.model.*;
import com.example.ecommerce.repository.CouponRepository;
import com.example.ecommerce.security.*;
import com.example.ecommerce.service.payment.PaymentGateway;
import com.example.ecommerce.service.payment.PaymentGateway.PaymentResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Buying with only a name, mobile number and address. */
class GuestCheckoutIntegrationTest extends IntegrationTestSupport {
    private static final AtomicInteger N = new AtomicInteger();

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired CouponRepository coupons;
    @MockBean PaymentGateway gateway;

    @BeforeEach
    void provider() {
        when(gateway.enabled()).thenReturn(true);
        when(gateway.initiate(any())).thenAnswer(i -> new PaymentResult(PaymentResult.Status.PENDING, "order_guest_" + N.incrementAndGet()));
        when(gateway.checkoutSession(any())).thenAnswer(i -> {
            Order o = i.getArgument(0);
            return new PaymentGateway.CheckoutSession("rzp_live_x", o.getPaymentReference(), PaymentGateway.paise(o.getTotalPrice()), "INR");
        });
        when(gateway.verifyPayment(anyString(), anyString(), eq("good-signature"))).thenReturn(true);
        when(gateway.capture(anyString(), anyString(), anyLong())).thenReturn(true);
    }

    private static String phone() { return "9" + String.format("%09d", N.incrementAndGet()); }

    private Map<String, Object> body(Product p, String phone) {
        return new HashMap<>(Map.of("fullName", "Asha Devi", "phoneNumber", phone, "paymentMethod", "ONLINE",
                "shippingAddress", "Asha Devi\n12 Lake Road\nHyderabad, Telangana - 500001",
                "items", List.of(Map.of("productId", p.getId(), "quantity", 1)),
                "attribution", Map.of("utmSource", "meta")));
    }

    private MvcResult send(String path, Object body, String key) throws Exception {
        var req = post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        return mvc.perform(key == null ? req : req.header("Idempotency-Key", key)).andReturn();
    }

    private JsonNode read(MvcResult r) throws Exception { return json.readTree(r.getResponse().getContentAsString()); }

    @Test
    void aGuestOrdersPaysAndSeesTheOrder() throws Exception {
        Product p = product("899.00", 5);
        MvcResult r = send("/api/store/guest/checkout", body(p, phone()), UUID.randomUUID().toString());
        assertEquals(200, r.getResponse().getStatus(), r.getResponse().getContentAsString());
        JsonNode order = read(r).get("order");
        String bearer = "Bearer " + read(r).get("session").get("token").asText();
        long id = order.get("id").asLong();
        assertEquals("PENDING", order.get("paymentStatus").asText());
        assertTrue(order.get("payment").get("providerOrderId").asText().startsWith("order_guest_"));
        assertEquals(4, stockOf(p));
        assertEquals("meta", orders.findById(id).orElseThrow().getUtmSource());

        // Retry after a failed payment works with the session the guest was given.
        assertEquals(200, mvc.perform(post("/api/orders/" + id + "/pay").header("Authorization", bearer)).andReturn().getResponse().getStatus());
        MvcResult paid = mvc.perform(post("/api/orders/" + id + "/pay/verify").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("razorpayOrderId", order.get("payment").get("providerOrderId").asText(),
                        "razorpayPaymentId", "pay_g", "razorpaySignature", "good-signature")))).andReturn();
        assertEquals("PAID", read(paid).get("paymentStatus").asText());
        assertEquals(1, read(mvc.perform(get("/api/orders/history").header("Authorization", bearer)).andReturn()).size());
        MvcResult own = mvc.perform(get("/api/orders/" + id).header("Authorization", bearer)).andReturn();
        assertEquals(200, own.getResponse().getStatus());
        assertEquals("PAID", read(own).get("paymentStatus").asText());
        String other = "Bearer " + read(send("/api/store/guest/checkout", body(p, phone()), UUID.randomUUID().toString())).get("session").get("token").asText();
        assertEquals(404, mvc.perform(get("/api/orders/" + id).header("Authorization", other)).andReturn().getResponse().getStatus());
        assertEquals(403, mvc.perform(get("/api/admin/orders").header("Authorization", bearer)).andReturn().getResponse().getStatus());
    }

    @Test
    void theSameAttemptTwiceIsOneOrderEvenAtTheSameMoment() throws Exception {
        Product p = product("899.00", 1); // the last one: the second request must not say "sold out"
        Map<String, Object> body = body(p, phone());
        String key = UUID.randomUUID().toString();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcResult>> calls = new ArrayList<>();
        for (int i = 0; i < 2; i++) calls.add(pool.submit(() -> { start.await(); return send("/api/store/guest/checkout", body, key); }));
        start.countDown();
        Set<Long> ids = new HashSet<>();
        for (Future<MvcResult> f : calls) {
            MvcResult r = f.get(30, TimeUnit.SECONDS);
            assertEquals(200, r.getResponse().getStatus(), r.getResponse().getContentAsString());
            ids.add(read(r).get("order").get("id").asLong());
        }
        pool.shutdown();
        ids.add(read(send("/api/store/guest/checkout", body, key)).get("order").get("id").asLong()); // and again later
        assertEquals(1, ids.size());
        assertEquals(0, stockOf(p));
    }

    @Test
    void aGuestIsNeverJoinedToAnExistingAccountAndCannotReuseItsKey() throws Exception {
        User member = customer();
        member.setPhone("9000000001");
        member.setVerifiedPhone("+919000000001");
        users.save(member);
        Product p = product("899.00", 9);
        JsonNode r = read(send("/api/store/guest/checkout", body(p, "9000000001"), UUID.randomUUID().toString()));
        assertNotEquals(member.getId().longValue(), r.get("session").get("id").asLong());

        String key = UUID.randomUUID().toString();
        Order own = orders.findById(r.get("order").get("id").asLong()).orElseThrow();
        own.setUser(member);
        own.setIdempotencyKey(key);
        orders.save(own);
        assertEquals(400, send("/api/store/guest/checkout", body(p, phone()), key).getResponse().getStatus(), "a member's order is not handed out");
    }

    @Test
    void missingDetailsHiddenSareesAndMissingKeysAreRefused() throws Exception {
        Product p = product("899.00", 5);
        for (String field : List.of("fullName", "phoneNumber", "shippingAddress", "items")) {
            Map<String, Object> b = body(p, phone());
            b.remove(field);
            assertEquals(400, send("/api/store/guest/checkout", b, UUID.randomUUID().toString()).getResponse().getStatus(), field);
        }
        assertEquals(400, send("/api/store/guest/checkout", body(p, phone()), null).getResponse().getStatus());
        p.setStatus(ProductStatus.DRAFT);
        products.save(p);
        long before = users.count();
        assertEquals(400, send("/api/store/guest/checkout", body(p, phone()), UUID.randomUUID().toString()).getResponse().getStatus());
        assertEquals(before, users.count(), "a refused order leaves no guest account behind");
    }

    @Test
    void onePhoneCannotHoldMoreThanThreeUnpaidOrders() throws Exception {
        Product p = product("899.00", 9);
        String phone = phone();
        for (int i = 0; i < 3; i++) assertEquals(200, send("/api/store/guest/checkout", body(p, phone), UUID.randomUUID().toString()).getResponse().getStatus());
        assertEquals(400, send("/api/store/guest/checkout", body(p, phone), UUID.randomUUID().toString()).getResponse().getStatus());
        assertEquals(6, stockOf(p));
    }

    @Test
    void theQuoteMatchesTheOrderAndPersonalCodesNeedAnAccount() throws Exception {
        Product p = product("899.00", 9);
        List<Map<String, Object>> items = List.of(Map.of("productId", p.getId(), "quantity", 1));
        JsonNode quote = read(send("/api/store/guest/quote", Map.of("items", items), null));
        Map<String, Object> b = body(p, phone());
        b.put("expectedTotal", quote.get("total").decimalValue());
        assertEquals(200, send("/api/store/guest/checkout", b, UUID.randomUUID().toString()).getResponse().getStatus());
        b.put("expectedTotal", new BigDecimal("1.00"));
        assertEquals(400, send("/api/store/guest/checkout", b, UUID.randomUUID().toString()).getResponse().getStatus());

        Coupon first = new Coupon();
        first.setCode("GUESTFIRST" + N.incrementAndGet());
        first.setPercentOff(new BigDecimal("10"));
        first.setFirstOrderOnly(true);
        first.setActive(true);
        coupons.save(first);
        MvcResult refused = send("/api/store/guest/quote", Map.of("items", items, "coupon", first.getCode()), null);
        assertEquals(400, refused.getResponse().getStatus());
        assertTrue(refused.getResponse().getContentAsString().contains("sign in"));

        Coupon open = new Coupon();
        open.setCode("GUESTOPEN" + N.incrementAndGet());
        open.setPercentOff(new BigDecimal("10"));
        open.setActive(true);
        coupons.save(open);
        String phone = phone();
        b = body(p, phone);
        b.put("couponCode", open.getCode());
        assertEquals(200, send("/api/store/guest/checkout", b, UUID.randomUUID().toString()).getResponse().getStatus());
        assertEquals(400, send("/api/store/guest/checkout", b, UUID.randomUUID().toString()).getResponse().getStatus(), "one use per mobile number");
    }

    @Test
    void shoppersBehindCloudflareAreLimitedOneByOne() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(new RateLimiter(), 1, true);
        int blocked = 0;
        for (int i = 0; i < 40; i++) if (guestPost(filter, "203.0.113." + i) == 429) blocked++;
        assertEquals(0, blocked, "forty different shoppers are not one shopper");
        for (int i = 0; i < 21; i++) if (guestPost(filter, "198.51.100.7") == 429) blocked++;
        assertEquals(1, blocked, "one address is still limited");
    }

    private int guestPost(RateLimitFilter filter, String ip) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/store/guest/checkout");
        req.setServletPath("/api/store/guest/checkout");
        req.setRemoteAddr("172.70.0.1");
        req.addHeader("CF-Connecting-IP", ip);
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        return res.getStatus();
    }
}
