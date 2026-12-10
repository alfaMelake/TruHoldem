package com.truholdem.service;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.truholdem.model.PlatformSetting;
import com.truholdem.model.SettingKey;
import com.truholdem.repository.PlatformSettingRepository;

/**
 * The settings administrators manage (see {@link SettingKey}): read with their defaults filled in,
 * changed only through {@link #change}, which checks the value, keeps who changed it and records
 * the change, before and after, in the audit log in the same transaction.
 */
@Service
@Transactional(readOnly = true)
public class PlatformSettingsService {

    private final PlatformSettingRepository settings;
    private final AdminAuditService audit;
    private final ApplicationEventPublisher events;
    private final org.springframework.core.env.Environment environment;

    public PlatformSettingsService(PlatformSettingRepository settings, AdminAuditService audit,
                                   ApplicationEventPublisher events, org.springframework.core.env.Environment environment) {
        this.settings = settings;
        this.audit = audit;
        this.events = events;
        this.environment = environment;
    }

    /**
     * What the server uses while a setting is left empty: its own configured value (the defaults
     * here are those the services fall back to). Null for settings that are never empty.
     */
    public String serverValue(SettingKey key) {
        return switch (key) {
            case CASH_ABSENT_SECONDS -> environment.getProperty("app.table.absent-seconds", "180");
            case CASH_AWAY_SECONDS -> environment.getProperty("app.table.refill-seconds", "300");
            case CASH_STRADDLES -> environment.getProperty("app.table.straddles", "true");
            case CASH_RUN_IT_TWICE -> environment.getProperty("app.table.run-it-twice", "true");
            default -> null;
        };
    }

    /** A setting changed: published in the transaction that changed it. */
    public record SettingChanged(SettingKey key, String before, String after) {
    }

    /** The stored value, or the default. */
    public String get(SettingKey key) {
        return settings.findById(key.key()).map(PlatformSetting::getValue).orElse(key.defaultValue());
    }

    /** Values read for the table clock, which asks every second: kept a few seconds. */
    private final java.util.concurrent.ConcurrentHashMap<SettingKey, Cached> cache = new java.util.concurrent.ConcurrentHashMap<>();

    private record Cached(String value, long until) {
    }

    /**
     * The value as {@link #get}, kept for up to five seconds: for code that asks very often (the
     * table clock). A change made here is seen at once; one made elsewhere within five seconds.
     */
    public String getCached(SettingKey key) {
        long now = System.currentTimeMillis();
        Cached cached = cache.get(key);
        if (cached != null && cached.until() > now) {
            return cached.value();
        }
        String value = get(key);
        cache.put(key, new Cached(value, now + 5_000));
        return value;
    }

    public boolean getBoolean(SettingKey key) {
        return Boolean.parseBoolean(get(key));
    }

    public long getLong(SettingKey key) {
        String value = get(key);
        return value == null || value.isBlank() ? 0 : Long.parseLong(value);
    }

    public int getInt(SettingKey key) {
        return (int) getLong(key);
    }

    /** Every setting with its current value. */
    public Map<SettingKey, String> all() {
        Map<SettingKey, String> values = new EnumMap<>(SettingKey.class);
        for (SettingKey key : SettingKey.values()) {
            values.put(key, key.defaultValue());
        }
        for (PlatformSetting stored : settings.findAll()) {
            SettingKey key = SettingKey.byKey(stored.getKey());
            if (key != null) {
                values.put(key, stored.getValue());
            }
        }
        return values;
    }

    /** Who last changed each stored setting, and when. */
    public List<PlatformSetting> stored() {
        return settings.findAll();
    }

    /**
     * Changes a setting.
     *
     * @return the value as stored
     * @throws IllegalArgumentException if the value is not one the setting can hold, or no reason is given
     */
    @Transactional
    public String change(SettingKey key, String written, String reason, AdminActor admin) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Give a reason: it is recorded in the audit log");
        }
        String value = key.normalize(written);
        String before = get(key);
        if (Objects.equals(before, value)) {
            return value;
        }
        PlatformSetting setting = settings.findById(key.key()).orElseGet(() -> new PlatformSetting(key.key()));
        setting.change(value, admin.userId(), admin.username());
        settings.save(setting);
        cache.remove(key);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("setting", key.key());
        details.put("before", before);
        details.put("after", value);
        audit.record(admin, "SETTING_CHANGED", "SETTING", null, reason.trim(), details);
        events.publishEvent(new SettingChanged(key, before, value));
        return value;
    }
}
