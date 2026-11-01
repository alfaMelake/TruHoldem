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
     * Which hole cards the player has chosen to show the table once the hand is over:
     * bit 0 the first card, bit 1 the second. Cleared with the hand.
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

    /** The owning account's picture, copied on when the seat is taken. */
    @Column(name = "avatar_url")
    private String avatarUrl;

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