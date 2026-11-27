package com.truholdem.controller;

import com.truholdem.config.api.ApiV1Config;
import com.truholdem.dto.AdminTournamentDto;
import com.truholdem.dto.CreateTournamentRequest;
import com.truholdem.model.Tournament;
import com.truholdem.service.AdminTournamentService;
import com.truholdem.service.GameAuthorizationService;
import com.truholdem.service.TournamentActor;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The tournament administration API. Administrators only: the ADMIN role is checked here and
 * again by the URL rule in {@code SecurityConfig}, whatever the client shows. Every change is
 * recorded in the audit log with the administrator's name and the reason given; changes that
 * cannot be undone, or that touch chips, entries or prizes, require a reason.
 */
@RestController
@ApiV1Config
@RequestMapping("/admin/tournaments")
@PreAuthorize("hasRole('ADMIN')")
@Validated
@Tag(name = "Tournament administration", description = "Administrators: manage and monitor tournaments")
@SecurityRequirement(name = "bearerAuth")
public class AdminTournamentController {

    private final AdminTournamentService admin;
    private final GameAuthorizationService authorization;

    public AdminTournamentController(AdminTournamentService admin, GameAuthorizationService authorization) {
        this.admin = admin;
        this.authorization = authorization;
    }

    /** Why an action was taken: kept in the audit log. */
    public record Reason(@Size(max = 500) String reason) {
    }

    public record RequiredReason(@NotBlank(message = "Give a reason: it is recorded in the audit log")
                                 @Size(max = 500) String reason) {
    }

    public record EditRequest(@Valid CreateTournamentRequest settings, @Size(max = 500) String reason) {
    }

    public record AddPlayerRequest(@NotBlank String username, @Size(max = 500) String reason) {
    }

    public record ExtendRequest(@Min(1) int throughLevel, @NotBlank @Size(max = 500) String reason) {
    }

    public record TransferRequest(UUID fromEntryId, UUID toEntryId, @Min(1) int amount,
                                  @NotBlank @Size(max = 500) String reason) {
    }

    // ------------------------------------------------------------------ reading --

    @GetMapping
    @Operation(summary = "Overview", description = "Every tournament by status, with counts")
    public ResponseEntity<AdminTournamentDto.Overview> overview() {
        return ResponseEntity.ok(admin.overview());
    }

    @GetMapping("/{id}")
    @Operation(summary = "One tournament in full",
            description = "Settings, entries, waiting list, live tables and seats, integrity, events and audit")
    public ResponseEntity<AdminTournamentDto.Detail> detail(@PathVariable UUID id) {
        return ResponseEntity.ok(admin.detail(id));
    }

    @GetMapping("/{id}/events")
    @Operation(summary = "Event log", description = "The tournament's events after a sequence number")
    public ResponseEntity<List<AdminTournamentDto.Event>> events(@PathVariable UUID id,
                                                                 @RequestParam(defaultValue = "0") long after) {
        return ResponseEntity.ok(admin.eventsAfter(id, after));
    }

    @GetMapping("/audit")
    @Operation(summary = "Audit trail", description = "The latest administrative actions across all tournaments")
    public ResponseEntity<List<AdminTournamentDto.Audit>> audit(@RequestParam(defaultValue = "200") int limit) {
        return ResponseEntity.ok(admin.auditTrail(Math.max(1, Math.min(limit, 1000))));
    }

    // ---------------------------------------------------------------- lifecycle --

    @PostMapping
    @Operation(summary = "Create a tournament")
    public ResponseEntity<Map<String, Object>> create(@Valid @RequestBody CreateTournamentRequest request) {
        Tournament t = admin.create(request, actor());
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", t.getId()));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Edit a tournament before it starts")
    public ResponseEntity<Void> edit(@PathVariable UUID id, @Valid @RequestBody EditRequest request) {
        if (request.settings() == null) {
            throw new IllegalArgumentException("Send the tournament's settings");
        }
        admin.update(id, request.settings(), request.reason(), actor());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/start")
    public ResponseEntity<Void> start(@PathVariable UUID id) {
        admin.start(id, actor());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/pause")
    public ResponseEntity<Void> pause(@PathVariable UUID id, @RequestBody(required = false) Reason body) {
        admin.pause(id, body == null ? null : body.reason(), actor());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/resume")
    public ResponseEntity<Void> resume(@PathVariable UUID id, @RequestBody(required = false) Reason body) {
        admin.resume(id, body == null ? null : body.reason(), actor());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<Void> cancel(@PathVariable UUID id, @Valid @RequestBody RequiredReason body) {
        admin.cancel(id, body.reason(), actor());
        return ResponseEntity.noContent().build();
    }

    // ------------------------------------------------- registration and periods --

    @PostMapping("/{id}/entries")
    @Operation(summary = "Register a player by username")
    public ResponseEntity<Void> addPlayer(@PathVariable UUID id, @Valid @RequestBody AddPlayerRequest body) {
        admin.addPlayer(id, body.username(), body.reason(), actor());
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{id}/entries/{entryId}")
    @Operation(summary = "Remove an entrant before the start")
    public ResponseEntity<Void> removeEntry(@PathVariable UUID id, @PathVariable UUID entryId,
                                            @Valid @RequestBody RequiredReason body) {
        admin.removeEntry(id, entryId, body.reason(), actor());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/entries/{entryId}/disqualify")
    @Operation(summary = "Disqualify an entry",
            description = "Out now; chips taken out of play; prize withheld. Between hands only.")
    public ResponseEntity<Void> disqualify(@PathVariable UUID id, @PathVariable UUID entryId,
                                           @Valid @RequestBody RequiredReason body) {
        admin.disqualify(id, entryId, body.reason(), actor());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/waitlist/{waitlistId}/promote")
    public ResponseEntity<Void> promote(@PathVariable UUID id, @PathVariable UUID waitlistId,
                                        @RequestBody(required = false) Reason body) {
        admin.promoteWaitlisted(id, waitlistId, body == null ? null : body.reason(), actor());
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{id}/waitlist/{waitlistId}")
    public ResponseEntity<Void> removeWaitlisted(@PathVariable UUID id, @PathVariable UUID waitlistId,
                                                 @RequestBody(required = false) Reason body) {
        admin.removeWaitlisted(id, waitlistId, body == null ? null : body.reason(), actor());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/late-registration/close")
    public ResponseEntity<Void> closeLateRegistration(@PathVariable UUID id, @Valid @RequestBody RequiredReason body) {
        admin.closeLateRegistration(id, body.reason(), actor());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/late-registration/extend")
    public ResponseEntity<Void> extendLateRegistration(@PathVariable UUID id, @Valid @RequestBody ExtendRequest body) {
        admin.extendLateRegistration(id, body.throughLevel(), body.reason(), actor());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/rebuy-period/end")
    public ResponseEntity<Void> endRebuyPeriod(@PathVariable UUID id, @Valid @RequestBody RequiredReason body) {
        admin.endRebuyPeriod(id, body.reason(), actor());
        return ResponseEntity.noContent().build();
    }

    // ------------------------------------------------------ exceptional actions --

    @PostMapping("/{id}/corrections/chip-transfer")
    @Operation(summary = "Correct a chip error",
            description = "Moves chips from one entry to another; the total in play is unchanged. Between hands only.")
    public ResponseEntity<Void> transferChips(@PathVariable UUID id, @Valid @RequestBody TransferRequest body) {
        if (body.fromEntryId() == null || body.toEntryId() == null) {
            throw new IllegalArgumentException("Choose the two entries");
        }
        admin.transferChips(id, body.fromEntryId(), body.toEntryId(), body.amount(), body.reason(), actor());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/tables/{tableId}/void-hand")
    @Operation(summary = "Void the hand in progress",
            description = "Every player dealt in gets the stack they started the hand with back")
    public ResponseEntity<Void> voidHand(@PathVariable UUID id, @PathVariable UUID tableId,
                                         @Valid @RequestBody RequiredReason body) {
        admin.voidHand(id, tableId, body.reason(), actor());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/director/run")
    @Operation(summary = "Run the director now", description = "One round of the director, after an interruption")
    public ResponseEntity<Void> runDirector(@PathVariable UUID id, @RequestBody(required = false) Reason body) {
        admin.runDirector(id, body == null ? null : body.reason(), actor());
        return ResponseEntity.noContent().build();
    }

    private TournamentActor actor() {
        UUID userId = authorization.getCurrentUserId()
                .orElseThrow(() -> new AccessDeniedException("You must be signed in"));
        if (!authorization.isAdmin()) {
            throw new AccessDeniedException("Administrators only");
        }
        return TournamentActor.admin(userId, authorization.getCurrentUsername().orElse("admin"));
    }
}
