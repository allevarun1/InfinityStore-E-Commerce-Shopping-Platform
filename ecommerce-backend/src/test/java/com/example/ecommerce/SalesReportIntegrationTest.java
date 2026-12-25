package com.example.ecommerce;

import com.example.ecommerce.model.*;
import com.example.ecommerce.service.SalesReportService;
import com.example.ecommerce.service.SalesReportService.Report;
import com.example.ecommerce.service.SalesReportService.Row;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.*;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Only money received and kept is counted, by Indian calendar day, without naming anyone. */
class SalesReportIntegrationTest extends IntegrationTestSupport {
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    @Autowired SalesReportService reports;
    @Autowired MockMvc mvc;

    /** An order placed at this time on an Indian clock. */
    private Order order(Product p, String indianTime, String payment, String city, String pin, String source, String campaign) {
        Order o = new Order(customer(), LocalDateTime.parse(indianTime).atZone(INDIA).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime(),
                "PENDING", new BigDecimal("998.00"), "Asha\n12 Lake Road\n" + city + ", Telangana - " + pin, "9876543210");
        o.setPaymentMethod("ONLINE");
        o.setPaymentStatus(payment);
        o.setPricingVersion(1);
        o.setShipCity(city);
        o.setShipPincode(pin);
        o.setUtmSource(source);
        o.setUtmCampaign(campaign);
        OrderItem i = new OrderItem(o, p, 1, new BigDecimal("899.00"));
        i.setProductName(p.getName());
        o.setOrderItems(new java.util.ArrayList<>(List.of(i)));
        return orders.save(o);
    }

    private static Row row(List<Row> rows, String label) {
        return rows.stream().filter(r -> r.label().equals(label)).findFirst().orElse(null);
    }

    @Test
    void countsPaidOrdersOnlyAndGroupsThem() {
        Product p = product("899.00", 50);
        order(p, "2031-03-10T10:00", "PAID", "Hyderabad", "500001", "meta", "saree899");
        order(p, "2031-03-10T11:00", "PAID", "hyderabad", "500002", "meta", "saree899");
        order(p, "2031-03-10T12:00", "PAID", "Warangal", "506002", null, null);
        order(p, "2031-03-10T13:00", "PENDING", "Hyderabad", "500001", "meta", "saree899");
        order(p, "2031-03-10T14:00", "FAILED", "Hyderabad", "500001", "meta", "saree899");
        order(p, "2031-03-10T15:00", "REFUNDED", "Hyderabad", "500001", "meta", "saree899");
        Order test = order(p, "2031-03-10T16:00", "PAID", "Hyderabad", "500001", "meta", "saree899");
        test.setTestPayment(true);
        orders.save(test);
        Order cancelled = order(p, "2031-03-10T17:00", "PAID", "Hyderabad", "500001", "meta", "saree899");
        cancelled.setStatus("CANCELLED");
        orders.save(cancelled);

        Report r = reports.report(LocalDate.parse("2031-03-10"), LocalDate.parse("2031-03-10"));
        assertEquals(3, r.orders());
        assertEquals(0, new BigDecimal("2994.00").compareTo(r.revenue()));
        assertEquals(2, row(r.byCity(), "Hyderabad").orders());
        assertEquals(1, row(r.byPincode(), "500001").orders());
        assertEquals(2, row(r.bySource(), "meta / saree899").orders());
        assertEquals(1, row(r.bySource(), "Unknown").orders());
        Row saree = r.byProduct().get(0);
        assertEquals(3, saree.units());
        assertEquals(0, new BigDecimal("2697.00").compareTo(saree.revenue()), "saree revenue leaves delivery out");
    }

    @Test
    void daysAreIndianDays() {
        Product p = product("899.00", 50);
        order(p, "2031-05-02T00:30", "PAID", "Hyderabad", "500001", null, null); // still 1 May in UTC
        order(p, "2031-05-02T23:30", "PAID", "Hyderabad", "500001", null, null);
        order(p, "2031-05-03T00:10", "PAID", "Hyderabad", "500001", null, null);
        assertEquals(2, reports.report(LocalDate.parse("2031-05-02"), LocalDate.parse("2031-05-02")).orders());
        assertEquals(0, reports.report(LocalDate.parse("2031-05-01"), LocalDate.parse("2031-05-01")).orders());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void theReportNamesNoCustomer() throws Exception {
        order(product("899.00", 50), "2031-07-01T10:00", "PAID", "Hyderabad", "500001", "meta", null);
        String body = mvc.perform(get("/api/admin/insights/sales-report?from=2031-07-01&to=2031-07-01")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains("Asha") || body.contains("9876543210") || body.contains("Lake Road") || body.contains("@test.local"), body);
        mvc.perform(get("/api/admin/insights/sales-report?from=2031-07-02&to=2031-07-01")).andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(roles = "CUSTOMER")
    void customersCannotSeeIt() throws Exception {
        mvc.perform(get("/api/admin/insights/sales-report?from=2031-07-01&to=2031-07-01")).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/analytics-settings")).andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void thePixelIdIsSetInAdminAndShownToTheStorefront() throws Exception {
        mvc.perform(put("/api/admin/analytics-settings").contentType(MediaType.APPLICATION_JSON).content("{\"metaPixelId\":\"<script>\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/admin/analytics-settings").contentType(MediaType.APPLICATION_JSON).content("{\"metaPixelId\":\" 123456789012345 \"}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/store/info")).andExpect(jsonPath("$.metaPixelId").value("123456789012345"));
        mvc.perform(put("/api/admin/analytics-settings").contentType(MediaType.APPLICATION_JSON).content("{\"metaPixelId\":\"\"}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/store/info")).andExpect(jsonPath("$.metaPixelId").doesNotExist());
    }
}
