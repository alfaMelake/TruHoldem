package com.truholdem.model;

import com.fasterxml.jackson.annotation.JsonBackReference;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import org.springframework.data.domain.Persistable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "players")
public class Player implements Persistable<UUID> {

    @Id
    private UUID id;

    @Version
    @JsonIgnore
    private Long version;

    private String name;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "player_hand", joinColumns = @JoinColumn(name = "player_id"))
    @OrderColumn
    private List<Card> hand = new ArrayList<>();

    private int chips;
    private int betAmount;          
    private int totalBetInRound;    
    @JsonProperty("folded")
    private boolean isFolded;

    private boolean hasActed;

    @JsonProperty("isAllIn")
    private boolean isAllIn;

    /**
     * Seated, but not part of the hand currently being played.
     *
     * <p>Someone who sits down mid-hand watches the rest of it from their seat and is
     * dealt in from the next hand. The engine skips them via {@code folded}, but that
     * alone would present them as having folded a hand they were never dealt -- this
     * separates "chose to fold" from "waiting for the next hand".
     */
    @Column(name = "sitting_out", columnDefinition = "boolean not null default false")
    private boolean sittingOut;

    /**
     * Seated, but on the way out: they pressed Leave, or the table stopped hearing from
     * their browser, while a hand was in progress.
     *
     * <p>The seat cannot simply be deleted at that moment. {@code currentPlayerIndex} and
     * {@code dealerPosition} are positions in this list, so removing an element mid-hand
     * silently re-points them at somebody else. The seat is therefore folded out of the
     * live hand and marked here, and the list is compacted between hands, where shifting
     * indices cost nothing.
     *
     * <p>A player marked this way is not counted when deciding whether the table has
     * enough people to deal: they are gone, they just have not been swept up yet.
     */
    @Column(name = "leaving", columnDefinition = "boolean not null default false")
    private boolean leaving;

    private int seatPosition;

    /**
     * What this seat held when the current hand was dealt.
     *
     * <p>Tournaments rank players busted in the same hand by it: the one who started the
     * hand with more chips finishes higher.
     */
    @Column(name = "hand_start_chips", columnDefinition = "integer not null default 0")
    private int handStartChips;

    /**
     * How many turns in a row the table clock has had to act for this seat.
     *
     * <p>Reset by any action the player makes themselves. A tournament player who has
     * gone away keeps being dealt in -- tournament chips are never taken off the table --
     * so after repeated timeouts their clock is shortened rather than holding up every
     * hand for the full turn.
     */
    @Column(name = "consecutive_timeouts", columnDefinition = "integer not null default 0")
    private int consecutiveTimeouts;

    /**
     * Seconds of time bank left: extra time used automatically when the turn clock runs out.
     * A tournament gives each entry a bank; cash seats have none.
     */
    @Column(name = "time_bank_seconds", nullable = false, columnDefinition = "integer not null default 0")
    private int timeBankSeconds;

    /** When this seat started drawing on its time bank this turn; null when it is not. */
    @Column(name = "time_bank_started_at")
    private java.time.Instant timeBankStartedAt;

    /**
     * Sat down at a tournament table since its last hand (moved there, a late entry). Such a
     * seat is dealt in at once unless it is the next small blind or button seat.
     */
    @Column(name = "new_to_table", nullable = false, columnDefinition = "boolean not null default false")
    private boolean newToTable;

    public int getTimeBankSeconds() {
        return timeBankSeconds;
    }

    public void setTimeBankSeconds(int timeBankSeconds) {
        this.timeBankSeconds = Math.max(0, timeBankSeconds);
    }

    public java.time.Instant getTimeBankStartedAt() {
        return timeBankStartedAt;
    }

    public void setTimeBankStartedAt(java.time.Instant timeBankStartedAt) {
        this.timeBankStartedAt = timeBankStartedAt;
    }

    public boolean isUsingTimeBank() {
        return timeBankStartedAt != null;
    }

    /** Charges the bank for the time used since it started, and stops using it. */
    public void settleTimeBank(java.time.Instant now) {
        if (timeBankStartedAt == null) {
            return;
        }
        long used = Math.max(0, (java.time.Duration.between(timeBankStartedAt, now).toMillis() + 999) / 1000);
        timeBankSeconds = (int) Math.max(0, timeBankSeconds - used);
        timeBankStartedAt = null;
    }

    public boolean isNewToTable() {
        return newToTable;
    }

    public void setNewToTable(boolean newToTable) {
        this.newToTable = newToTable;
    }

    /**
     * Link to the authenticated user who owns this player.
     *
     * <p>Every seat belongs to a signed-in account -- that ownership is what decides
     * whose hole cards a given client is allowed to see.
     */
    @Column(name = "user_id")
    private UUID userId;

    /**
     * Sitting out by choice: the player pressed Sit Out and is not dealt in until they
     * come back. Unlike {@link #sittingOut}, which only lasts until the next deal, this
     * holds hand after hand. Takes effect from the next deal, so a hand already under way
     * is played out as normal.
     */
    @Column(name = "away", columnDefinition = "boolean not null default false")
    private boolean away;

    /**
     * The away-mode deadline: when a cash-table seat is given up if its player has not
     * come back. Set for both ways a seat goes away -- the player sat out, or their stack
     * ran out -- once they are no longer in a hand; cleared by "I'm back" (or a refill,
     * for an empty stack). Null for a seat that is playing, and always null at a
     * tournament table, where a bust is decided by the tournament.
     *
     * <p>The column keeps its original name, from when only a busted seat had one.
     */
    @Column(name = "refill_deadline")
    private Instant refillDeadline;

    /**
     * Which hole cards the player has chosen to show the table, during the hand or after
     * it: bit 0 the first card, bit 1 the second. Cleared with the hand.
     */
    @Column(name = "shown_cards", columnDefinition = "integer not null default 0")
    private int shownCards;

    /**
     * Chips the player has added to a stack that is in a hand being played. They are
     * not in play in that hand -- adding chips mid-hand would change what an all-in is
     * worth -- and join the stack when the hand ends.
     */
    @Column(name = "pending_top_up", columnDefinition = "integer not null default 0")
    private int pendingTopUp;

    /**
     * The cash-table session this seat belongs to ({@link TableSession}): every chip brought to
     * the seat and the stack taken away when it ends are recorded against it. Null at tournament
     * tables, and for seats from before sessions were kept.
     */
    @Column(name = "session_id")
    private UUID sessionId;

    public UUID getSessionId() {
        return sessionId;
    }

    public void setSessionId(UUID sessionId) {
        this.sessionId = sessionId;
    }

    /**
     * Dead money this seat has put into the hand being played: a missed small blind posted
     * dead, a tournament's big-blind ante. In the pot -- the main pot -- but no part of the
     * seat's bet, so it never sets a side-pot level and is never "uncalled". Kept so the pot
     * can always be accounted for seat by seat ({@code currentPot = Σ totalBetInRound +
     * Σ deadInHand}), and so a hand nobody is left in can give every chip back to its owner.
     */
    @Column(name = "dead_in_hand", nullable = false, columnDefinition = "integer not null default 0")
    private int deadInHand;

    /**
     * Chips given back to this seat in the hand being played because nobody still in it
     * could win them: an uncalled bet, or chips above what anybody left matched. They are
     * out of {@code totalBetInRound} once returned; kept here so the hand's settlement record
     * shows what the seat put in and what came back.
     */
    @Column(name = "refunded_in_hand", nullable = false, columnDefinition = "integer not null default 0")
    private int refundedInHand;

    /**
     * This seat's part in running the board once or twice: null until it answers, ONCE or
     * TWICE once it has, LEFT if it left while asked, and NO_ANSWER if the question closed
     * without its answer. Once set it never changes for the hand. Cleared with the hand; the
     * settlement record keeps it for good.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "run_it_choice", length = 16)
    private RunItChoice runItChoice;

    /** The owning account's picture, copied on when the seat is taken. */
    @Column(name = "avatar_url")
    private String avatarUrl;

    /**
     * The bet this seat last acted at in the current betting round -- the table's current bet
     * once its action was made -- or -1 when it has not acted in this round. Blinds and
     * straddles are not actions.
     *
     * <p>What decides whether the seat may raise again: only once the bet has gone up by at
     * least a full raise since it acted (TDA "re-opening the bet"). An all-in for less than a
     * full raise does not re-open the betting to a seat that has already acted, though several
     * such all-ins adding up to a full raise do.
     */
    @Column(name = "acted_bet_level", columnDefinition = "integer not null default -1")
    private int actedBetLevel = -1;

    /**
     * The id the client gave this seat's last accepted action. The same id arriving again is
     * the same action retried -- a double click, a resent request -- and is not applied twice.
     */
    @Column(name = "last_action_id", length = 64)
    private String lastActionId;

    /**
     * Cash tables: seated but not dealt in until the big blind reaches this seat -- a player
     * who has just sat down, rejoined, or come back owing blinds they missed. Waiting costs
     * nothing; {@link #postBlindNow} is the way to be dealt in sooner. So nobody can play
     * without paying for it by leaving before their big blind and sitting down again after.
     */
    @Column(name = "waiting_for_big_blind", columnDefinition = "boolean not null default false")
    private boolean waitingForBigBlind;

    /**
     * The waiting player has chosen to post now: dealt into the next hand wherever they sit,
     * posting a big blind (live) -- and a small blind (dead) if they missed one -- unless the
     * hand puts them in a blind anyway.
     */
    @Column(name = "post_blind_now", columnDefinition = "boolean not null default false")
    private boolean postBlindNow;

    /** Cash tables: the small blind passed this seat while it sat out. */
    @Column(name = "missed_small_blind", columnDefinition = "boolean not null default false")
    private boolean missedSmallBlind;

    /** Cash tables: the big blind passed this seat while it sat out. */
    @Column(name = "missed_big_blind", columnDefinition = "boolean not null default false")
    private boolean missedBigBlind;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "game_id")
    @JsonBackReference
    private Game game;

    public Player(String name, int startingChips) {
        this.id = UUID.randomUUID();
        this.name = name;
        this.chips = startingChips;
        this.isFolded = false;
        this.isAllIn = false;
        this.totalBetInRound = 0;
    }

    public Player() {
        
    }

    
    public int placeBet(int amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("Bet amount must be positive");
        }
        
        int actualBet = Math.min(amount, chips);
        betAmount += actualBet;
        totalBetInRound += actualBet;
        chips -= actualBet;
        
        if (chips == 0) {
            isAllIn = true;
        }
        
        return actualBet;
    }

    
    public int call(int currentBet) {
        int amountToCall = currentBet - betAmount;
        if (amountToCall <= 0) {
            return 0;
        }
        return placeBet(amountToCall);
    }

    public void addWinnings(int amount) {
        this.chips += amount;
    }

    public void fold() {
        isFolded = true;
    }

    public void addCardToHand(Card card) {
        hand.add(card);
    }

    public void clearHand() {
        this.hand.clear();
        this.shownCards = 0;
    }

    
    public void resetBetForNewRound() {
        this.betAmount = 0;
        this.hasActed = false;
        this.actedBetLevel = -1;
    }

    public int getActedBetLevel() {
        return actedBetLevel;
    }

    public void setActedBetLevel(int actedBetLevel) {
        this.actedBetLevel = actedBetLevel;
    }

    public String getLastActionId() {
        return lastActionId;
    }

    public boolean isWaitingForBigBlind() {
        return waitingForBigBlind;
    }

    public void setWaitingForBigBlind(boolean waitingForBigBlind) {
        this.waitingForBigBlind = waitingForBigBlind;
    }

    public boolean isPostBlindNow() {
        return postBlindNow;
    }

    public void setPostBlindNow(boolean postBlindNow) {
        this.postBlindNow = postBlindNow;
    }

    public boolean isMissedSmallBlind() {
        return missedSmallBlind;
    }

    public void setMissedSmallBlind(boolean missedSmallBlind) {
        this.missedSmallBlind = missedSmallBlind;
    }

    public boolean isMissedBigBlind() {
        return missedBigBlind;
    }

    public void setMissedBigBlind(boolean missedBigBlind) {
        this.missedBigBlind = missedBigBlind;
    }

    /** Clears every blind obligation: the seat has paid, or been dealt in as a blind. */
    public void clearBlindObligations() {
        this.waitingForBigBlind = false;
        this.postBlindNow = false;
        this.missedSmallBlind = false;
        this.missedBigBlind = false;
    }

    public void setLastActionId(String lastActionId) {
        this.lastActionId = lastActionId;
    }

    
    public boolean canAct() {
        return !isFolded && !isAllIn;
    }

    

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public Game getGame() {
        return game;
    }

    public void setGame(Game game) {
        this.game = game;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    @JsonProperty("folded")
    public boolean isFolded() {
        return isFolded;
    }

    public void setFolded(boolean folded) {
        isFolded = folded;
    }

    public int getBetAmount() {
        return betAmount;
    }

    public void setBetAmount(int betAmount) {
        this.betAmount = betAmount;
    }

    public List<Card> getHand() {
        return hand;
    }

    public void setHand(List<Card> hand) {
        this.hand = hand;
    }

    public int getChips() {
        return chips;
    }

    public void setChips(int chips) {
        this.chips = chips;
    }

    public boolean hasActed() {
        return hasActed;
    }

    public void setHasActed(boolean hasActed) {
        this.hasActed = hasActed;
    }

    @JsonProperty("sittingOut")
    public boolean isSittingOut() {
        return sittingOut;
    }

    public void setSittingOut(boolean sittingOut) {
        this.sittingOut = sittingOut;
    }

    @JsonProperty("leaving")
    public boolean isLeaving() {
        return leaving;
    }

    public void setLeaving(boolean leaving) {
        this.leaving = leaving;
    }

    @JsonProperty("isAllIn")
    public boolean isAllIn() {
        return isAllIn;
    }

    public void setAllIn(boolean allIn) {
        isAllIn = allIn;
    }

    public int getTotalBetInRound() {
        return totalBetInRound;
    }

    public void setTotalBetInRound(int totalBetInRound) {
        this.totalBetInRound = totalBetInRound;
    }

    public int getSeatPosition() {
        return seatPosition;
    }

    public void setSeatPosition(int seatPosition) {
        this.seatPosition = seatPosition;
    }

    public int getHandStartChips() {
        return handStartChips;
    }

    public void setHandStartChips(int handStartChips) {
        this.handStartChips = handStartChips;
    }

    public int getConsecutiveTimeouts() {
        return consecutiveTimeouts;
    }

    public void setConsecutiveTimeouts(int consecutiveTimeouts) {
        this.consecutiveTimeouts = consecutiveTimeouts;
    }

    public UUID getUserId() {
        return userId;
    }

    public void setUserId(UUID userId) {
        this.userId = userId;
    }

    public boolean isAway() {
        return away;
    }

    public void setAway(boolean away) {
        this.away = away;
    }

    public Instant getRefillDeadline() {
        return refillDeadline;
    }

    public void setRefillDeadline(Instant refillDeadline) {
        this.refillDeadline = refillDeadline;
    }

    public int getShownCards() {
        return shownCards;
    }

    public int getPendingTopUp() {
        return pendingTopUp;
    }

    public void setPendingTopUp(int pendingTopUp) {
        this.pendingTopUp = pendingTopUp;
    }

    public int getDeadInHand() {
        return deadInHand;
    }

    public void setDeadInHand(int deadInHand) {
        this.deadInHand = deadInHand;
    }

    public int getRefundedInHand() {
        return refundedInHand;
    }

    public void setRefundedInHand(int refundedInHand) {
        this.refundedInHand = refundedInHand;
    }

    public RunItChoice getRunItChoice() {
        return runItChoice;
    }

    public void setRunItChoice(RunItChoice runItChoice) {
        this.runItChoice = runItChoice;
    }

    /** Everything this seat has in the pot in the hand being played: its bets and its dead money. */
    @JsonIgnore
    public int getInPot() {
        return totalBetInRound + deadInHand;
    }

    /** Clears what the last hand left on the seat: its bets, dead money and refunds. */
    public void clearHandMoney() {
        this.betAmount = 0;
        this.totalBetInRound = 0;
        this.deadInHand = 0;
        this.refundedInHand = 0;
    }

    public void setShownCards(int shownCards) {
        this.shownCards = shownCards;
    }

    public String getAvatarUrl() {
        return avatarUrl;
    }

    public void setAvatarUrl(String avatarUrl) {
        this.avatarUrl = avatarUrl;
    }

    /**
     * Whether the next deal should include this seat: it has chips, and its player is
     * neither leaving nor sitting out by choice.
     */
    @JsonIgnore
    public boolean isDealable() {
        return chips > 0 && !leaving && !away;
    }

    /** Whether this seat belongs to the given user. An unclaimed seat belongs to nobody. */
    public boolean isOwnedBy(UUID checkUserId) {
        if (userId == null) {
            return false;
        }
        return userId.equals(checkUserId);
    }

    @Override
    public String toString() {
        return "Player{" +
                "name='" + name + '\'' +
                ", chips=" + chips +
                ", betAmount=" + betAmount +
                ", isFolded=" + isFolded +
                ", isAllIn=" + isAllIn +
                '}';
    }

    @Override
    @JsonIgnore
    public boolean isNew() {
        return version == null;
    }
}