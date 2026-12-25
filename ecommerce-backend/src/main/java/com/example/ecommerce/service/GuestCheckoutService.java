package com.example.ecommerce.service;

import com.example.ecommerce.dto.GuestCheckoutRequest;
import com.example.ecommerce.dto.PriceQuote;
import com.example.ecommerce.model.*;
import com.example.ecommerce.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Buying without signing in. Pressing Pay creates a customer account behind the scenes (no password, marked as a guest) and
 * places the order through the normal checkout, so payment, retry, stock and "Your orders" work the same as for everyone.
 * The mobile number is not proven, so a guest is never joined to an existing account that has the same number.
 */
@Service
public class GuestCheckoutService {
    static final int MAX_UNPAID_PER_PHONE = 3;
    private static final String ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired private OrderService orderService;
    @Autowired private CouponService coupons;
    @Autowired private ProductRepository products;
    @Autowired private CartItemRepository carts;
    @Autowired private OrderRepository orders;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private PasswordEncoder encoder;
    @Autowired private PlatformTransactionManager transactions;

    public PriceQuote quote(GuestCheckoutRequest.Quote request) {
        coupons.checkGuest(request.coupon(), null);
        User visitor = new User();
        return orderService.quoteItems(visitor, lines(visitor, request.items()), request.coupon());
    }

    /** key identifies this checkout attempt: a double tap or a retry after a lost reply returns the same order. */
    public Order checkout(GuestCheckoutRequest request, String key) {
        if (key == null || !key.matches("[A-Za-z0-9-]{20,100}")) {
            throw new BusinessException("Please reload the page and try again");
        }
        Optional<Order> done = placedWith(key);
        if (done.isPresent()) return done.get();
        try {
            return new TransactionTemplate(transactions).execute(tx -> place(request, key));
        } catch (RuntimeException e) {
            // The same attempt sent twice at once: the other request won, so this one answers with its order.
            return placedWith(key).orElseThrow(() -> e);
        }
    }

    private Optional<Order> placedWith(String key) {
        Optional<Order> order = orders.findByIdempotencyKey(key);
        if (order.isPresent() && (!order.get().getUser().isGuest() || order.get().getOrderDate().isBefore(LocalDateTime.now().minusDays(1)))) {
            throw new BusinessException("Please reload the page and try again");
        }
        return order;
    }

    private Order place(GuestCheckoutRequest request, String key) {
        coupons.checkGuest(request.getCouponCode(), request.getPhoneNumber());
        if (orders.countByPhoneNumberAndPaymentMethodAndPaymentStatusAndStatus(request.getPhoneNumber(), "ONLINE", "PENDING", "PENDING")
                >= MAX_UNPAID_PER_PHONE) {
            throw new BusinessException("There are already " + MAX_UNPAID_PER_PHONE + " unpaid orders with this mobile number. "
                    + "Please pay for one, or try again in 45 minutes.");
        }
        User guest = users.save(newGuest(request));
        carts.saveAll(lines(guest, request.getItems()));
        return orderService.placeOrder(guest, request, key);
    }

    private List<CartItem> lines(User user, List<GuestCheckoutRequest.Item> items) {
        Map<Long, Integer> quantities = new LinkedHashMap<>();
        items.forEach(i -> quantities.merge(i.productId(), i.quantity(), (a, b) -> Math.min(10, a + b)));
        List<CartItem> out = new ArrayList<>();
        quantities.forEach((id, quantity) -> out.add(new CartItem(user, products.findPublicById(id)
                .orElseThrow(() -> new BusinessException("A saree in your cart is no longer available. Please remove it and try again.")), quantity)));
        return out;
    }

    private User newGuest(GuestCheckoutRequest request) {
        String name = request.getFullName().trim().replaceAll("\\s+", " ");
        int space = name.indexOf(' ');
        User user = new User("guest-" + random(12), null, encoder.encode(random(32)),
                space < 0 ? name : name.substring(0, space), space < 0 ? null : name.substring(space + 1));
        user.setPhone(request.getPhoneNumber());
        user.setGuest(true);
        user.setRoles(new HashSet<>(Set.of(roles.findByName(ERole.ROLE_CUSTOMER)
                .orElseThrow(() -> new IllegalStateException("Customer role is missing from the database")))));
        return user;
    }

    private static String random(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        return sb.toString();
    }
}
