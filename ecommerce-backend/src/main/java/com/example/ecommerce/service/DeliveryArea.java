package com.example.ecommerce.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** City, state and PIN code read from the last line of a checkout address ("City, State - 500001"). Any part may be null. */
public record DeliveryArea(String city, String state, String pincode) {
    private static final Pattern LAST_LINE = Pattern.compile("([^,\\n]+),\\s*([^,\\n]+?)\\s*-\\s*([1-9][0-9]{5})\\s*$");
    private static final Pattern PIN = Pattern.compile("(?<![0-9])[1-9][0-9]{5}(?![0-9])");
    private static final DeliveryArea NONE = new DeliveryArea(null, null, null);

    public static DeliveryArea parse(String address) {
        if (address == null || address.isBlank()) return NONE;
        Matcher m = LAST_LINE.matcher(address.trim());
        if (m.find()) return new DeliveryArea(clip(m.group(1)), clip(m.group(2)), m.group(3));
        String pin = null;
        for (Matcher p = PIN.matcher(address); p.find(); ) pin = p.group();
        return pin == null ? NONE : new DeliveryArea(null, null, pin);
    }

    private static String clip(String s) {
        String t = s.trim();
        return t.isEmpty() ? null : t.length() > 60 ? t.substring(0, 60) : t;
    }
}
