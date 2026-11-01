package com.truholdem.service;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;

import com.truholdem.model.Game;

/**
 * Seats a cash player who has bought in, surviving other players seating at the same moment.
 *
 * <p>Every seating writes the table row ({@link Game#markSeatingChanged()}), so of two that
 * reach the database at once, the second is refused by the table's optimistic lock instead
 * of both going through. Refused is not the same as wrong, though: two players taking
 * <em>different</em> seats should both end up seated. So a refused seating is simply run
 * again, against the table as it now stands -- where it either succeeds, or finds its seat
 * genuinely taken and says so.
 *
 * <p>Deliberately not transactional itself: each attempt is its own transaction in
 * {@link PokerGameService}, which is what lets a retry see the other player's committed seat.
 */
@Service
public class TableSeatingService {

    private static final Logger logger = LoggerFactory.getLogger(TableSeatingService.class);

    /** Attempts before a still-contended seating is reported as a conflict. */
    static final int ATTEMPTS = 6;

    private final PokerGameService pokerGameService;

    public TableSeatingService(PokerGameService pokerGameService) {
        this.pokerGameService = pokerGameService;
    }

    /** See {@link PokerGameService#takeSeat}; retried when another seating got in first. */
    public Game takeSeat(UUID tableId, String playerName, int buyIn, UUID userId, Integer seatPosition) {
        for (int attempt = 1; ; attempt++) {
            try {
                return pokerGameService.takeSeat(tableId, playerName, buyIn, userId, seatPosition);
            } catch (ObjectOptimisticLockingFailureException e) {
                if (attempt >= ATTEMPTS) {
                    throw e;
                }
                logger.debug("Seating {} at table {} raced another seating; trying again", playerName, tableId);
            }
        }
    }
}
