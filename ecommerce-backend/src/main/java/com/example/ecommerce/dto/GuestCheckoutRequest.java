package com.example.ecommerce.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.util.List;

/** Checkout without an account: the usual checkout details plus the visitor's name and browser cart. */
public class GuestCheckoutRequest extends OrderRequest {
    public record Item(@NotNull Long productId, @NotNull @Min(1) @Max(10) Integer quantity) {
    }

    /** What a guest's cart costs; nothing is saved. */
    public record Quote(@NotEmpty(message = "Your cart is empty") @Size(max = 20) @Valid List<Item> items, @Size(max = 40) String coupon) {
    }

    @NotBlank(message = "Please enter your name")
    @Size(min = 2, max = 80, message = "Please enter your name")
    private String fullName;

    @NotEmpty(message = "Your cart is empty")
    @Size(max = 20)
    @Valid
    private List<Item> items;

    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }
    public List<Item> getItems() { return items; }
    public void setItems(List<Item> items) { this.items = items; }
}
