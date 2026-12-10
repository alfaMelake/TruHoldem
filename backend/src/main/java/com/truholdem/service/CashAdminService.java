package com.truholdem.service;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.truholdem.dto.AdminCashDto;
import com.truholdem.dto.AdminCashRequest;
import com.truholdem.model.Game;
import com.truholdem.model.GamePhase;
import com.truholdem.model.HandSettlement;
import com.truholdem.model.LedgerTransactionKind;
import com.truholdem.model.Money;
import com.truholdem.model.Player;
import com.truholdem.model.RakeRule;
import com.truholdem.model.SettingKey;
import com.truholdem.model.TableMoneyMode;
import com.truholdem.model.TableSession;
import com.truholdem.model.TableStatus;
import com.truholdem.model.User;
import com.truholdem.repository.GameRepository;
import com.truholdem.repository.HandHistoryRepository;
import com.truholdem.repository.HandSettlementRepository;
import com.truholdem.repository.LedgerTransactionRepository;
import com.truholdem.repository.RakeAttributionRepository;
import com.truholdem.repository.TableSessionRepository;
import com.truholdem.repository.UserRepository;

/**
 * Cash games for administrators: the business at a glance, the tables, live monitoring, players,
 * revenue and reports, and the actions administrators may take.
 *
 * <p>Where figures come from, so each can be traced:
 * <ul>
 *   <li><b>Money</b> -- rake, buy-ins, cash-outs -- only from posted ledger transactions; never
 *       worked out from pots or hand history.</li>
 *   <li><b>Hands</b> from the hands' settlement records (one per hand, written with the payout).</li>
 *   <li><b>Players and seat time</b> from the table sessions.</li>
 *   <li><b>What is happening now</b> from the tables themselves.</li>
 * </ul>
 * Days are calendar days in the platform's reporting time zone.
 *
 * <p>Every action that changes something takes its administrator and a reason, goes through the
 * same paths players' own actions do (a player removed from a table leaves exactly as leaving
 * does: never mid-hand, stack back to the wallet), and is written to the audit log in the same
 * transaction.
 */
@Service
@Transactional(readOnly = true)
public class CashAdminService {

    /** The longest range a report or chart may cover. */
    public static final int MAX_DAYS = 400;

    private final PokerGameService games;
    private final GameRepository tables;
    private final HandSettlementRepository settlements;
    private final LedgerTransactionRepository ledgerTx;
    private final TableSessionRepository sessions;
    private final RakeAttributionRepository attributions;
    private final RakeService rake;
    private final UserRepository users;
    private final WalletService wallets;
    private final LedgerService ledger;
    private final PlatformSettingsService settings;
    private final AdminAuditService audit;
    private final HandHistoryRepository histories;
    private final RefreshTokenService refreshTokens;

    public CashAdminService(PokerGameService games, GameRepository tables, HandSettlementRepository settlements,
                            LedgerTransactionRepository ledgerTx, TableSessionRepository sessions,
                            RakeAttributionRepository attributions, RakeService rake, UserRepository users,
                            WalletService wallets, LedgerService ledger, PlatformSettingsService settings,
                            AdminAuditService audit, HandHistoryRepository histories,
                            RefreshTokenService refreshTokens) {
        this.games = games;
        this.tables = tables;
        this.settlements = settlements;
        this.ledgerTx = ledgerTx;
        this.sessions = sessions;
        this.attributions = attributions;
        this.rake = rake;
        this.users = users;
        this.wallets = wallets;
        this.ledger = ledger;
        this.settings = settings;
        this.audit = audit;
        this.histories = histories;
        this.refreshTokens = refreshTokens;
    }

    // --------------------------------------------------------------------- ranges --

    /** A range of days, checked: from no later than to, at most {@link #MAX_DAYS} long. */
    public record Range(LocalDate from, LocalDate to) {
        public Range {
            if (from == null || to == null || to.isBefore(from)) {
                throw new IllegalArgumentException("The range runs from a day to the same day or a later one");
            }
            if (from.plusDays(MAX_DAYS).isBefore(to)) {
                throw new IllegalArgumentException("A range is at most " + MAX_DAYS + " days");
            }
        }

        long days() {
            return to.toEpochDay() - from.toEpochDay() + 1;
        }
    }

    /** The range asked for, or the last 30 days. */
    public Range range(LocalDate from, LocalDate to) {
        LocalDate today = ledger.today();
        LocalDate end = to == null ? today : to;
        LocalDate start = from == null ? end.minusDays(29) : from;
        return new Range(start, end);
    }

    private ZoneId zone() {
        return ledger.zone();
    }

    private Instant startOf(LocalDate day) {
        return day.atStartOfDay(zone()).toInstant();
    }

    private Instant endOf(LocalDate day) {
        return day.plusDays(1).atStartOfDay(zone()).toInstant();
    }

    private LocalDate dayOf(Instant at) {
        return at.atZone(zone()).toLocalDate();
    }

    // ------------------------------------------------------------------- overview --

    public AdminCashDto.Overview overview(LocalDate from, LocalDate to) {
        Range range = range(from, to);
        List<Game> cash = tables.findCashTables();
        int active = 0;
        int running = 0;
        int occupied = 0;
        int seatsInService = 0;
        int withPlayers = 0;
        long real = 0;
        long play = 0;
        Set<UUID> seated = new HashSet<>();
        for (Game t : cash) {
            int here = (int) t.getPlayers().stream().filter(p -> !p.isLeaving()).count();
            if (t.isActive()) {
                active++;
                seatsInService += t.getMaxSeats();
            }
            if (t.getTableStatus() == TableStatus.RUNNING) {
                running++;
            }
            if (here > 0) {
                withPlayers++;
            }
            occupied += here;
            t.getPlayers().stream().filter(p -> !p.isLeaving() && p.getUserId() != null).forEach(p -> seated.add(p.getUserId()));
            long chips = ChipAccountingService.tableChips(t);
            if (t.isRealMoney()) {
                real += Money.ofChips(chips);
            } else {
                play += chips;
            }
        }
        List<AdminCashDto.DayPoint> days = dayPoints(range);
        long hands = days.stream().mapToLong(AdminCashDto.DayPoint::hands).sum();
        long realHands = days.stream().mapToLong(AdminCashDto.DayPoint::realHands).sum();
        long rakeInRange = days.stream().mapToLong(AdminCashDto.DayPoint::rake).sum();
        int tablesPlayed = (int) settlements.cashHandsByTable(startOf(range.from()), endOf(range.to())).size();

        LocalDate today = ledger.today();
        long rakeToday = rakeBetween(today, today);
        long rakeWeek = rakeBetween(today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), today);
        long rakeMonth = rakeBetween(today.withDayOfMonth(1), today);
        long rakeAllTime = wallets.platformTotals().rake();

        return new AdminCashDto.Overview(settings.getBoolean(SettingKey.CASH_REAL_MONEY), cash.size(), active, running,
                occupied, seatsInService, seated.size(), real, play,
                seatsInService == 0 ? 0 : (double) occupied / seatsInService, hands, realHands,
                withPlayers == 0 ? 0 : (double) occupied / withPlayers,
                tablesPlayed == 0 ? 0 : (double) hands / tablesPlayed,
                rakeToday, rakeWeek, rakeMonth, rakeInRange, rakeAllTime, range.from(), range.to(), days);
    }

    private long rakeBetween(LocalDate from, LocalDate to) {
        return ledgerTx.rakeFacts(from, to).stream().mapToLong(r -> ((Number) r[4]).longValue()).sum();
    }

    /** Each day of the range: hands, rake, money in and out, active players. */
    private List<AdminCashDto.DayPoint> dayPoints(Range range) {
        Map<LocalDate, long[]> perDay = new TreeMap<>();
        for (LocalDate d = range.from(); !d.isAfter(range.to()); d = d.plusDays(1)) {
            perDay.put(d, new long[6]); // hands, realHands, rake, rakedHands, buyIns, cashOuts
        }
        for (Object[] row : settlements.cashHandTimes(startOf(range.from()), endOf(range.to()))) {
            long[] day = perDay.get(dayOf((Instant) row[0]));
            if (day != null) {
                day[0]++;
                if (row[1] == TableMoneyMode.REAL) {
                    day[1]++;
                }
            }
        }
        for (Object[] row : ledgerTx.rakeFacts(range.from(), range.to())) {
            long[] day = perDay.get((LocalDate) row[0]);
            if (day != null) {
                day[2] += ((Number) row[4]).longValue();
                day[3] += ((Number) row[3]).longValue();
            }
        }
        for (Object[] row : ledgerTx.tableMoneyByDay(range.from(), range.to())) {
            long[] day = perDay.get((LocalDate) row[0]);
            if (day == null) {
                continue;
            }
            long amount = ((Number) row[2]).longValue();
            if (row[1] == LedgerTransactionKind.CASH_OUT) {
                day[5] += -amount;
            } else {
                day[4] += amount;
            }
        }
        Map<LocalDate, Set<UUID>> players = activePlayersByDay(range);
        List<AdminCashDto.DayPoint> points = new ArrayList<>();
        perDay.forEach((d, v) -> points.add(new AdminCashDto.DayPoint(d, v[0], v[1], v[2], v[3], v[4], v[5],
                players.getOrDefault(d, Set.of()).size())));
        return points;
    }

    /** Who sat at a cash table on each day of the range. */
    private Map<LocalDate, Set<UUID>> activePlayersByDay(Range range) {
        Map<LocalDate, Set<UUID>> byDay = new HashMap<>();
        Instant now = Instant.now();
        for (TableSession s : sessions.overlapping(startOf(range.from()), endOf(range.to()))) {
            LocalDate first = dayOf(s.getStartedAt());
            LocalDate last = dayOf(s.getEndedAt() == null ? now : s.getEndedAt());
            if (first.isBefore(range.from())) {
                first = range.from();
            }
            if (last.isAfter(range.to())) {
                last = range.to();
            }
            for (LocalDate d = first; !d.isAfter(last); d = d.plusDays(1)) {
                byDay.computeIfAbsent(d, x -> new HashSet<>()).add(s.getUserId());
            }
        }
        return byDay;
    }

    // --------------------------------------------------------------------- tables --

    public List<AdminCashDto.TableRow> tables() {
        Map<UUID, Long> rakeByTable = new HashMap<>();
        for (Object[] row : ledgerTx.rakeByTable()) {
            rakeByTable.put((UUID) row[0], ((Number) row[1]).longValue());
        }
        Map<UUID, Object[]> handsByTable = new HashMap<>();
        for (Object[] row : settlements.allCashHandsByTable()) {
            handsByTable.put((UUID) row[0], row);
        }
        Map<UUID, RakeRule> own = new HashMap<>();
        for (RakeRule r : rake.tableRules()) {
            own.put(r.getTableId(), r);
        }
        return tables.findCashTables().stream()
                .sorted(Comparator.comparing(Game::isActive).reversed()
                        .thenComparingInt(Game::getBigBlind).thenComparing(Game::getName, Comparator.nullsLast(String::compareTo)))
                .map(t -> {
                    Object[] h = handsByTable.get(t.getId());
                    return new AdminCashDto.TableRow(t.getId(), t.getName(), t.getGameType().name(), t.getMoneyMode().name(),
                            t.getPendingMoneyMode() == null ? null : t.getPendingMoneyMode().name(), t.isActive(),
                            t.isAcceptingPlayers(), t.isLobbyTable(), t.getTableStatus() == null ? null : t.getTableStatus().name(),
                            t.getSmallBlind(), t.getBigBlind(), t.getMinBuyIn(), t.getMaxBuyIn(), t.getMaxSeats(),
                            (int) t.getPlayers().stream().filter(p -> !p.isLeaving()).count(),
                            ChipAccountingService.tableChips(t), t.getHandNumber(),
                            h == null ? 0 : ((Number) h[1]).longValue(), rakeByTable.getOrDefault(t.getId(), 0L),
                            t.getTurnSeconds(), h == null ? null : (Instant) h[2], t.getCreatedAt(),
                            own.containsKey(t.getId()) ? rakeView(own.get(t.getId()), t.getName()) : null);
                })
                .toList();
    }

    /** A rake rule as administrators see it. */
    public static AdminCashDto.RakeRule rakeView(RakeRule r, String tableName) {
        return new AdminCashDto.RakeRule(r.getId(), r.getScope().name(), r.getGameType().name(), r.getTableId(), tableName,
                r.getPercentBp(), r.getCapChips(), r.getMinPotChips(), r.isNoFlopNoDrop(), r.isEnabled(),
                r.getEffectiveFrom(), r.getSupersededAt(), r.getCreatedByName(), r.getReason());
    }

    /**
     * A new cash table in the lobby, playing for money or free chips as the platform's setting says.
     */
    @Transactional
    public AdminCashDto.TableRow createTable(AdminCashRequest.Table request, AdminActor admin) {
        int minBb = request.minBuyInBb() != null ? request.minBuyInBb() : settings.getInt(SettingKey.CASH_NEW_TABLE_MIN_BB);
        int maxBb = request.maxBuyInBb() != null ? request.maxBuyInBb() : settings.getInt(SettingKey.CASH_NEW_TABLE_MAX_BB);
        int turn = request.turnSeconds() != null ? request.turnSeconds()
                : settings.getInt(SettingKey.CASH_NEW_TABLE_TURN_SECONDS);
        Game made = games.createTable(request.name(), request.maxSeats(), request.smallBlind(), request.bigBlind(),
                admin.userId());
        Game configured = games.configureCashTable(made.getId(), request.name(), request.smallBlind(), request.bigBlind(),
                request.maxSeats(), minBb, maxBb, turn);
        games.listInLobby(made.getId(), "admin-" + made.getId());
        Map<String, Object> details = describe(configured);
        details.put("moneyMode", configured.getMoneyMode().name());
        audit.record(admin, "TABLE_CREATED", "TABLE", made.getId(), reasonOr(request.reason(), "New table"), details);
        return row(made.getId());
    }

    @Transactional
    public AdminCashDto.TableRow updateTable(UUID id, AdminCashRequest.Table request, AdminActor admin) {
        Game before = games.loadGame(id).orElseThrow(() -> new NoSuchElementException("No such table"));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("before", describe(before));
        Game after = games.configureCashTable(id, request.name(), request.smallBlind(), request.bigBlind(),
                request.maxSeats(),
                request.minBuyInBb() != null ? request.minBuyInBb() : before.getMinBuyInBb(),
                request.maxBuyInBb() != null ? request.maxBuyInBb() : before.getMaxBuyInBb(),
                request.turnSeconds());
        details.put("after", describe(after));
        audit.record(admin, "TABLE_CHANGED", "TABLE", id, reasonOr(request.reason(), "Table settings changed"), details);
        return row(id);
    }

    /** Takes a table out of service or puts it back, or closes it to new players or opens it. */
    @Transactional
    public AdminCashDto.TableRow setAvailability(UUID id, Boolean active, Boolean accepting, String reason, AdminActor admin) {
        requireReason(reason);
        if (active == null && accepting == null) {
            throw new IllegalArgumentException("Say whether the table is in service, or whether it takes new players");
        }
        Game table = games.loadGame(id).orElseThrow(() -> new NoSuchElementException("No such table"));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("activeBefore", table.isActive());
        details.put("acceptingBefore", table.isAcceptingPlayers());
        games.setTableAvailability(id, active, accepting);
        if (active != null) {
            details.put("active", active);
        }
        if (accepting != null) {
            details.put("accepting", accepting);
        }
        String action = active != null ? (active ? "TABLE_ACTIVATED" : "TABLE_DEACTIVATED")
                : (Boolean.TRUE.equals(accepting) ? "TABLE_OPENED" : "TABLE_CLOSED");
        audit.record(admin, action, "TABLE", id, reason.trim(), details);
        return row(id);
    }

    private AdminCashDto.TableRow row(UUID id) {
        return tables().stream().filter(r -> r.id().equals(id)).findFirst()
                .orElseThrow(() -> new NoSuchElementException("No such table"));
    }

    private static Map<String, Object> describe(Game t) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("name", t.getName());
        d.put("stakes", t.getSmallBlind() + "/" + t.getBigBlind());
        d.put("seats", t.getMaxSeats());
        d.put("buyIn", t.getMinBuyInBb() + "-" + t.getMaxBuyInBb() + " BB");
        d.put("turnSeconds", t.getTurnSeconds());
        return d;
    }

    // ----------------------------------------------------------------------- live --

    /** Every cash table with players, as it stands: stacks, bets, street and turn -- never cards. */
    public List<AdminCashDto.LiveTable> live() {
        Instant now = Instant.now();
        return tables.findCashTables().stream()
                .filter(t -> !t.getPlayers().isEmpty())
                .sorted(Comparator.comparing((Game t) -> t.getTableStatus() != TableStatus.RUNNING).thenComparing(Game::getName))
                .map(t -> {
                    Player toAct = t.isHandInProgress() ? t.getCurrentPlayer() : null;
                    List<AdminCashDto.LiveSeat> seats = t.getPlayers().stream()
                            .sorted(Comparator.comparingInt(Player::getSeatPosition))
                            .map(p -> new AdminCashDto.LiveSeat(p.getSeatPosition(), p.getId(), p.getUserId(), p.getName(),
                                    p.getChips(), p.getPendingTopUp(), p.getBetAmount(), p.isFolded(), p.isAllIn(),
                                    p.isSittingOut(), p.isAway(), p.isLeaving(), toAct != null && toAct.getId().equals(p.getId())))
                            .toList();
                    Instant started = t.getHandStartedAt();
                    return new AdminCashDto.LiveTable(t.getId(), t.getName(), t.getMoneyMode().name(),
                            t.getTableStatus() == null ? null : t.getTableStatus().name(),
                            t.getPhase() == null ? null : phaseName(t.getPhase()), t.getHandNumber(), t.getCurrentPot(),
                            t.getCurrentBet(), toAct == null ? null : toAct.getName(), t.getTurnEndsAt(), started,
                            t.isHandInProgress() && started != null ? Duration.between(started, now).getSeconds() : null,
                            t.getRunCount(), t.getSmallBlind(), t.getBigBlind(), seats);
                })
                .toList();
    }

    private static String phaseName(GamePhase phase) {
        return phase.name();
    }

    // -------------------------------------------------------------------- players --

    /**
     * Players who have sat at cash tables, latest activity first. A search matches part of a name,
     * or a whole user id (which finds an account even before its first session).
     */
    public List<AdminCashDto.PlayerRow> players(String text, int limit) {
        String query = text == null ? "" : text.trim().toLowerCase(java.util.Locale.ROOT);
        PageRequest page = PageRequest.of(0, Math.max(1, Math.min(limit, 200)));
        UUID asId = uuidOrNull(query);
        if (asId != null) {
            return users.existsById(asId) ? playerRows(List.of(asId)) : List.of();
        }
        List<Object[]> found = query.isEmpty() ? sessions.playersByActivity(page)
                : sessions.playersNamed("%" + query + "%", page);
        return playerRows(found.stream().map(r -> (UUID) r[0]).toList());
    }

    private static UUID uuidOrNull(String text) {
        try {
            return text.length() == 36 ? UUID.fromString(text) : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Each player's row, in the order given. Money figures are chips (one chip is one birr), from
     * finished real-money sessions; "at tables" is their real-money stacks now.
     */
    private List<AdminCashDto.PlayerRow> playerRows(List<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<UUID, User> accounts = new HashMap<>();
        users.findAllById(ids).forEach(u -> accounts.put(u.getId(), u));
        Map<UUID, Object[]> real = byUser(sessions.realTotalsByUser(ids));
        Map<UUID, Object[]> activity = byUser(sessions.activityOf(ids));
        Map<UUID, Object[]> hands = byUser(settlements.cashHandsOf(ids));
        Map<UUID, Object[]> raked = byUser(attributions.totalsFor(ids));
        Map<UUID, long[]> seatsNow = new HashMap<>();
        for (Game t : tables.findCashTables()) {
            for (Player p : t.getPlayers()) {
                if (p.getUserId() != null && !p.isLeaving()) {
                    long[] s = seatsNow.computeIfAbsent(p.getUserId(), x -> new long[2]);
                    s[0]++;
                    if (t.isRealMoney()) {
                        s[1] += p.getChips() + p.getPendingTopUp();
                    }
                }
            }
        }
        List<AdminCashDto.PlayerRow> rows = new ArrayList<>();
        for (UUID id : ids) {
            User u = accounts.get(id);
            long boughtIn = number(real.get(id), 2);
            long cashedOut = number(real.get(id), 3);
            long[] now = seatsNow.getOrDefault(id, new long[2]);
            Object[] act = activity.get(id);
            rows.add(new AdminCashDto.PlayerRow(id, u == null ? "Deleted account" : u.getUsername(), u != null && u.isActive(),
                    u == null ? null : u.getCashBlockedUntil(), u == null ? null : u.getCashBlockReason(), (int) now[0],
                    now[1], number(act, 1), boughtIn, cashedOut, cashedOut - boughtIn, number(hands.get(id), 1),
                    number(raked.get(id), 1), act == null ? null : (Instant) act[2]));
        }
        return rows;
    }

    private static Map<UUID, Object[]> byUser(List<Object[]> rows) {
        Map<UUID, Object[]> map = new HashMap<>();
        for (Object[] row : rows) {
            map.put((UUID) row[0], row);
        }
        return map;
    }

    private static long number(Object[] row, int index) {
        return row == null || row[index] == null ? 0 : ((Number) row[index]).longValue();
    }

    public AdminCashDto.PlayerDetail player(UUID userId) {
        User user = users.findById(userId).orElseThrow(() -> new NoSuchElementException("No such player"));
        AdminCashDto.PlayerRow row = playerRows(List.of(userId)).get(0);
        List<AdminCashDto.CurrentSeat> seats = new ArrayList<>();
        for (Game t : tables.findCashTables()) {
            for (Player p : t.getPlayers()) {
                if (userId.equals(p.getUserId())) {
                    seats.add(new AdminCashDto.CurrentSeat(t.getId(), t.getName(), t.getMoneyMode().name(), p.getSeatPosition(),
                            p.getChips(), p.getPendingTopUp(), t.isHandInProgress() && !p.isFolded(), p.isAway(), p.isLeaving()));
                }
            }
        }
        List<AdminCashDto.SessionRow> history = sessions.findByUserIdOrderByStartedAtDesc(userId, PageRequest.of(0, 50))
                .stream().map(CashAdminService::sessionRow).toList();
        List<AdminCashDto.HandRow> recent = settlements.findCashHandsOf(userId, PageRequest.of(0, 25)).stream()
                .map(h -> handRow(h, userId)).toList();
        return new AdminCashDto.PlayerDetail(row, wallets.playerWallet(user.getId()), seats, history, recent);
    }

    private static AdminCashDto.SessionRow sessionRow(TableSession s) {
        return new AdminCashDto.SessionRow(s.getId(), s.getTableId(), s.getTableName(), s.getMoneyMode().name(),
                s.getStatus().name(), s.getStartedAt(), s.getEndedAt(), s.getSmallBlind(), s.getBigBlind(), s.getBoughtIn(),
                s.getBuyIns(), s.getCashedOut(), s.getStatus() == TableSession.Status.CLOSED ? s.getCashedOut() - s.getBoughtIn() : 0,
                s.getEndReason() == null ? null : s.getEndReason().name());
    }

    private static AdminCashDto.HandRow handRow(HandSettlement h, UUID userId) {
        int net = h.getSeats().stream().filter(s -> userId.equals(s.getUserId())).mapToInt(HandSettlement.Seat::getNet).sum();
        return new AdminCashDto.HandRow(h.getId(), h.getGameId(), h.getHandNumber(), h.getSettledAt(),
                h.getMoneyMode().name(), h.getTotalInPot(), h.getTotalRake(), net);
    }

    /**
     * Takes a player's seat at a table away, exactly as leaving does: between hands at once; during a
     * hand they are folded out unless all in (their hand plays on), and the seat goes once the hand
     * is over. Their stack goes back to their wallet. Never interrupts a hand.
     */
    @Transactional
    public void removeFromTable(UUID userId, UUID tableId, String reason, AdminActor admin) {
        requireReason(reason);
        Game table = games.loadGame(tableId).orElseThrow(() -> new NoSuchElementException("No such table"));
        Player seat = table.getPlayers().stream().filter(p -> userId.equals(p.getUserId())).findFirst()
                .orElseThrow(() -> new NoSuchElementException("That player has no seat at this table"));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("table", table.getName());
        details.put("stack", seat.getChips() + seat.getPendingTopUp());
        details.put("midHand", table.isHandInProgress());
        games.leaveTable(tableId, seat.getId(), TableSession.EndReason.ADMIN_REMOVED);
        audit.record(admin, "PLAYER_REMOVED_FROM_TABLE", "PLAYER", userId, reason.trim(), details);
    }

    /** Keeps a player from taking cash-table seats until a moment; null lifts the restriction. */
    @Transactional
    public AdminCashDto.PlayerRow restrict(UUID userId, Instant until, String reason, AdminActor admin) {
        requireReason(reason);
        User user = users.findById(userId).orElseThrow(() -> new NoSuchElementException("No such player"));
        if (until != null && !until.isAfter(Instant.now())) {
            throw new IllegalArgumentException("A restriction runs until a moment still to come");
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("before", user.getCashBlockedUntil());
        details.put("until", until);
        user.blockCashGames(until, reason.trim(), admin.username());
        users.save(user);
        audit.record(admin, until == null ? "CASH_RESTRICTION_LIFTED" : "CASH_RESTRICTED", "PLAYER", userId, reason.trim(), details);
        return playerRows(List.of(userId)).get(0);
    }

    /**
     * Signs a player out everywhere, at once: every sign-in made before now is refused -- its
     * tokens on the next request, a table connection on the next move it sends -- and none can be
     * renewed. Their seats are untouched: a seat with no page open is given up by the table clock
     * like any disconnection, and its stack returned.
     */
    @Transactional
    public void signOutEverywhere(UUID userId, String reason, AdminActor admin) {
        requireReason(reason);
        User user = users.findById(userId).orElseThrow(() -> new NoSuchElementException("No such player"));
        user.signOutEverywhere(Instant.now());
        users.save(user);
        refreshTokens.deleteByUser(user);
        audit.record(admin, "PLAYER_SIGNED_OUT", "PLAYER", userId, reason.trim(), Map.of());
    }

    // -------------------------------------------------------------------- revenue --

    public AdminCashDto.Revenue revenue(LocalDate from, LocalDate to) {
        Range range = range(from, to);
        Map<String, long[]> byDay = new TreeMap<>();
        Map<String, long[]> byTable = new HashMap<>();
        Map<String, long[]> byGame = new TreeMap<>();
        long total = 0;
        long raked = 0;
        for (Object[] row : ledgerTx.rakeFacts(range.from(), range.to())) {
            long hands = ((Number) row[3]).longValue();
            long amount = ((Number) row[4]).longValue();
            total += amount;
            raked += hands;
            add(byDay, row[0].toString(), amount, hands);
            add(byTable, String.valueOf(row[1]), amount, hands);
            add(byGame, Objects.toString(row[2], "NLHE"), amount, hands);
        }
        Map<String, String> tableNames = tableNames(byTable.keySet());
        List<AdminCashDto.RevenueRow> players = new ArrayList<>();
        List<Object[]> attributed = attributions.byPlayer(range.from(), range.to(), PageRequest.of(0, 100));
        Map<UUID, String> names = wallets.usernames(attributed.stream().map(r -> (UUID) r[0]).filter(Objects::nonNull).toList());
        for (Object[] row : attributed) {
            UUID id = (UUID) row[0];
            players.add(new AdminCashDto.RevenueRow(String.valueOf(id), id == null ? "Unknown" : names.getOrDefault(id, id.toString()),
                    Money.ofChips(((Number) row[1]).longValue()), ((Number) row[2]).longValue()));
        }
        long realHands = settlements.cashHandTimes(startOf(range.from()), endOf(range.to())).stream()
                .filter(r -> r[1] == TableMoneyMode.REAL).count();
        return new AdminCashDto.Revenue(range.from(), range.to(), total, raked, realHands, raked == 0 ? 0 : total / raked,
                rows(byDay, Function.identity()), rows(byTable, key -> tableNames.getOrDefault(key, "Removed table")).stream()
                        .sorted(Comparator.comparingLong(AdminCashDto.RevenueRow::rake).reversed()).toList(),
                rows(byGame, key -> key), players);
    }

    private static void add(Map<String, long[]> into, String key, long amount, long hands) {
        long[] v = into.computeIfAbsent(key, k -> new long[2]);
        v[0] += amount;
        v[1] += hands;
    }

    private static List<AdminCashDto.RevenueRow> rows(Map<String, long[]> from, Function<String, String> label) {
        List<AdminCashDto.RevenueRow> out = new ArrayList<>();
        from.forEach((k, v) -> out.add(new AdminCashDto.RevenueRow(k, label.apply(k), v[0], v[1])));
        return out;
    }

    private Map<String, String> tableNames(Collection<String> ids) {
        Map<String, String> names = new HashMap<>();
        List<UUID> uuids = new ArrayList<>();
        for (String id : ids) {
            try {
                uuids.add(UUID.fromString(id));
            } catch (IllegalArgumentException ignored) {
                // "null": rake with no table, which cannot happen; shown as removed
            }
        }
        if (!uuids.isEmpty()) {
            for (Object[] row : tables.findNamesByIdIn(uuids)) {
                names.put(row[0].toString(), (String) row[1]);
            }
        }
        return names;
    }

    // -------------------------------------------------------------------- reports --

    /** Daily, weekly or monthly figures over a range, with the same-length range before it for comparison. */
    public AdminCashDto.Report report(LocalDate from, LocalDate to, String period) {
        Range range = range(from, to);
        String unit = period == null ? "day" : period.toLowerCase(java.util.Locale.ROOT);
        if (!Set.of("day", "week", "month").contains(unit)) {
            throw new IllegalArgumentException("A report is by day, week or month");
        }
        List<AdminCashDto.DayPoint> days = dayPoints(range);
        Map<LocalDate, Set<UUID>> active = activePlayersByDay(range);
        Map<UUID, Instant> firsts = firstSessions(active.values().stream().flatMap(Set::stream).distinct().toList());

        List<AdminCashDto.ReportRow> rows = new ArrayList<>();
        LocalDate start = range.from();
        while (!start.isAfter(range.to())) {
            LocalDate end = switch (unit) {
                case "week" -> start.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
                case "month" -> start.with(TemporalAdjusters.lastDayOfMonth());
                default -> start;
            };
            if (end.isAfter(range.to())) {
                end = range.to();
            }
            rows.add(reportRow(label(unit, start), start, end, days, active, firsts));
            start = end.plusDays(1);
        }
        AdminCashDto.ReportRow total = reportRow("Total", range.from(), range.to(), days, active, firsts);
        Range before = new Range(range.from().minusDays(range.days()), range.from().minusDays(1));
        List<AdminCashDto.DayPoint> beforeDays = dayPoints(before);
        Map<LocalDate, Set<UUID>> beforeActive = activePlayersByDay(before);
        Map<UUID, Instant> beforeFirsts = firstSessions(beforeActive.values().stream().flatMap(Set::stream).distinct().toList());
        AdminCashDto.ReportRow previous = reportRow("Previous period", before.from(), before.to(), beforeDays, beforeActive,
                beforeFirsts);

        Map<String, String> names = new HashMap<>();
        List<Object[]> byTable = settlements.cashHandsByTable(startOf(range.from()), endOf(range.to()));
        List<UUID> tableIds = byTable.stream().map(r -> (UUID) r[0]).toList();
        if (!tableIds.isEmpty()) {
            for (Object[] n : tables.findNamesByIdIn(tableIds)) {
                names.put(n[0].toString(), (String) n[1]);
            }
        }
        List<AdminCashDto.Ranked> topTables = byTable.stream()
                .sorted(Comparator.comparingLong((Object[] r) -> ((Number) r[1]).longValue()).reversed())
                .limit(10)
                .map(r -> new AdminCashDto.Ranked(r[0].toString(), names.getOrDefault(r[0].toString(), "Removed table"),
                        ((Number) r[1]).longValue()))
                .toList();
        List<Object[]> byPlayer = settlements.cashHandsByPlayer(startOf(range.from()), endOf(range.to()));
        Map<UUID, String> usernames = wallets.usernames(byPlayer.stream().map(r -> (UUID) r[0]).toList());
        List<AdminCashDto.Ranked> topPlayers = byPlayer.stream()
                .sorted(Comparator.comparingLong((Object[] r) -> ((Number) r[1]).longValue()).reversed())
                .limit(10)
                .map(r -> new AdminCashDto.Ranked(r[0].toString(), usernames.getOrDefault((UUID) r[0], r[0].toString()),
                        ((Number) r[1]).longValue()))
                .toList();

        long realInPlay = tables.findCashTables().stream().filter(Game::isRealMoney)
                .mapToLong(t -> Money.ofChips(ChipAccountingService.tableChips(t))).sum();
        return new AdminCashDto.Report(unit, range.from(), range.to(), rows, total, previous, realInPlay, topTables, topPlayers);
    }

    private Map<UUID, Instant> firstSessions(List<UUID> ids) {
        Map<UUID, Instant> firsts = new HashMap<>();
        if (ids.isEmpty()) {
            return firsts;
        }
        for (Object[] row : sessions.firstSessions(ids)) {
            firsts.put((UUID) row[0], (Instant) row[1]);
        }
        return firsts;
    }

    private AdminCashDto.ReportRow reportRow(String label, LocalDate from, LocalDate to, List<AdminCashDto.DayPoint> days,
                                             Map<LocalDate, Set<UUID>> active, Map<UUID, Instant> firsts) {
        long hands = 0;
        long realHands = 0;
        long buyIns = 0;
        long cashOuts = 0;
        long rakeTotal = 0;
        long rakedHands = 0;
        for (AdminCashDto.DayPoint d : days) {
            if (d.date().isBefore(from) || d.date().isAfter(to)) {
                continue;
            }
            hands += d.hands();
            realHands += d.realHands();
            buyIns += d.buyIns();
            cashOuts += d.cashOuts();
            rakeTotal += d.rake();
            rakedHands += d.rakedHands();
        }
        Set<UUID> players = new HashSet<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            players.addAll(active.getOrDefault(d, Set.of()));
        }
        Instant periodStart = startOf(from);
        Instant periodEnd = endOf(to);
        int newPlayers = (int) players.stream().map(firsts::get)
                .filter(first -> first != null && !first.isBefore(periodStart) && first.isBefore(periodEnd)).count();
        return new AdminCashDto.ReportRow(label, from, to, hands, realHands, players.size(), newPlayers,
                players.size() - newPlayers, seatUtilization(periodStart, periodEnd), buyIns, cashOuts, rakeTotal, rakedHands);
    }

    /**
     * Occupied seat-time over the period, as the table sessions record it, divided by the seat-time
     * of the tables in service now over the same period (0 to 1).
     */
    private double seatUtilization(Instant from, Instant to) {
        Instant end = to.isAfter(Instant.now()) ? Instant.now() : to;
        if (!end.isAfter(from)) {
            return 0;
        }
        double capacity = tables.findCashTables().stream().filter(Game::isActive).mapToInt(Game::getMaxSeats).sum()
                * (double) Duration.between(from, end).getSeconds();
        if (capacity <= 0) {
            return 0;
        }
        double occupied = 0;
        for (TableSession s : sessions.overlapping(from, end)) {
            Instant a = s.getStartedAt().isBefore(from) ? from : s.getStartedAt();
            Instant b = s.getEndedAt() == null || s.getEndedAt().isAfter(end) ? end : s.getEndedAt();
            if (b.isAfter(a)) {
                occupied += Duration.between(a, b).getSeconds();
            }
        }
        return Math.min(1, occupied / capacity);
    }

    private static String label(String unit, LocalDate start) {
        return switch (unit) {
            case "week" -> "Week of " + start;
            case "month" -> start.getYear() + "-" + String.format("%02d", start.getMonthValue());
            default -> start.toString();
        };
    }

    // ---------------------------------------------------------------------- hands --

    /** A hand's actions in order, from its readable history. */
    public List<AdminCashDto.HandAction> handActions(UUID tableId, int handNumber) {
        return histories.findFirstByGameIdAndHandNumber(tableId, handNumber)
                .map(h -> h.getActions().stream()
                        .map(a -> new AdminCashDto.HandAction(a.playerName(), a.action(), a.amount(), a.phase(), a.timestamp()))
                        .toList())
                .orElse(List.of());
    }

    // ------------------------------------------------------------------------ CSV --

    /** The revenue in CSV: by day, by table, by game type, by player. */
    public String revenueCsv(LocalDate from, LocalDate to) {
        AdminCashDto.Revenue r = revenue(from, to);
        StringBuilder csv = new StringBuilder("group,key,label,rake_birr,raked_hands\n");
        appendRevenue(csv, "day", r.byDay());
        appendRevenue(csv, "table", r.byTable());
        appendRevenue(csv, "game_type", r.byGameType());
        appendRevenue(csv, "player_attributed", r.byPlayer());
        csv.append("total,,,").append(Money.format(r.totalRake())).append(',').append(r.rakedHands()).append('\n');
        return csv.toString();
    }

    private static void appendRevenue(StringBuilder csv, String group, List<AdminCashDto.RevenueRow> rows) {
        for (AdminCashDto.RevenueRow row : rows) {
            csv.append(group).append(',').append(cell(row.key())).append(',').append(cell(row.label())).append(',')
                    .append(Money.format(row.rake())).append(',').append(row.rakedHands()).append('\n');
        }
    }

    public String reportCsv(LocalDate from, LocalDate to, String period) {
        AdminCashDto.Report r = report(from, to, period);
        StringBuilder csv = new StringBuilder("period,from,to,hands,real_money_hands,active_players,new_players,"
                + "returning_players,seat_utilization,buy_ins_birr,cash_outs_birr,rake_birr,raked_hands\n");
        List<AdminCashDto.ReportRow> all = new ArrayList<>(r.rows());
        all.add(r.total());
        all.add(r.previousTotal());
        for (AdminCashDto.ReportRow row : all) {
            csv.append(cell(row.label())).append(',').append(row.from()).append(',').append(row.to()).append(',')
                    .append(row.hands()).append(',').append(row.realHands()).append(',').append(row.activePlayers()).append(',')
                    .append(row.newPlayers()).append(',').append(row.returningPlayers()).append(',')
                    .append(String.format(java.util.Locale.ROOT, "%.4f", row.seatUtilization())).append(',')
                    .append(Money.format(row.buyIns())).append(',').append(Money.format(row.cashOuts())).append(',')
                    .append(Money.format(row.rake())).append(',').append(row.rakedHands()).append('\n');
        }
        return csv.toString();
    }

    /** A CSV cell: quoted when it holds a comma, a quote or a line break; a leading formula sign neutralised. */
    static String cell(String value) {
        if (value == null) {
            return "";
        }
        String v = value;
        if (!v.isEmpty() && "=+-@".indexOf(v.charAt(0)) >= 0) {
            v = "'" + v;
        }
        if (v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r")) {
            return "\"" + v.replace("\"", "\"\"") + "\"";
        }
        return v;
    }

    private static void requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Give a reason: it is recorded in the audit log");
        }
    }

    private static String reasonOr(String reason, String otherwise) {
        return reason == null || reason.isBlank() ? otherwise : reason.trim();
    }
}
