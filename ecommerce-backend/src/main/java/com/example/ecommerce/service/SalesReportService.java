package com.example.ecommerce.service;

import com.example.ecommerce.model.Order;
import com.example.ecommerce.model.OrderItem;
import com.example.ecommerce.repository.OrderRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Paid orders and revenue by city, PIN code, source and saree. Counts only money that was received and kept: unpaid,
 * cancelled, refunded and test orders are left out. Totals only; no customer is named.
 */
@Service
public class SalesReportService {
    static final String UNKNOWN = "Unknown";

    /** units is filled for sarees only. */
    public record Row(String label, int orders, Integer units, BigDecimal revenue) {
    }

    public record Report(LocalDate from, LocalDate to, int orders, BigDecimal revenue,
                         List<Row> byCity, List<Row> byPincode, List<Row> bySource, List<Row> byProduct) {
    }

    private static final class Tally {
        String label;
        int orders;
        int units;
        BigDecimal revenue = BigDecimal.ZERO;
    }

    @Autowired private OrderRepository orders;
    @Value("${app.automation.zone:Asia/Kolkata}") private String shopZone;

    /** Both days included, as days on the shop's (Indian) calendar. */
    @Transactional(readOnly = true)
    public Report report(LocalDate from, LocalDate to) {
        if (from.isAfter(to)) throw new BusinessException("The first date must be before the last date");
        if (ChronoUnit.DAYS.between(from, to) > 366) throw new BusinessException("Choose a period of up to one year");

        Map<String, Tally> city = new HashMap<>(), pin = new HashMap<>(), source = new HashMap<>(), product = new HashMap<>();
        int count = 0;
        BigDecimal revenue = BigDecimal.ZERO;
        for (Order o : orders.findBetween(serverTime(from), serverTime(to.plusDays(1)))) {
            if (!"PAID".equals(o.getPaymentStatus()) || !InsightsService.counts(o)) continue;
            BigDecimal paid = o.getTotalPrice();
            count++;
            revenue = revenue.add(paid);
            // Orders from before the area was stored: read it from the address.
            DeliveryArea area = o.getShipPincode() != null ? new DeliveryArea(o.getShipCity(), o.getShipState(), o.getShipPincode())
                    : DeliveryArea.parse(o.getShippingAddress());
            add(city, area.city(), paid);
            add(pin, area.pincode(), paid);
            add(source, sourceOf(o), paid);

            BigDecimal factor = InsightsService.discountFactor(o);
            Set<Long> seen = new HashSet<>();
            for (OrderItem i : o.getOrderItems()) {
                BigDecimal line = i.getPrice().multiply(BigDecimal.valueOf(i.getQuantity())).multiply(factor).setScale(2, RoundingMode.HALF_UP);
                Tally t = product.computeIfAbsent(String.valueOf(i.getProduct().getId()), k -> new Tally());
                String name = i.getProductName() != null ? i.getProductName() : i.getProduct().getName();
                t.label = i.getProduct().getSku() == null ? name : name + " (" + i.getProduct().getSku() + ")";
                if (seen.add(i.getProduct().getId())) t.orders++;
                t.units += i.getQuantity();
                t.revenue = t.revenue.add(line);
            }
        }
        return new Report(from, to, count, revenue, rows(city, false), rows(pin, false), rows(source, false), rows(product, true));
    }

    /** Order times are stored in the server's own time zone (UTC on the host), not the shop's. */
    private LocalDateTime serverTime(LocalDate day) {
        return day.atStartOfDay(ZoneId.of(shopZone)).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
    }

    static String sourceOf(Order o) {
        String s = o.getUtmSource() != null ? o.getUtmSource() : o.getFbclid() != null ? "facebook or instagram (no tag)" : null;
        if (o.getUtmCampaign() == null) return s;
        return (s == null ? "no source" : s) + " / " + o.getUtmCampaign();
    }

    /** "hyderabad" and "Hyderabad " are one row, shown the way it was first written. */
    private static void add(Map<String, Tally> map, String label, BigDecimal revenue) {
        String shown = label == null || label.isBlank() ? UNKNOWN : label.trim();
        Tally t = map.computeIfAbsent(shown.toLowerCase(Locale.ROOT), k -> new Tally());
        if (t.label == null) t.label = shown;
        t.orders++;

        t.revenue = t.revenue.add(revenue);
    }

    private static List<Row> rows(Map<String, Tally> map, boolean withUnits) {
        return map.values().stream()
                .sorted(Comparator.comparing((Tally t) -> t.revenue).reversed().thenComparing(t -> t.label))
                .map(t -> new Row(t.label, t.orders, withUnits ? t.units : null, t.revenue)).toList();
    }
}
