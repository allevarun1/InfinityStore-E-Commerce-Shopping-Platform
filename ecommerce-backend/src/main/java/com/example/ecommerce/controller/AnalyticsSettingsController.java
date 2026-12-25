package com.example.ecommerce.controller;

import com.example.ecommerce.service.AnalyticsSettings;
import com.example.ecommerce.service.AuditService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Which advertising pixel the storefront loads (after the shopper accepts cookies). */
@RestController
@RequestMapping("/api/admin/analytics-settings")
@PreAuthorize("hasRole('ADMIN')")
public class AnalyticsSettingsController {
    @Autowired private AnalyticsSettings analytics;
    @Autowired private AuditService audit;

    public record Settings(String metaPixelId) {
    }

    @GetMapping
    public ResponseEntity<Settings> get() {
        return ResponseEntity.ok(new Settings(analytics.metaPixelId()));
    }

    @PutMapping
    @Transactional
    public ResponseEntity<Settings> update(@RequestBody Settings request) {
        analytics.setMetaPixelId(request.metaPixelId());
        audit.record("META_PIXEL_CHANGED", "Settings", null, "pixel=" + analytics.metaPixelId());
        return get();
    }
}
