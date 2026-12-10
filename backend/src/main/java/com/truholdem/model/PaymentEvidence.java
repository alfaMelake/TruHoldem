package com.truholdem.model;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Basic;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * A file a player attached to a deposit request: a receipt or a screenshot of the payment.
 *
 * <p>Something for the administrator to look at, never proof on its own: a picture of a payment is
 * easy to make, so approval rests on the platform's own statement. Only pictures (JPEG, PNG, WebP)
 * and PDF are accepted, recognised by their content rather than their name, and kept small.
 */
@Entity
@Table(name = "payment_evidence", indexes = @Index(name = "idx_payment_evidence_deposit", columnList = "deposit_id"))
public class PaymentEvidence {

    /** The largest file accepted. */
    public static final int MAX_BYTES = 2 * 1024 * 1024;

    @Id
    private UUID id;

    @Column(name = "deposit_id", nullable = false)
    private UUID depositId;

    @Column(name = "file_name", length = 120)
    private String fileName;

    @Column(name = "content_type", nullable = false, length = 60)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private int sizeBytes;

    @Column(name = "sha256", nullable = false, length = 64)
    private String sha256;

    /**
     * Plain bytes: {@code bytea} on PostgreSQL, binary varying on H2 -- never a large object,
     * which PostgreSQL would keep outside the row. The column itself is made by the changelog
     * (29); the length here only shapes the column Hibernate makes for the tests, kept at H2's
     * largest binary varying so it stays one.
     */
    @Basic(fetch = FetchType.LAZY)
    @JdbcTypeCode(SqlTypes.VARBINARY)
    @Column(name = "data", nullable = false, length = 1_048_576)
    private byte[] data;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected PaymentEvidence() {
    }

    public PaymentEvidence(UUID depositId, String fileName, String contentType, byte[] data, String sha256) {
        this.id = UUID.randomUUID();
        this.depositId = depositId;
        this.fileName = fileName;
        this.contentType = contentType;
        this.data = data;
        this.sizeBytes = data.length;
        this.sha256 = sha256;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getDepositId() { return depositId; }
    public String getFileName() { return fileName; }
    public String getContentType() { return contentType; }
    public int getSizeBytes() { return sizeBytes; }
    public String getSha256() { return sha256; }
    public byte[] getData() { return data; }
    public Instant getCreatedAt() { return createdAt; }
}
