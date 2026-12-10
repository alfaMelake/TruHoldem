package com.truholdem.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.truholdem.model.AdminAuditRecord;
import com.truholdem.repository.AdminAuditRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The audit trail of administrative actions. Each record is written in the transaction of
 * the change it describes: if the change rolls back, so does its record, and a change cannot
 * commit without one.
 */
@Service
public class AdminAuditService {

    private static final Logger log = LoggerFactory.getLogger(AdminAuditService.class);

    private final AdminAuditRepository repository;
    private final ObjectMapper json = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    public AdminAuditService(AdminAuditRepository repository) {
        this.repository = repository;
    }

    /**
     * Records one action.
     *
     * @param details what changed -- typically {@code before} and {@code after} -- as a map
     */
    public AdminAuditRecord record(TournamentActor actor, String action, String targetType, UUID targetId,
                                   UUID tournamentId, String reason, Map<String, Object> details) {
        AdminAuditRecord record = repository.save(new AdminAuditRecord(actor.userId(),
                actor.username() == null ? "unknown" : actor.username(), action, targetType, targetId,
                tournamentId, reason, toJson(details)));
        log.info("ADMIN {} by {} on {} {} (tournament {}): {}", action, actor.username(), targetType, targetId,
                tournamentId, reason);
        return record;
    }

    /**
     * Records one action that is not about a tournament: the wallet, cash tables, settings.
     * Same rules: written in the transaction of the change it describes.
     */
    public AdminAuditRecord record(AdminActor actor, String action, String targetType, UUID targetId,
                                   String reason, Map<String, Object> details) {
        AdminAuditRecord record = repository.save(new AdminAuditRecord(actor.userId(),
                actor.username() == null ? "unknown" : actor.username(), action, targetType, targetId,
                null, reason, toJson(details)));
        log.info("ADMIN {} by {} on {} {}: {}", action, actor.username(), targetType, targetId, reason);
        return record;
    }

    /** The latest actions on one thing: a deposit, a withdrawal, a player's wallet, a table. */
    public List<AdminAuditRecord> forTarget(UUID targetId, int limit) {
        return repository.findByTargetIdOrderByCreatedAtDesc(targetId, PageRequest.of(0, limit));
    }

    public List<AdminAuditRecord> forTournament(UUID tournamentId, int limit) {
        return repository.findByTournamentIdOrderByCreatedAtDesc(tournamentId, PageRequest.of(0, limit));
    }

    public List<AdminAuditRecord> latest(int limit) {
        return repository.findAllByOrderByCreatedAtDesc(PageRequest.of(0, limit));
    }

    private String toJson(Map<String, Object> details) {
        if (details == null || details.isEmpty()) {
            return null;
        }
        try {
            return json.writeValueAsString(details);
        } catch (JsonProcessingException e) {
            return String.valueOf(details);
        }
    }
}
