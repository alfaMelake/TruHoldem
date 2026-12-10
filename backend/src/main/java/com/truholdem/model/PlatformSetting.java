package com.truholdem.model;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * One setting an administrator has changed from its default (see {@link SettingKey}). A setting
 * with no row has its default. Every change is in the audit log, with the value before and after.
 */
@Entity
@Table(name = "platform_settings")
public class PlatformSetting {

    @Id
    @Column(name = "setting_key", length = 80)
    private String key;

    @Column(name = "setting_value", length = 2000)
    private String value;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by_id")
    private UUID updatedById;

    @Column(name = "updated_by_name", length = 100)
    private String updatedByName;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected PlatformSetting() {
    }

    public PlatformSetting(String key) {
        this.key = key;
        this.updatedAt = Instant.now();
    }

    public void change(String value, UUID byId, String byName) {
        this.value = value;
        this.updatedById = byId;
        this.updatedByName = byName;
        this.updatedAt = Instant.now();
    }

    public String getKey() { return key; }
    public String getValue() { return value; }
    public Instant getUpdatedAt() { return updatedAt; }
    public UUID getUpdatedById() { return updatedById; }
    public String getUpdatedByName() { return updatedByName; }
    public Long getVersion() { return version; }
}
