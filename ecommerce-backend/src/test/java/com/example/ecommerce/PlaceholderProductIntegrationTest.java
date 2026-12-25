package com.example.ecommerce;

import com.example.ecommerce.model.Product;
import com.example.ecommerce.service.ProductService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** A saree waiting for its real price stays out of the shop but is never deleted. */
class PlaceholderProductIntegrationTest extends IntegrationTestSupport {
    @Autowired MockMvc mvc;
    @Autowired ProductService service;

    private boolean inShop(Product p) {
        boolean list = service.getAllProducts().stream().anyMatch(x -> x.getId().equals(p.getId()));
        boolean search = service.searchProducts(p.getName()).stream().anyMatch(x -> x.getId().equals(p.getId()));
        boolean category = service.getProductsByCategory(p.getCategory().getId()).stream().anyMatch(x -> x.getId().equals(p.getId()));
        assertEquals(list, search);
        assertEquals(list, category);
        return list;
    }

    @Test
    void onlyPlaceholderPriceWithNoStockIsHidden() throws Exception {
        Product placeholder = product("99999.00", 0);
        Product soldOut = product("450.00", 0);
        Product dearButInStock = product("99999.00", 2);
        Product dearSoldOut = product("120000.00", 0);
        assertFalse(inShop(placeholder));
        assertTrue(inShop(soldOut), "an ordinary sold-out saree still shows as sold out");
        assertTrue(inShop(dearButInStock));
        assertTrue(inShop(dearSoldOut));
        mvc.perform(get("/api/products/" + placeholder.getId())).andExpect(status().isNotFound());
        assertTrue(products.findByIdAndDeletedFalse(placeholder.getId()).isPresent(), "kept, not deleted");

        placeholder.setPrice(new BigDecimal("899.00"));
        placeholder.setStockQuantity(3);
        products.save(placeholder);
        assertTrue(inShop(placeholder), "back in the shop once it has a price and stock");
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void theAdminSeesWhatIsHiddenAndWhatIsMissing() throws Exception {
        Product p = product("99999.00", 0);
        p.setFabric("Silk");
        p.setLengthMeters(new BigDecimal("6.30"));
        products.save(p);
        String row = "$[?(@.id == " + p.getId() + ")]";
        mvc.perform(get("/api/admin/products").accept(MediaType.APPLICATION_JSON)).andExpect(status().isOk())
                .andExpect(jsonPath(row + ".hiddenFromShop").value(true))
                .andExpect(jsonPath(row + ".lengthMeters").value(6.3));
        assertEquals(List.of("blouse piece", "care instructions", "saree code (SKU)"), ProductService.missingDetails(p));
    }
}
