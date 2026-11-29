package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.truholdem.model.Game;
import com.truholdem.model.GamePhase;
import com.truholdem.model.Player;
import com.truholdem.model.Pots;
import com.truholdem.model.TableStatus;
import com.truholdem.repository.GameRepository;

/**
 * Hands being played when this version is deployed had their dead money in the pot with no
 * seat against it. At start-up it is recorded against the big blind who posted it; anything
 * that cannot be explained that way is left alone and reported.
 */
@DisplayName("Bringing hands in progress up to the pot accounting")
class HandMoneyUpgradeServiceTest {

    private GameRepository games;
    private ChipAccountingService accounting;
    private HandMoneyUpgradeService upgrade;

    @BeforeEach
    void setUp() {
        games = mock(GameRepository.class);
        accounting = new ChipAccountingService();
        upgrade = new HandMoneyUpgradeService(games, accounting);
    }

    /** A hand on the flop at a three-seat tournament table: 20 each in, and the pot given. */
    private static Game handInProgress(int pot) {
        Game game = new Game();
        game.setId(UUID.randomUUID());
        game.setTableStatus(TableStatus.RUNNING);
        game.setPhase(GamePhase.FLOP);
        game.setHandNumber(4);
        for (int seat = 0; seat < 3; seat++) {
            Player p = new Player("P" + seat, 980);
            p.setSeatPosition(seat);
            p.setTotalBetInRound(20);
            game.getPlayers().add(p);
        }
        game.setLastBigBlindSeat(2);
        game.setCurrentPot(pot);
        return game;
    }

    @Test
    @DisplayName("records a big blind ante in the pot against the big blind, so the hand plays on")
    void recordsTheAnte() {
        Game game = handInProgress(60 + 20);
        assertThat(Pots.accountingProblems(game)).isNotEmpty();

        assertThat(upgrade.upgrade(game)).isTrue();

        assertThat(game.getPlayers().get(2).getDeadInHand()).isEqualTo(20);
        assertThat(game.getPlayers().get(0).getDeadInHand()).isZero();
        assertThat(Pots.accountingProblems(game)).isEmpty();
        assertThat(game.getCurrentPot()).isEqualTo(80);
        verify(games).save(game);
        assertThat(accounting.alertsRaised()).isZero();
    }

    @Test
    @DisplayName("leaves a hand that already adds up alone")
    void nothingToDo() {
        Game game = handInProgress(60);

        assertThat(upgrade.upgrade(game)).isFalse();

        verify(games, never()).save(any(Game.class));
        assertThat(accounting.alertsRaised()).isZero();
    }

    @Test
    @DisplayName("reports a pot holding less than the bets, and changes nothing")
    void potShort() {
        Game game = handInProgress(50);

        assertThat(upgrade.upgrade(game)).isFalse();

        assertThat(game.getPlayers()).allSatisfy(p -> assertThat(p.getDeadInHand()).isZero());
        assertThat(game.getCurrentPot()).isEqualTo(50);
        verify(games, never()).save(any(Game.class));
        assertThat(accounting.alertsRaised()).isEqualTo(1);
    }

    @Test
    @DisplayName("reports a difference when dead money is already recorded, and changes nothing")
    void alreadyRecorded() {
        Game game = handInProgress(90);
        game.getPlayers().get(1).setDeadInHand(10);

        assertThat(upgrade.upgrade(game)).isFalse();

        assertThat(game.getPlayers().get(2).getDeadInHand()).isZero();
        assertThat(game.getPlayers().get(1).getDeadInHand()).isEqualTo(10);
        verify(games, never()).save(any(Game.class));
        assertThat(accounting.alertsRaised()).isEqualTo(1);
    }

    @Test
    @DisplayName("ignores a table between hands")
    void betweenHands() {
        Game game = handInProgress(80);
        game.setFinished(true);

        assertThat(upgrade.upgrade(game)).isFalse();

        verify(games, never()).save(any(Game.class));
    }

    @Test
    @DisplayName("runs once, over every running table, and one table's problem does not stop the rest")
    void runsOnce() {
        Game ante = handInProgress(80);
        Game broken = handInProgress(80);
        broken.getPlayers().clear();
        when(games.findByTableStatusInOrderByCreatedAtDesc(anyCollection())).thenReturn(List.of(broken, ante));

        upgrade.upgradeHandsInProgress();
        upgrade.upgradeHandsInProgress();

        verify(games, times(1)).findByTableStatusInOrderByCreatedAtDesc(anyCollection());
        assertThat(ante.getPlayers().get(2).getDeadInHand()).isEqualTo(20);
    }
}
