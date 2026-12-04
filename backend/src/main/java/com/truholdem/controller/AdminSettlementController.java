package com.truholdem.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.truholdem.config.api.ApiV1Config;
import com.truholdem.dto.HandSettlementDto;
import com.truholdem.dto.HandSettlementSummaryDto;
import com.truholdem.service.SettlementRecordService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * The hands' permanent settlement records, for administrators: to look into a hand, a payout or
 * a dispute. Read-only. The ADMIN role is checked here and again by the URL rule in
 * {@code SecurityConfig}. Administrators see every seat's cards.
 */
@RestController
@ApiV1Config
@RequestMapping("/admin/settlements")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Settlement records", description = "Administrators: how each hand's pots were paid")
@SecurityRequirement(name = "bearerAuth")
public class AdminSettlementController {

    private final SettlementRecordService settlementRecords;

    public AdminSettlementController(SettlementRecordService settlementRecords) {
        this.settlementRecords = settlementRecords;
    }

    @GetMapping
    @Operation(summary = "Find settlement records",
            description = "Newest first: one table's when gameId is given (one hand with handNumber), "
                    + "otherwise the latest across every table")
    public ResponseEntity<List<HandSettlementSummaryDto>> list(
            @Parameter(description = "The table") @RequestParam(required = false) UUID gameId,
            @Parameter(description = "The hand at that table") @RequestParam(required = false) Integer handNumber,
            @Parameter(description = "How many, at most " + SettlementRecordService.MAX_LISTED)
            @RequestParam(defaultValue = "50") int limit) {
        return ResponseEntity.ok(settlementRecords.list(gameId, handNumber, limit));
    }

    @GetMapping("/{id}")
    @Operation(summary = "One settlement record in full",
            description = "Every seat with its cards, contributions, refunds, winnings and answer to running "
                    + "the board twice; every pot with each share paid from it run by run; each run's board")
    public ResponseEntity<HandSettlementDto> detail(@PathVariable UUID id) {
        return settlementRecords.detail(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}
