package com.stockpilot.common.activity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.TenantId;

/** One entry in a document's timeline. Append-only (a DB trigger rejects updates). */
@Entity
@Immutable
@Table(name = "document_activity")
public class DocumentActivity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @TenantId
    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private DocType docType;

    @Column(nullable = false)
    private long docId;

    @Column(nullable = false, length = 30)
    private String action;

    @Column(length = 500)
    private String detail;

    private Long userId;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    protected DocumentActivity() {}

    DocumentActivity(DocType docType, long docId, String action, String detail, Long userId) {
        this.docType = docType;
        this.docId = docId;
        this.action = action;
        this.detail = detail == null || detail.length() <= 500 ? detail : detail.substring(0, 497) + "...";
        this.userId = userId;
    }

    public Long getId() { return id; }
    public String getAction() { return action; }
    public String getDetail() { return detail; }
    public Long getUserId() { return userId; }
    public Instant getCreatedAt() { return createdAt; }
}
