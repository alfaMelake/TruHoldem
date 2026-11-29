package com.truholdem.service;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.TableStatus;
import com.truholdem.repository.GameRepository;

/**
 * Brings hands that were being played when this version was deployed up to its accounting.
 *
 * <p>The pot is now accounted for seat by seat: {@code currentPot = Σ bets + Σ dead money},
 * dead money (a tournament's big-blind ante, a missed small blind posted dead) being recorded
 * against the seat that posted it ({@code players.dead_in_hand}, new in migration 26). A hand
 * dealt before that column existed has its dead money in the pot with no owner, and every
 * action at its table would be refused by the accounting check until it ended.
 *
 * <p>So, once at start-up, before the table clock acts: for each hand in progress whose pot
 * holds more than its seats' bets and no dead money is recorded, the difference is recorded
 * against the seat that posted it -- the big blind, who pays the ante and is the seat dead
 * money is posted beside. It is logged, table by table. A pot holding <i>less</i> than the bets
 * cannot be explained this way and is not touched: it raises an accounting alert instead.
 */
@Service
public class HandMoneyUpgradeService {

    private static final Logger logger = LoggerFactory.getLogger(HandMoneyUpgradeService.class);

    private final GameRepository gameRepository;
    private final ChipAccountingService accounting;
    private final AtomicBoolean done = new AtomicBoolean();

    public HandMoneyUpgradeService(GameRepository gameRepository, ChipAccountingService accounting) {
        this.gameRepository = gameRepository;
        this.accounting = accounting;
    }

    @EventListener(ContextRefreshedEvent.class)
    @Order(Ordered.HIGHEST_PRECEDENCE)
    @Transactional
    public void upgradeHandsInProgress() {
        if (!done.compareAndSet(false, true)) {
            return;
        }
        for (Game game : gameRepository.findByTableStatusInOrderByCreatedAtDesc(List.of(TableStatus.RUNNING))) {
            try {
                upgrade(game);
            } catch (RuntimeException e) {
                logger.warn("Could not bring table {} up to the pot accounting: {}", game.getId(), e.getMessage());
            }
        }
    }

    /** Records unowned dead money against its poster, when that is what the difference is. */
    boolean upgrade(Game game) {
        if (!game.isHandInProgress()) {
            return false;
        }
        int bets = game.getPlayers().stream().mapToInt(Player::getTotalBetInRound).sum();
        int dead = game.getPlayers().stream().mapToInt(Player::getDeadInHand).sum();
        int unowned = game.getCurrentPot() - bets - dead;
        if (unowned == 0) {
            return false;
        }
        Player poster = game.getPlayers().stream()
                .filter(p -> p.getSeatPosition() == game.getLastBigBlindSeat())
                .findFirst()
                .orElse(null);
        if (unowned < 0 || dead != 0 || poster == null) {
            accounting.reject(game, "upgrading a hand in progress", List.of("the pot holds " + game.getCurrentPot()
                    + " but the seats put in " + (bets + dead) + "; it cannot be explained as dead money"));
            return false;
        }
        poster.setDeadInHand(unowned);
        gameRepository.save(game);
        logger.warn("Table {} hand {}: {} chips of dead money in the pot recorded against {} (the big blind)",
                game.getId(), game.getHandNumber(), unowned, poster.getName());
        return true;
    }
}
