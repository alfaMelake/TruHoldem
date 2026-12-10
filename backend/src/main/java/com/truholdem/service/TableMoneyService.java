package com.truholdem.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.truholdem.model.Game;
import com.truholdem.model.LedgerTransactionKind;
import com.truholdem.model.Money;
import com.truholdem.model.Player;
import com.truholdem.model.SettingKey;
import com.truholdem.model.TableMoneyMode;
import com.truholdem.model.TableSession;
import com.truholdem.model.User;
import com.truholdem.repository.GameRepository;
import com.truholdem.repository.TableSessionRepository;
import com.truholdem.repository.UserRepository;

/**
 * Where a cash table's chips meet the wallet.
 *
 * <p>Called by the table itself, inside the table's own transaction, at every moment chips come to
 * a seat or leave it -- so the money moves with the chips or not at all:
 * <ul>
 *   <li><b>{@link #bringIn}</b>: a buy-in, a refill, a top-up. At a real-money table the amount
 *       moves from the player's available balance into the table's escrow, under the player's
 *       lock, so it is either covered or refused before a chip appears.</li>
 *   <li><b>{@link #cashOut}</b>: a seat ending, however it ends. Its stack moves from the escrow
 *       back to the player's available balance, once per session.</li>
 *   <li><b>{@link #requireEscrowMatches}</b>: after each, the escrow must hold exactly the money
 *       behind the table's chips -- stacks, waiting top-ups and pot. If not, the operation is
 *       refused and rolled back with an accounting alert, like any other chip that does not add
 *       up.</li>
 * </ul>
 *
 * <p>Every stay at a table is a {@link TableSession}, at free-chip tables too: what came in and
 * what went out, for the players' records and for reconciliation.
 *
 * <p>Between those moments the table's chips are the table's business: a bet, a pot, a payout
 * move nothing in the ledger, and the escrow does not change. The rake, which does leave the
 * table, is posted by the settlement.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class TableMoneyService implements WalletService.TableHoldings {

    private static final Logger log = LoggerFactory.getLogger(TableMoneyService.class);

    private final LedgerService ledger;
    private final TableSessionRepository sessions;
    private final UserRepository users;
    private final GameRepository games;
    private final PlatformSettingsService settings;
    private final ChipAccountingService accounting;
    private final WalletNotificationService notifications;

    public TableMoneyService(LedgerService ledger, TableSessionRepository sessions, UserRepository users,
                             GameRepository games, PlatformSettingsService settings, ChipAccountingService accounting,
                             WalletNotificationService notifications) {
        this.ledger = ledger;
        this.sessions = sessions;
        this.users = users;
        this.games = games;
        this.settings = settings;
        this.accounting = accounting;
        this.notifications = notifications;
    }

    /** The mode cash tables should be in, as the platform's real-money setting says. */
    @Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
    public TableMoneyMode desiredMode() {
        return settings.getBoolean(SettingKey.CASH_REAL_MONEY) ? TableMoneyMode.REAL : TableMoneyMode.PLAY;
    }

    /**
     * Refuses a seat or a buy-in to an account that may not play cash games now: inactive, or
     * restricted by an administrator. Never called during a hand.
     */
    @Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
    public void requireMayPlay(UUID userId) {
        User user = users.findById(userId).orElse(null);
        if (user == null) {
            return; // seats owned by test accounts that have no user row; real seats always have one
        }
        if (!user.isActive()) {
            throw new IllegalStateException("This account is not active");
        }
        if (user.isCashBlockedAt(Instant.now())) {
            // The administrator's reason is theirs (it is in the audit log), not shown to the player.
            throw new IllegalStateException("Your account cannot take seats at cash tables until "
                    + java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(
                            user.getCashBlockedUntil().atZone(java.time.ZoneOffset.UTC).withNano(0)) + " UTC");
        }
    }

    /** Starts the record of a stay at the table for this seat. */
    public TableSession openSession(Game table, Player seat) {
        String username = users.findById(seat.getUserId()).map(User::getUsername).orElse(seat.getName());
        TableSession session = new TableSession(table, seat, username);
        sessions.save(session);
        seat.setSessionId(session.getId());
        return session;
    }

    /**
     * Whether this very request -- the same kind, seat and client key -- has already brought its
     * chips to the seat. Asked first, so a request sent twice is answered as done rather than
     * checked again against a stack it has already changed.
     */
    @Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
    public boolean alreadyApplied(Game table, Player seat, LedgerTransactionKind kind, String clientKey) {
        if (!table.isRealMoney() || clientKey == null || clientKey.isBlank() || seat.getSessionId() == null) {
            return false;
        }
        return ledger.isPosted(kind.name().toLowerCase() + ":" + seat.getSessionId() + ":" + clientKey);
    }

    /**
     * Chips coming to a seat. At a real-money table their money moves from the player's wallet to
     * the table's escrow first, and the chips are not added if it cannot.
     *
     * @param clientKey the client's key for this request: the same key again is the same request,
     *                  already applied, and nothing moves a second time. Optional.
     * @return false if this request was already applied (do not add the chips again)
     * @throws com.truholdem.exception.InsufficientFundsException if the wallet does not cover it
     */
    public boolean bringIn(Game table, Player seat, int chips, LedgerTransactionKind kind, String clientKey) {
        if (chips <= 0) {
            throw new IllegalArgumentException("Bring at least one chip");
        }
        TableSession session = sessionOf(table, seat);
        if (table.isRealMoney()) {
            LedgerService.PlayerAccounts wallet = ledger.lockPlayer(seat.getUserId());
            String key = kind.name().toLowerCase() + ":" + session.getId() + ":"
                    + (clientKey != null && !clientKey.isBlank() ? clientKey : UUID.randomUUID().toString());
            LedgerService.Posted posted = ledger.post(ledger.posting(kind, key)
                    .move(wallet.available(), ledger.tableEscrow(table.getId()), Money.ofChips(chips))
                    .user(seat.getUserId())
                    .table(table.getId())
                    .hand(table.getHandNumber())
                    .gameType(table.getGameType().name())
                    .session(session.getId())
                    .memo(describe(kind) + " at " + table.getName()));
            if (posted.replay()) {
                return false;
            }
            notifications.balanceChanged(session.getUsername(), kind.name());
        }
        session.broughtIn(chips);
        return true;
    }

    /**
     * A seat ending with this stack: at a real-money table the money goes back to the player's
     * available balance (once per session, whatever asks for it again), and the session closes.
     */
    public void cashOut(Game table, Player seat, long chips, TableSession.EndReason reason) {
        if (chips < 0) {
            throw new IllegalArgumentException("A stack cannot be negative: " + chips);
        }
        if (seat.getSessionId() == null) {
            if (table.isRealMoney() && chips > 0) {
                // Every seat at a real-money table is given a session as it sits down; one without
                // would be money with no record behind it.
                throw accounting.reject(table, "cash-out by " + seat.getName(),
                        List.of("seat " + seat.getId() + " holds " + chips + " chips at a real-money table but has no session"));
            }
            return;
        }
        TableSession session = sessions.findById(seat.getSessionId()).orElse(null);
        if (session == null || session.getStatus() == TableSession.Status.CLOSED) {
            if (table.isRealMoney() && chips > 0) {
                throw accounting.reject(table, "cash-out by " + seat.getName(),
                        List.of("session " + seat.getSessionId() + " of seat " + seat.getId() + " is "
                                + (session == null ? "missing" : "already closed") + " with " + chips + " chips still on the seat"));
            }
            seat.setSessionId(null);
            return;
        }
        if (table.isRealMoney() && chips > 0) {
            LedgerService.PlayerAccounts wallet = ledger.lockPlayer(seat.getUserId());
            ledger.post(ledger.posting(LedgerTransactionKind.CASH_OUT, "cash-out:" + session.getId())
                    .move(ledger.tableEscrow(table.getId()), wallet.available(), Money.ofChips(chips))
                    .user(seat.getUserId())
                    .table(table.getId())
                    .hand(table.getHandNumber())
                    .gameType(table.getGameType().name())
                    .session(session.getId())
                    .memo("Cash-out from " + table.getName() + " (" + reason.name().toLowerCase().replace('_', ' ') + ")"));
            notifications.balanceChanged(session.getUsername(), "CASH_OUT");
        }
        session.close(chips, reason, table.getHandNumber());
        seat.setSessionId(null);
        log.info("Session {} of {} at table {} ended ({}): {} chips in, {} chips out", session.getId(),
                session.getUsername(), table.getId(), reason, session.getBoughtIn(), chips);
    }

    /**
     * Requires a real-money table's escrow to hold exactly the money behind its chips.
     *
     * @throws com.truholdem.exception.ChipAccountingException otherwise, after raising an alert
     */
    public void requireEscrowMatches(Game table, String operation) {
        if (!table.isRealMoney()) {
            return;
        }
        long escrow = ledger.sumOf(ledger.tableEscrow(table.getId()));
        long behind = Money.ofChips(ChipAccountingService.tableChips(table));
        if (escrow != behind) {
            throw accounting.reject(table, operation, List.of("the table's escrow holds " + Money.format(escrow)
                    + " birr but its chips are worth " + Money.format(behind) + " birr"));
        }
    }

    /** What a player has at real-money tables now, in santim: stacks and waiting top-ups. */
    @Override
    @Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
    public long atTables(UUID userId) {
        return Money.ofChips(games.sumRealChipsForUser(userId));
    }

    /** The session a seat belongs to; a seat from before sessions were kept gets one now. */
    private TableSession sessionOf(Game table, Player seat) {
        if (seat.getSessionId() != null) {
            TableSession session = sessions.findById(seat.getSessionId()).orElse(null);
            if (session != null && session.getStatus() == TableSession.Status.OPEN) {
                return session;
            }
        }
        return openSession(table, seat);
    }

    private static String describe(LedgerTransactionKind kind) {
        return switch (kind) {
            case BUY_IN -> "Buy-in";
            case REBUY -> "Refill";
            case TOP_UP -> "Top-up";
            default -> kind.name();
        };
    }

    /** For reconciliation and the admin pages: sessions still open. */
    @Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
    public List<TableSession> openSessions() {
        return new ArrayList<>(sessions.findByStatus(TableSession.Status.OPEN));
    }
}
