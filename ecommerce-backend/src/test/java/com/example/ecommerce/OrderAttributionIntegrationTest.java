package com.example.ecommerce;

import com.example.ecommerce.dto.OrderRequest;
import com.example.ecommerce.model.*;
import com.example.ecommerce.service.DeliveryArea;
import com.example.ecommerce.service.OrderService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.junit.jupiter.api.Assertions.*;

/** The ad that brought the shopper is kept on the order, and a strange ad link never stops a sale. */
class OrderAttributionIntegrationTest extends IntegrationTestSupport {
    @Autowired OrderService orderService;
    @Autowired ObjectMapper json;

    private Order place(OrderRequest r) {
        User u = customer();
        addToCart(u, product("899.00", 5), 1);
        return orders.findById(orderService.placeOrder(u, r, null).getId()).orElseThrow();
    }

    @Test
    void theSourceIsSavedOnTheOrder() throws Exception {
        OrderRequest r = json.readValue("""
                {"shippingAddress":"Asha\\n12 Lake Road\\nHyderabad, Telangana - 500001","phoneNumber":"9876543210","paymentMethod":"COD",
                 "attribution":{"utmSource":"meta","utmMedium":"ctwa","utmCampaign":"saree899","utmContent":"video-1","fbclid":"IwAR0abc"}}""", OrderRequest.class);
        Order o = place(r);
        assertEquals("meta", o.getUtmSource());
        assertEquals("ctwa", o.getUtmMedium());
        assertEquals("saree899", o.getUtmCampaign());
        assertEquals("video-1", o.getUtmContent());
        assertEquals("IwAR0abc", o.getFbclid());
        assertEquals("Hyderabad", o.getShipCity());
        assertEquals("Telangana", o.getShipState());
        assertEquals("500001", o.getShipPincode());
    }

    @Test
    void anOverlongOrOddAdLinkIsCutShortNotRefused() {
        OrderRequest r = request("COD");
        r.setAttribution(new OrderRequest.Attribution("m".repeat(5000), "  ", "sale\n\t2026", null, "f".repeat(5000)));
        Order o = place(r);
        assertEquals(100, o.getUtmSource().length());
        assertNull(o.getUtmMedium());
        assertEquals("sale  2026", o.getUtmCampaign());
        assertEquals(500, o.getFbclid().length());
    }

    @Test
    void noSourceMeansEmptyColumns() {
        Order o = place(request("COD"));
        assertNull(o.getUtmSource());
        assertNull(o.getFbclid());
    }

    @Test
    void theAreaIsReadFromTheLastLineOfTheAddress() {
        assertEquals(new DeliveryArea("Warangal", "Telangana", "506002"),
                DeliveryArea.parse("Asha\nFlat 500123, MG Road, Near Temple\nWarangal, Telangana - 506002"));
        assertEquals(new DeliveryArea(null, null, "506002"), DeliveryArea.parse("12 Main Road Warangal 506002"));
        assertEquals(new DeliveryArea(null, null, null), DeliveryArea.parse("no pin here"));
    }
}
