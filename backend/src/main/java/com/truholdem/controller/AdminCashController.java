package com.truholdem.controller;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.truholdem.config.api.ApiV1Config;
import com.truholdem.dto.AdminCashDto;
import com.truholdem.dto.AdminCashRequest;
import com.truholdem.model.Game;
import com.truholdem.model.GameType;
import com.truholdem.model.RakeRule;
import com.truholdem.model.SettingKey;
import com.truholdem.service.AdminActor;
import com.truholdem.service.CashAdminService;
import com.truholdem.service.GameAuthorizationService;
import com.truholdem.service.PlatformSettingsService;
import com.truholdem.service.PokerGameService;
import com.truholdem.service.RakeService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * Cash-game administration. Administrators only: the ADMIN role is checked here and again by the
 * URL rule in {@code SecurityConfig}. Every change takes its administrator from the signed-in
 * request, carries a reason, and is in the audit log. Date ranges are calendar days in the
 * platform's reporting time zone; left out, the last 30 days.
 */
@RestController
@ApiV1Config
@RequestMapping("/admin/cash")
@PreAuthorize("hasRole('ADMIN')")
@Validated
@Tag(name = "Cash game administration", description = "Administrators: tables, rake, players and reports")
@SecurityRequirement(name = "bearerAuth")
public class AdminCashController {

    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final RakeService rake;
    private final PokerGameService games;
    private final PlatformSettingsService settings;
    private final GameAuthorizationService authorization;
    private final CashAdminService cash;

    public AdminCashController(RakeService rake, PokerGameService games, PlatformSettingsService settings,
                               GameAuthorizationService authorization, CashAdminService cash) {
        this.rake = rake;
        this.games = games;
        this.settings = settings;
        this.authorization = authorization;
        this.cash = cash;
    }

    private AdminActor actor() {
        UUID id = authorization.getCurrentUserId()
                .orElseThrow(() -> new AccessDeniedException("Sign in as an administrator"));
        String name = authorization.getCurrentUsername()
                .orElseThrow(() -> new AccessDeniedException("Sign in as an administrator"));
        return new AdminActor(id, name);
    }

    // ------------------------------------------------------------------------ overview --

    @GetMapping("/overview")
    @Operation(summary = "The cash games at a glance",
            description = "Tables, seats and money in play now; hands, players and rake over the range, day by day")
    public ResponseEntity<AdminCashDto.Overview> overview(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok(cash.overview(from, to));
    }

    // -------------------------------------------------------------------------- tables --

    @GetMapping("/tables")
    @Operation(summary = "Every cash table", description = "In service or not, with its settings, hands and rake")
    public ResponseEntity<List<AdminCashDto.TableRow>> tables() {
        return ResponseEntity.ok(cash.tables());
    }

    @PostMapping("/tables")
    @Operation(summary = "Open a new cash table",
            description = "Listed in the lobby at once, for money or free chips as the real-money setting says")
    public ResponseEntity<AdminCashDto.TableRow> createTable(@Valid @RequestBody AdminCashRequest.Table request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(cash.createTable(request, actor()));
    }

    @PutMapping("/tables/{tableId}")
    @Operation(summary = "Change a table's settings",
            description = "Name and time to act at any time; stakes, seats and buy-in range only while nobody is seated")
    public ResponseEntity<AdminCashDto.TableRow> updateTable(@PathVariable UUID tableId,
                                                             @Valid @RequestBody AdminCashRequest.Table request) {
        return ResponseEntity.ok(cash.updateTable(tableId, request, actor()));
    }

    @PutMapping("/tables/{tableId}/availability")
    @Operation(summary = "Take a table out of service, or close it to new players",
            description = "The players seated play on and leave with their stacks; nobody new sits down")
    public ResponseEntity<AdminCashDto.TableRow> setAvailability(@PathVariable UUID tableId,
                                                                 @Valid @RequestBody AdminCashRequest.Availability request) {
        return ResponseEntity.ok(cash.setAvailability(tableId, request.active(), request.acceptingPlayers(),
                request.reason(), actor()));
    }

    @GetMapping("/tables/{tableId}/hands/{handNumber}/actions")
    @Operation(summary = "A hand's actions in order", description = "From the hand's history; no cards")
    public ResponseEntity<List<AdminCashDto.HandAction>> handActions(@PathVariable UUID tableId,
                                                                     @PathVariable int handNumber) {
        return ResponseEntity.ok(cash.handActions(tableId, handNumber));
    }

    // ---------------------------------------------------------------------------- live --

    @GetMapping("/live")
    @Operation(summary = "The tables with players, as they stand",
            description = "Seats, stacks, bets, street, pot and whose turn it is. Never anybody's cards.")
    public ResponseEntity<List<AdminCashDto.LiveTable>> live() {
        return ResponseEntity.ok(cash.live());
    }

    // ------------------------------------------------------------------------- players --

    @GetMapping("/players")
    @Operation(summary = "Cash-game players", description = "Latest activity first; q matches part of a name, or a user id")
    public ResponseEntity<List<AdminCashDto.PlayerRow>> players(@RequestParam(required = false) String q,
                                                                @RequestParam(defaultValue = "50") int limit) {
        return ResponseEntity.ok(cash.players(q, limit));
    }

    @GetMapping("/players/{userId}")
    @Operation(summary = "One player", description = "Their seats now, wallet, sessions and recent hands")
    public ResponseEntity<AdminCashDto.PlayerDetail> player(@PathVariable UUID userId) {
        return ResponseEntity.ok(cash.player(userId));
    }

    @PostMapping("/players/{userId}/tables/{tableId}/remove")
    @Operation(summary = "Remove a player from a table",
            description = "Exactly as leaving: at once between hands, otherwise folded out (an all-in hand plays on) "
                    + "and the seat goes when the hand is over. The stack goes back to their wallet.")
    public ResponseEntity<Void> removeFromTable(@PathVariable UUID userId, @PathVariable UUID tableId,
                                                @Valid @RequestBody AdminCashRequest.Reason request) {
        cash.removeFromTable(userId, tableId, request.reason(), actor());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/players/{userId}/restriction")
    @Operation(summary = "Keep a player away from cash tables, or let them back",
            description = "Until a moment; no moment lifts it. Seats they hold now are not taken away.")
    public ResponseEntity<AdminCashDto.PlayerRow> restrict(@PathVariable UUID userId,
                                                           @Valid @RequestBody AdminCashRequest.Restriction request) {
        return ResponseEntity.ok(cash.restrict(userId, request.until(), request.reason(), actor()));
    }

    @PostMapping("/players/{userId}/sign-out")
    @Operation(summary = "Sign a player out everywhere",
            description = "At once: every sign-in made before now is refused, and no table connection may act")
    public ResponseEntity<Void> signOutEverywhere(@PathVariable UUID userId,
                                                  @Valid @RequestBody AdminCashRequest.Reason request) {
        cash.signOutEverywhere(userId, request.reason(), actor());
        return ResponseEntity.noContent().build();
    }

    // ------------------------------------------------------------------------- revenue --

    @GetMapping("/revenue")
    @Operation(summary = "Rake taken", description = "By day, table, game type and player, from the ledger")
    public ResponseEntity<AdminCashDto.Revenue> revenue(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok(cash.revenue(from, to));
    }

    @GetMapping("/revenue/csv")
    @Operation(summary = "Rake taken, as CSV")
    public ResponseEntity<String> revenueCsv(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        CashAdminService.Range range = cash.range(from, to);
        return csv("rake-" + range.from() + "-to-" + range.to() + ".csv", cash.revenueCsv(range.from(), range.to()));
    }

    // ------------------------------------------------------------------------- reports --

    @GetMapping("/reports")
    @Operation(summary = "Figures by day, week or month",
            description = "Gameplay and money kept apart, with the same-length period before for comparison")
    public ResponseEntity<AdminCashDto.Report> report(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "day") String period) {
        return ResponseEntity.ok(cash.report(from, to, period));
    }

    @GetMapping("/reports/csv")
    @Operation(summary = "Figures by day, week or month, as CSV")
    public ResponseEntity<String> reportCsv(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "day") String period) {
        CashAdminService.Range range = cash.range(from, to);
        return csv("cash-report-" + period + "-" + range.from() + "-to-" + range.to() + ".csv",
                cash.reportCsv(range.from(), range.to(), period));
    }

    private static ResponseEntity<String> csv(String filename, String body) {
        return ResponseEntity.ok()
                .contentType(CSV)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                .body(body);
    }

    // ---------------------------------------------------------------------------- rake --

    @GetMapping("/rake")
    @Operation(summary = "Rake rules",
            description = "The global rule per game type, tables' own rules, and every version ever in force")
    public ResponseEntity<AdminCashDto.RakeRules> rakeRules() {
        Map<UUID, String> names = games.listCashTables().stream()
                .collect(Collectors.toMap(Game::getId, Game::getName, (a, b) -> a));
        return ResponseEntity.ok(new AdminCashDto.RakeRules(
                java.util.Arrays.stream(GameType.values()).map(rake::globalRule).filter(java.util.Objects::nonNull)
                        .map(r -> view(r, names)).toList(),
                rake.tableRules().stream().map(r -> view(r, names)).toList(),
                rake.history(200).stream().map(r -> view(r, names)).toList(),
                settings.getBoolean(SettingKey.CASH_REAL_MONEY)));
    }

    @PutMapping("/rake/global/{gameType}")
    @Operation(summary = "Change the global rake rule",
            description = "A new version, for hands dealt from now. Switching the rake on needs a cap per hand.")
    public ResponseEntity<AdminCashDto.RakeRule> changeGlobalRake(@PathVariable GameType gameType,
                                                                  @Valid @RequestBody AdminCashRequest.RakeRule request) {
        RakeRule rule = rake.changeGlobal(gameType, change(request), actor());
        return ResponseEntity.ok(view(rule, Map.of()));
    }

    @PutMapping("/tables/{tableId}/rake")
    @Operation(summary = "Give a table its own rake rule", description = "Replaces the global rule at that table from its next hand")
    public ResponseEntity<AdminCashDto.RakeRule> changeTableRake(@PathVariable UUID tableId,
                                                                 @Valid @RequestBody AdminCashRequest.RakeRule request) {
        Game table = games.loadGame(tableId).orElseThrow(() -> new java.util.NoSuchElementException("No such table"));
        if (table.isTournamentTable()) {
            throw new IllegalArgumentException("Tournament tables take no rake");
        }
        RakeRule rule = rake.changeForTable(tableId, table.getGameType(), change(request), actor());
        return ResponseEntity.ok(view(rule, Map.of(tableId, table.getName())));
    }

    @DeleteMapping("/tables/{tableId}/rake")
    @Operation(summary = "End a table's own rake rule", description = "The global rule applies there again from its next hand")
    public ResponseEntity<Void> clearTableRake(@PathVariable UUID tableId, @Valid @RequestBody AdminCashRequest.Reason request) {
        rake.clearForTable(tableId, request.reason(), actor());
        return ResponseEntity.noContent().build();
    }

    private static RakeService.RuleChange change(AdminCashRequest.RakeRule request) {
        return new RakeService.RuleChange(basisPoints(request.percent()), request.capChips(), request.minPotChips(),
                request.noFlopNoDrop(), request.enabled(), request.reason());
    }

    /** "7" is 700 basis points, "7.25" is 725; more than two decimals is refused. */
    static int basisPoints(String percent) {
        try {
            BigDecimal value = new BigDecimal(percent.trim());
            return value.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).intValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            throw new IllegalArgumentException("Write the percentage with at most two decimals, for example 7 or 7.5");
        }
    }

    private static AdminCashDto.RakeRule view(RakeRule r, Map<UUID, String> tableNames) {
        return CashAdminService.rakeView(r, r.getTableId() == null ? null : tableNames.get(r.getTableId()));
    }
}
