package com.example.ecommerce.service;

import com.example.ecommerce.model.AppSetting;
import com.example.ecommerce.repository.AppSettingRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The Meta Pixel ID, which the owner sets in admin (saved in the database; it wins over META_PIXEL_ID). It is a public
 * number, not a secret. Saving it empty turns the pixel off.
 */
@Component
public class AnalyticsSettings {
    static final String KEY = "analytics.meta-pixel-id";

    @Autowired
    private AppSettingRepository settings;

    @Value("${app.analytics.meta-pixel-id:}")
    private String fromEnvironment;

    /** Null when the pixel is off. */
    public String metaPixelId() {
        String v = settings.findById(KEY).map(AppSetting::getValue).orElse(fromEnvironment);
        return v == null || v.isBlank() ? null : v.trim();
    }

    public void setMetaPixelId(String id) {
        String v = id == null ? "" : id.trim();
        if (!v.isEmpty() && !v.matches("[0-9]{5,20}")) {
            throw new BusinessException("The Meta Pixel ID is a number of about 15 or 16 digits. Copy it from Meta Events Manager.");
        }
        settings.save(new AppSetting(KEY, v));
        CatalogCache.invalidate(); // the public store info is cached
    }
}
