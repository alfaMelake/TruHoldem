package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.truholdem.exception.ChipAccountingException;
import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.TableStatus;

/**
 * The accounting check every chip-moving operation ends with: the table holds what it held,
 * plus what the operation declared, less the rake a settlement recorded -- or the operation is
 * refused and an alert raised.
 */
@DisplayName("Chip accounting")
class ChipAccountingServiceTest {

    private ChipAccountingService accounting;
    private Game table;
    private Player alice;
    private Player bob;

    @BeforeEach
    void setUp() {
        accounting = new ChipAccountingService();
        table = new Game();
        table.setId(UUID.randomUUID());
        table.setTableStatus(TableStatus.WAITING);
        alice = new Player("alice", 1000);
        bob = new Player("bob", 1000);
        table.getPlayers().add(alice);
        table.getPlayers().add(bob);
    }

    @Test
    @DisplayName("counts stacks, top-ups waiting and the pot")
    void countsEveryChip() {
        alice.setPendingTopUp(300);
        assertThat(ChipAccountingService.tableChips(table)).isEqualTo(2300);
    }

    @Test
    @DisplayName("accepts chips that come or go when the operation declares them")
    void declaredChange() {
        ChipAccountingService.Snapshot before = accounting.snapshot(table);
        bob.setChips(1500);

        accounting.verify(table, before, 500, "a top-up");

        assertThat(accounting.alertsRaised()).isZero();
    }

    @Test
    @DisplayName("refuses a chip that went missing, and raises an alert")
    void missingChip() {
        ChipAccountingService.Snapshot before = accounting.snapshot(table);
        bob.setChips(999);

        assertThatThrownBy(() -> accounting.verify(table, before, 0, "a call"))
                .isInstanceOf(ChipAccountingException.class)
                .hasMessageContaining("the table holds 1999 chips; it should hold 2000");
        assertThat(accounting.alertsRaised()).isEqualTo(1);
    }

    @Test
    @DisplayName("allows exactly the rake a settlement recorded, whichever operation ended the hand")
    void recordedRake() {
        ChipAccountingService.Snapshot before = accounting.snapshot(table);
        alice.setChips(970);
        table.addRakeTaken(30);

        accounting.verify(table, before, 0, "the last call of a hand");

        assertThat(accounting.alertsRaised()).isZero();
    }

    @Test
    @DisplayName("refuses chips gone beyond the rake recorded, or rake recorded that never left")
    void rakeMustMatch() {
        ChipAccountingService.Snapshot before = accounting.snapshot(table);
        alice.setChips(960);
        table.addRakeTaken(30);
        assertThatThrownBy(() -> accounting.verify(table, before, 0, "a settlement"))
                .isInstanceOf(ChipAccountingException.class)
                .hasMessageContaining("rake 30");

        ChipAccountingService.Snapshot after = accounting.snapshot(table);
        table.addRakeTaken(10);
        assertThatThrownBy(() -> accounting.verify(table, after, 0, "a settlement"))
                .isInstanceOf(ChipAccountingException.class);
        assertThatThrownBy(() -> table.addRakeTaken(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThat(accounting.alertsRaised()).isEqualTo(2);
    }

    @Test
    @DisplayName("refuses a pot left over between hands")
    void potBetweenHands() {
        table.setCurrentPot(40);

        assertThatThrownBy(() -> accounting.requireConsistent(table, "dealing hand 2"))
                .isInstanceOf(ChipAccountingException.class)
                .hasMessageContaining("40 chips are in the pot");
    }
}
