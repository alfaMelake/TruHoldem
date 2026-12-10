package com.truholdem.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

/**
 * One check of the books: every rule the money must obey, tested against what is stored, and
 * whatever did not hold. Nothing is ever corrected by a run; each issue says what was expected,
 * what was found and where, for a person to look into.
 */
@Entity
@Table(name = "reconciliation_runs", indexes = @Index(name = "idx_reconciliation_runs_started", columnList = "started_at"))
public class ReconciliationRun {

    /** What started the run. */
    public enum Trigger { SCHEDULED, MANUAL, STARTUP }

    /** How it ended. */
    public enum Status { RUNNING, CLEAN, ISSUES, FAILED }

    @Id
    private UUID id;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_kind", nullable = false, length = 16)
    private Trigger trigger;

    @Column(name = "triggered_by_name", length = 100)
    private String triggeredByName;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private Status status = Status.RUNNING;

    @Column(name = "checks_run", nullable = false)
    private int checksRun;

    @Column(name = "issues_found", nullable = false)
    private int issuesFound;

    @Column(name = "error", length = 1000)
    private String error;

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "reconciliation_issues", joinColumns = @JoinColumn(name = "run_id"))
    @OrderColumn(name = "entry_order")
    private List<Issue> issues = new ArrayList<>();

    protected ReconciliationRun() {
    }

    public ReconciliationRun(Trigger trigger, String triggeredByName) {
        this.id = UUID.randomUUID();
        this.trigger = trigger;
        this.triggeredByName = triggeredByName;
        this.startedAt = Instant.now();
    }

    /** Records how the run ended. */
    public void finish(int checksRun, List<Issue> found, String error) {
        this.checksRun = checksRun;
        this.issues.clear();
        this.issues.addAll(found);
        this.issuesFound = found.size();
        this.error = error == null ? null : error.length() > 1000 ? error.substring(0, 1000) : error;
        this.status = error != null ? Status.FAILED : found.isEmpty() ? Status.CLEAN : Status.ISSUES;
        this.finishedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public Trigger getTrigger() { return trigger; }
    public String getTriggeredByName() { return triggeredByName; }
    public Status getStatus() { return status; }
    public int getChecksRun() { return checksRun; }
    public int getIssuesFound() { return issuesFound; }
    public String getError() { return error; }
    public List<Issue> getIssues() { return Collections.unmodifiableList(issues); }

    /** One rule that did not hold. */
    @Embeddable
    public static class Issue {

        @Column(name = "check_code", nullable = false, length = 48)
        private String checkCode;

        @Column(name = "subject_type", length = 32)
        private String subjectType;

        @Column(name = "subject_id")
        private UUID subjectId;

        @Column(name = "expected_amount")
        private Long expected;

        @Column(name = "actual_amount")
        private Long actual;

        @Column(name = "detail", length = 1000)
        private String detail;

        protected Issue() {
        }

        public Issue(String checkCode, String subjectType, UUID subjectId, Long expected, Long actual, String detail) {
            this.checkCode = checkCode;
            this.subjectType = subjectType;
            this.subjectId = subjectId;
            this.expected = expected;
            this.actual = actual;
            this.detail = detail == null ? null : detail.length() > 1000 ? detail.substring(0, 1000) : detail;
        }

        public String getCheckCode() { return checkCode; }
        public String getSubjectType() { return subjectType; }
        public UUID getSubjectId() { return subjectId; }
        public Long getExpected() { return expected; }
        public Long getActual() { return actual; }
        public String getDetail() { return detail; }
    }
}
