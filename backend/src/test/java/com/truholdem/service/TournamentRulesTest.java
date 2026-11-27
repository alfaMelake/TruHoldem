package com.truholdem.service;

import com.truholdem.domain.event.TournamentEvent;
import com.truholdem.domain.event.TournamentNotice;
import com.truholdem.domain.event.TournamentTablesRebalanced;
import com.truholdem.domain.event.TournamentUserNotice;
import com.truholdem.model.BlindLevel;
import com.truholdem.model.BlindStructure;
import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.RegistrationStatus;
import com.truholdem.model.TableStatus;
import com.truholdem.model.Tournament;
import com.truholdem.model.TournamentRegistration;
import com.truholdem.model.TournamentStatus;
import com.truholdem.model.TournamentTable;
import com.truholdem.model.TournamentType;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The tournament rules, checked against answers worked out from the rules themselves:
 * finishing places with late registration, rebuys and re-entries; prizes that add up to the
 * pool; the dead button and heads-up; the final table; the clock; time banks.
 */
@DisplayName("Tournament rules")
class TournamentRulesTest {

    private final UUID organiser = UUID.randomUUID();

    private Tournament create(TournamentHarness h, Tournament.TournamentBuilder builder) {
        return h.save(builder.createdBy(organiser, "organiser").build());
    }

    private static Player seatOf(Game game, UUID userId) {
        return game.getPlayers().stream().filter(p -> userId.equals(p.getUserId())).findFirst().orElseThrow();
    }

    /**
     * Ends the hand at a table with the given players busted and their chips going to
     * {@code winner}, as the engine would leave it -- at the given end time.
     */
    private static void bust(Game game, List<UUID> busted, UUID winner, Instant endedAt) {
        Player w = seatOf(game, winner);
        w.setChips(w.getChips() + game.getCurrentPot());
        for (UUID id : busted) {
            Player p = seatOf(game, id);
            p.setHandStartChips(p.getChips());
            w.setChips(w.getChips() + p.getChips());
            p.setChips(0);
        }
        game.setCurrentPot(0);
        game.getPlayers().forEach(p -> p.setBetAmount(0));
        game.setFinished(true);
        game.setTableStatus(TableStatus.WAITING);
        game.setHandEndedAt(endedAt);
        game.getWinnerIds().clear();
        game.getWinnerIds().add(w.getId());
    }

    /** Every place from 1 to the entry count is covered exactly once (a tie of k at p covers p..p+k-1). */
    private static void assertPlacesComplete(Tournament t) {
        TreeMap<Integer, Integer> counts = new TreeMap<>();
        t.getRegistrations().forEach(r -> {
            assertThat(r.getFinishPosition()).as("%s has a place", r.getPlayerName()).isNotNull();
            counts.merge(r.getFinishPosition(), 1, Integer::sum);
        });
        Map<Integer, Integer> covered = new HashMap<>();
        counts.forEach((place, count) -> {
            for (int p = place; p < place + count; p++) {
                covered.merge(p, 1, Integer::sum);
            }
        });
        int entries = t.getEntryCount();
        for (int p = 1; p <= entries; p++) {
            assertThat(covered.get(p)).as("place %d covered once in %s", p, counts).isEqualTo(1);
        }
        assertThat(covered.keySet()).allMatch(p -> p >= 1 && p <= entries);
    }

    private static long prizesPaid(Tournament t) {
        return t.getRegistrations().stream().mapToLong(r -> (long) r.getPrizeWon() + r.getPrizeWithheld()).sum();
    }

    // =================================================================== places ==

    @Nested
    @DisplayName("Finishing places and prizes")
    class Places {

        @RepeatedTest(5)
        @DisplayName("late entrants after busts: every place given once, prizes add up to the pool exactly")
        void lateRegistrationWithBusts() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("Late busts").type(TournamentType.FREEZEOUT)
                    .players(2, 40).seatsPerTable(6).startingChips(1000).buyIn(100).lateRegistration(3));
            List<UUID> ids = h.register(t, 10);
            h.service.startTournament(t.getId(), organiser);
            h.direct(t);

            // Two busts at the first table while late registration is open.
            TournamentTable first = t.getActiveTables().get(0);
            Game game = h.gameOf(first);
            List<UUID> atFirst = new ArrayList<>(first.getPlayerIds());
            bust(game, atFirst.subList(0, 2), atFirst.get(2), Instant.now());
            h.direct(t);
            assertThat(t.getRegistrations()).filteredOn(r -> r.getStatus() == RegistrationStatus.ELIMINATED)
                    .hasSize(2).allMatch(r -> r.getFinishPosition() == null);

            // Three late entries: the field grows to 13.
            h.register(t, 3);
            h.direct(t);
            assertThat(t.getEntryCount()).isEqualTo(13);

            // Close registration and play to a winner.
            h.expireLevel(t);
            h.direct(t);
            h.expireLevel(t);
            h.direct(t);
            h.expireLevel(t);
            h.direct(t);
            assertThat(t.isFieldFinalized()).isTrue();
            assertThat(t.getFinalEntries()).isEqualTo(13);
            h.playToTheEnd(t, 400);

            assertThat(t.getStatus()).isEqualTo(TournamentStatus.COMPLETED);
            assertPlacesComplete(t);
            assertThat(prizesPaid(t)).isEqualTo(1300);
            assertThat(t.getPrizePool()).isEqualTo(1300);
            assertThat(ids).isNotEmpty();
        }

        @Test
        @DisplayName("the audit's case: a paid place reached during late registration is never paid twice")
        void noOverpayment() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("Overpay").type(TournamentType.FREEZEOUT)
                    .players(2, 40).seatsPerTable(9).startingChips(1000).buyIn(100).lateRegistration(5));
            List<UUID> ids = h.register(t, 9);
            h.service.startTournament(t.getId(), organiser);
            h.direct(t);

            // Six out (3 left) while late registration is open: at 9 entrants, 3 places are paid.
            Instant at = Instant.now().minusSeconds(60);
            for (int i = 0; i < 6; i++) {
                TournamentTable table = t.getActiveTables().get(0);
                List<UUID> seated = new ArrayList<>(table.getPlayerIds());
                bust(h.gameOf(table), List.of(seated.get(0)), seated.get(1), at.plusSeconds(i));
                h.direct(t);
            }
            assertThat(t.getPlayersRemaining()).isEqualTo(3);
            assertThat(t.getRegistrations()).filteredOn(TournamentRegistration::isOut)
                    .allMatch(r -> r.getFinishPosition() == null && r.getPrizeWon() == 0);

            // Two late entries: 11 entrants, five paid places, pool 1,100.
            h.register(t, 2);
            h.direct(t);
            for (int i = 0; i < 6; i++) {
                h.expireLevel(t);
                h.direct(t);
            }
            assertThat(t.isFieldFinalized()).isTrue();
            assertThat(t.getPaidPositions()).isEqualTo(5);
            h.playToTheEnd(t, 400);

            assertThat(t.getStatus()).isEqualTo(TournamentStatus.COMPLETED);
            assertPlacesComplete(t);
            assertThat(prizesPaid(t)).as("never more than the pool").isEqualTo(1100);
            assertThat(ids).hasSize(9);
        }

        @Test
        @DisplayName("busts at two tables in one round are placed by when each hand ended, not by table order")
        void differentTablesByTime() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("Two tables").type(TournamentType.FREEZEOUT)
                    .players(2, 40).seatsPerTable(6).startingChips(1000).buyIn(100));
            h.register(t, 12);
            h.service.startTournament(t.getId(), organiser);
            h.direct(t);

            List<TournamentTable> tables = t.getActiveTables();
            TournamentTable a = tables.get(0);
            TournamentTable b = tables.get(1);
            UUID outAtA = a.getPlayerIds().get(0);
            UUID outAtB = b.getPlayerIds().get(0);
            Instant now = Instant.now();
            // Table A is processed first, but its hand ended later.
            bust(h.gameOf(a), List.of(outAtA), a.getPlayerIds().get(1), now);
            bust(h.gameOf(b), List.of(outAtB), b.getPlayerIds().get(1), now.minusSeconds(5));
            h.direct(t);

            assertThat(t.findRegistration(outAtB).orElseThrow().getFinishPosition()).isEqualTo(12);
            assertThat(t.findRegistration(outAtA).orElseThrow().getFinishPosition()).isEqualTo(11);
        }

        @Test
        @DisplayName("players out during the rebuy period are placed once it ends; the pool includes the rebuys")
        void rebuyPeriod() {
            TournamentHarness h = new TournamentHarness(0);
            Tournament t = create(h, Tournament.builder("Rebuys").type(TournamentType.REBUY)
                    .players(2, 40).seatsPerTable(9).startingChips(1000).buyIn(100).rebuy(100, 2, 3).addOn(0));
            List<UUID> ids = h.register(t, 4);
            h.service.startTournament(t.getId(), organiser);
            h.direct(t);

            Game game = h.gameOf(t.getActiveTables().get(0));
            UUID loser = ids.get(0);
            UUID winner = t.getActiveTables().get(0).getPlayerIds().stream().filter(id -> !id.equals(loser))
                    .findFirst().orElseThrow();
            bust(game, List.of(loser), winner, Instant.now());
            h.direct(t);
            assertThat(t.findRegistration(loser).orElseThrow().getStatus()).isEqualTo(RegistrationStatus.AWAITING_REBUY);

            // A rebuy before the period ends.
            h.service.processRebuy(t.getId(), loser);
            h.direct(t);
            assertThat(t.findRegistration(loser).orElseThrow().getStatus()).isEqualTo(RegistrationStatus.PLAYING);
            assertThat(t.getPrizePool()).isEqualTo(500);
            assertThat(t.isFieldFinalized()).isFalse();

            for (int i = 0; i < 3; i++) {
                h.expireLevel(t);
                h.direct(t);
                h.playHandsFolding(t);
            }
            assertThat(t.isRebuyPeriodOpen()).isFalse();
            assertThat(t.isFieldFinalized()).isTrue();
            h.playToTheEnd(t, 400);
            assertPlacesComplete(t);
            assertThat(prizesPaid(t)).isEqualTo(500);
        }

        @Test
        @DisplayName("each re-entry is its own entry with its own place; the pool counts every entry")
        void reentries() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("Re-entry").type(TournamentType.REENTRY)
                    .players(2, 40).seatsPerTable(9).startingChips(1000).buyIn(100).lateRegistration(3).reentries(2));
            List<UUID> ids = h.register(t, 5);
            h.service.startTournament(t.getId(), organiser);
            h.direct(t);

            TournamentTable table = t.getActiveTables().get(0);
            UUID loser = ids.get(0);
            UUID winner = table.getPlayerIds().stream().filter(id -> !id.equals(loser)).findFirst().orElseThrow();
            bust(h.gameOf(table), List.of(loser), winner, Instant.now());
            h.direct(t);
            h.service.reenter(t.getId(), loser, "p0");
            h.direct(t);
            assertThat(t.entriesOf(loser)).hasSize(2);
            assertThat(t.findTableOf(loser)).isPresent();

            for (int i = 0; i < 4; i++) {
                h.expireLevel(t);
                h.direct(t);
                h.playHandsFolding(t);
            }
            h.playToTheEnd(t, 400);
            assertThat(t.getEntryCount()).isEqualTo(6);
            assertPlacesComplete(t);
            assertThat(prizesPaid(t)).isEqualTo(600);
            List<Integer> loserPlaces = t.entriesOf(loser).stream().map(TournamentRegistration::getFinishPosition).toList();
            assertThat(loserPlaces.get(0)).isEqualTo(6);
            assertThat(loserPlaces.get(1)).isNotEqualTo(6);
        }

        @Test
        @DisplayName("a finished tournament is never settled again: more rounds change nothing")
        void idempotent() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("Once").type(TournamentType.FREEZEOUT)
                    .players(2, 40).seatsPerTable(6).startingChips(1000).buyIn(100));
            h.register(t, 7);
            h.service.startTournament(t.getId(), organiser);
            h.playToTheEnd(t, 400);
            Map<String, Integer> before = new HashMap<>();
            t.getRegistrations().forEach(r -> before.put(r.getPlayerName(), r.getFinishPosition() * 100000 + r.getPrizeWon()));
            for (int i = 0; i < 5; i++) {
                h.direct(t);
            }
            t.getRegistrations().forEach(r -> assertThat(r.getFinishPosition() * 100000 + r.getPrizeWon())
                    .isEqualTo(before.get(r.getPlayerName())));
            assertThat(prizesPaid(t)).isEqualTo(700);
        }
    }

    // ============================================================ final table ==

    @Nested
    @DisplayName("The final table")
    class FinalTable {

        @Test
        @DisplayName("when the field fits one table, every remaining player draws a seat at a new final table")
        void redraw() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("Final").type(TournamentType.FREEZEOUT)
                    .players(2, 40).seatsPerTable(6).startingChips(1000).buyIn(100));
            h.register(t, 8);
            h.service.startTournament(t.getId(), organiser);
            h.direct(t);
            assertThat(t.getActiveTables()).hasSize(2);
            List<TournamentTable> before = t.getActiveTables();

            // Two out: six left, who fit at one table.
            TournamentTable a = before.get(0);
            List<UUID> atA = new ArrayList<>(a.getPlayerIds());
            bust(h.gameOf(a), atA.subList(0, 2), atA.get(2), Instant.now());
            TournamentTable b = before.get(1);
            bust(h.gameOf(b), List.of(), b.getPlayerIds().get(0), Instant.now());
            h.direct(t);

            assertThat(t.getActiveTables()).hasSize(1);
            TournamentTable finalTable = t.getActiveTables().get(0);
            assertThat(finalTable.isFinalTable()).isTrue();
            assertThat(before).noneMatch(TournamentTable::isActive);
            assertThat(finalTable.getPlayerIds()).hasSize(6);
            Game game = h.gameOf(finalTable);
            assertThat(game.getPlayers()).hasSize(6);
            assertThat(game.getMaxSeats()).isEqualTo(6);
            assertThat(t.getStatus()).isEqualTo(TournamentStatus.FINAL_TABLE);
            assertThat(h.eventsOf(TournamentTablesRebalanced.class)).anyMatch(TournamentTablesRebalanced::isFinalTableFormed);
            assertThat(h.chipsOnTables(t)).isEqualTo(8000);

            // The final table is an event of its own, numbered after the rebalance that formed it.
            List<TournamentEvent> numbered = h.events.stream().filter(e -> !(e instanceof TournamentUserNotice)).toList();
            TournamentTablesRebalanced formed = h.eventsOf(TournamentTablesRebalanced.class).stream()
                    .filter(TournamentTablesRebalanced::isFinalTableFormed).findFirst().orElseThrow();
            TournamentNotice reached = h.eventsOf(TournamentNotice.class).stream()
                    .filter(n -> n.getType().equals("FINAL_TABLE_REACHED")).findFirst().orElseThrow();
            assertThat(reached.getSequence()).isGreaterThan(formed.getSequence());
            assertThat(reached.getData()).containsEntry("players", 6);
        }

        @Test
        @DisplayName("every event a tournament publishes has its own number, each higher than the last")
        void numbered() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("Numbers").type(TournamentType.FREEZEOUT)
                    .players(2, 40).seatsPerTable(6).startingChips(1000).buyIn(100));
            h.register(t, 8);
            h.service.startTournament(t.getId(), organiser);
            h.direct(t);
            TournamentTable a = t.getActiveTables().get(0);
            List<UUID> atA = new ArrayList<>(a.getPlayerIds());
            bust(h.gameOf(a), atA.subList(0, 2), atA.get(2), Instant.now());
            h.direct(t);

            List<Long> sequences = h.events.stream().filter(e -> !(e instanceof TournamentUserNotice))
                    .map(TournamentEvent::getSequence).toList();
            assertThat(sequences).isNotEmpty().allMatch(n -> n > 0);
            for (int i = 1; i < sequences.size(); i++) {
                assertThat(sequences.get(i)).as("event %d", i).isGreaterThan(sequences.get(i - 1));
            }
            assertThat(t.getEventSequence()).isEqualTo(sequences.get(sequences.size() - 1));
        }
    }

    // ========================================================= button & blinds ==

    @Nested
    @DisplayName("Button, blinds and antes at a tournament table")
    class ButtonAndBlinds {

        private final TournamentHarness h = new TournamentHarness();
        private final Map<String, UUID> users = new HashMap<>();

        /** A table with players named A, B, C... at seats 0, 1, 2... with 1000 each. */
        private Game table(int maxSeats, int sb, int bb, int ante, String... names) {
            Game g = h.poker.createTournamentTable(UUID.randomUUID(), "T", maxSeats, sb, bb, ante);
            for (int i = 0; i < names.length; i++) {
                UUID user = users.computeIfAbsent(names[i], n -> UUID.randomUUID());
                h.poker.seatTournamentPlayer(g.getId(), user, names[i], 1000, i, 30);
            }
            return h.games.get(g.getId());
        }

        private Game deal(Game g) {
            return h.poker.startTournamentHand(g.getId(), g.getSmallBlind(), g.getBigBlind(), g.getAnte());
        }

        private Game foldAround(Game g) {
            while (!g.isFinished() && g.getCurrentPlayer() != null) {
                Player p = g.getCurrentPlayer();
                boolean free = g.getCurrentBet() - p.getBetAmount() <= 0;
                h.poker.playerAct(g.getId(), p.getId(), free ? PlayerAction.CHECK : PlayerAction.FOLD, 0);
            }
            return g;
        }

        private Player named(Game g, String name) {
            return g.getPlayers().stream().filter(p -> p.getName().equals(name)).findFirst().orElseThrow();
        }

        private void out(Game g, String name) {
            h.poker.unseatTournamentPlayer(g.getId(), users.get(name));
        }

        @Test
        @DisplayName("heads-up after the button busts: nobody posts the big blind twice running")
        void headsUpAfterTheButtonBusts() {
            Game g = deal(table(9, 10, 20, 0, "A", "B", "C"));
            // First hand (lowest seat draws the button in tests): A button, B small, C big.
            assertThat(named(g, "C").getBetAmount()).isEqualTo(20);
            foldAround(g);
            out(g, "A");
            g = deal(g);
            assertThat(named(g, "C").getBetAmount()).as("C does not post the big blind again").isEqualTo(10);
            assertThat(named(g, "B").getBetAmount()).isEqualTo(20);
            assertThat(g.getCurrentPlayer().getName()).as("the button acts first heads-up").isEqualTo("C");
            foldAround(g);
            g = deal(g);
            assertThat(named(g, "C").getBetAmount()).isEqualTo(20);
            assertThat(named(g, "B").getBetAmount()).isEqualTo(10);
        }

        @Test
        @DisplayName("when the player due the button has gone, the button is dead on the empty seat")
        void deadButton() {
            Game g = deal(table(9, 10, 20, 0, "A", "B", "C", "D"));
            foldAround(g); // A button, B small (seat 1), C big (seat 2)
            out(g, "B");
            g = deal(g);
            assertThat(g.isDeadButton()).isTrue();
            assertThat(g.getButtonSeatPosition()).isEqualTo(1);
            assertThat(named(g, "C").getBetAmount()).as("last big blind posts the small blind").isEqualTo(10);
            assertThat(named(g, "D").getBetAmount()).as("the big blind moves on one seat").isEqualTo(20);
            assertThat(named(g, "A").getBetAmount()).isZero();
            assertThat(g.getCurrentPlayer().getName()).isEqualTo("A");
        }

        @Test
        @DisplayName("when last hand's big blind has gone, no small blind is posted (dead small blind)")
        void deadSmallBlind() {
            Game g = deal(table(9, 10, 20, 0, "A", "B", "C", "D"));
            foldAround(g); // A button, B small, C big
            out(g, "C");
            g = deal(g);
            assertThat(named(g, "D").getBetAmount()).isEqualTo(20);
            assertThat(g.getCurrentPot()).as("only the big blind").isEqualTo(20);
            assertThat(g.getButtonSeatPosition()).isEqualTo(1);
            assertThat(g.isDeadButton()).isFalse();
        }

        @Test
        @DisplayName("a newcomer seated in the small blind's seat sits out until the button has passed")
        void newcomerInTheSmallBlindSeat() {
            Game g = deal(table(4, 10, 20, 0, "A", "B", "C", "D"));
            foldAround(g); // A button, B small, C big (seat 2)
            out(g, "C");
            UUID newcomer = UUID.randomUUID();
            h.poker.seatTournamentPlayer(g.getId(), newcomer, "N", 1000, 2, 30);
            g = deal(g);
            Player n = seatOf(g, newcomer);
            assertThat(n.isSittingOut()).as("not dealt in on the small blind").isTrue();
            assertThat(n.getBetAmount()).isZero();
            assertThat(named(g, "D").getBetAmount()).isEqualTo(20);
            foldAround(g);
            g = deal(g);
            assertThat(seatOf(g, newcomer).isSittingOut()).as("on the button the next hand: still out").isTrue();
            assertThat(g.isDeadButton()).isTrue();
            foldAround(g);
            g = deal(g);
            assertThat(seatOf(g, newcomer).getHand()).as("dealt in once the button has passed").hasSize(2);
        }

        @Test
        @DisplayName("the big blind pays a big-blind ante equal to the big blind, after the blind")
        void bigBlindAnte() {
            Game g = deal(table(9, 150, 300, 300, "A", "B", "C", "D", "E", "F"));
            assertThat(g.getCurrentPot()).isEqualTo(150 + 300 + 300);
            assertThat(named(g, "C").getChips()).isEqualTo(1000 - 300 - 300);
            assertThat(g.getCurrentBet()).isEqualTo(300);
            assertThat(BlindStructure.standard().getLevelAt(8).getAnte()).isEqualTo(300);
        }

        @Test
        @DisplayName("a short big blind covers the blind before the ante; nothing is created or lost")
        void shortBigBlind() {
            Game g = h.poker.createTournamentTable(UUID.randomUUID(), "T", 9, 150, 300, 300);
            h.poker.seatTournamentPlayer(g.getId(), UUID.randomUUID(), "A", 5000, 0, 0);
            h.poker.seatTournamentPlayer(g.getId(), UUID.randomUUID(), "B", 5000, 1, 0);
            h.poker.seatTournamentPlayer(g.getId(), UUID.randomUUID(), "C", 400, 2, 0);
            g = deal(h.games.get(g.getId()));
            Player c = named(g, "C");
            assertThat(c.getBetAmount()).isEqualTo(300);
            assertThat(c.getChips()).isZero();
            assertThat(c.isAllIn()).isTrue();
            assertThat(g.getCurrentPot()).isEqualTo(150 + 300 + 100);
            long total = g.getPlayers().stream().mapToLong(Player::getChips).sum() + g.getCurrentPot();
            assertThat(total).isEqualTo(10400);
        }

        @Test
        @DisplayName("a tournament table seats nine at most")
        void nineSeats() {
            Game g = h.poker.createTournamentTable(UUID.randomUUID(), "T", 10, 10, 20, 0);
            assertThat(g.getMaxSeats()).isEqualTo(9);
            for (int i = 0; i < 9; i++) {
                h.poker.seatTournamentPlayer(g.getId(), UUID.randomUUID(), "P" + i, 1000, i, 0);
            }
            assertThatThrownBy(() -> h.poker.seatTournamentPlayer(g.getId(), UUID.randomUUID(), "X", 1000, -1, 0))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("full");
            assertThat(Tournament.builder("x").seatsPerTable(12).build().getSeatsPerTable()).isEqualTo(9);
        }

        @Test
        @DisplayName("a Sit & Go seats six at most, and its table takes no seventh player")
        void sitAndGoSixSeats() {
            Tournament sng = Tournament.builder("SNG").type(TournamentType.SIT_AND_GO).seatsPerTable(9).build();
            assertThat(sng.getSeatsPerTable()).isEqualTo(6);
            assertThat(sng.getMaxPlayers()).isEqualTo(6);
            assertThat(Tournament.maxSeatsFor(TournamentType.SIT_AND_GO)).isEqualTo(6);
            assertThat(Tournament.maxSeatsFor(TournamentType.FREEZEOUT)).isEqualTo(9);
            assertThatThrownBy(() -> Tournament.builder("Big SNG").type(TournamentType.SIT_AND_GO).players(2, 9).build())
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("6");

            Game g = h.poker.createTournamentTable(UUID.randomUUID(), "SNG", 6, 10, 20, 0);
            for (int i = 0; i < 6; i++) {
                h.poker.seatTournamentPlayer(g.getId(), UUID.randomUUID(), "P" + i, 1000, i, 0);
            }
            assertThatThrownBy(() -> h.poker.seatTournamentPlayer(g.getId(), UUID.randomUUID(), "X", 1000, -1, 0))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("full");
        }

        @Test
        @DisplayName("a seat whose time runs out draws on its time bank, and pays for what it used")
        void timeBank() {
            Game g = deal(table(9, 10, 20, 0, "A", "B", "C"));
            Player current = g.getCurrentPlayer();
            assertThat(current.getTimeBankSeconds()).isEqualTo(30);
            assertThat(h.poker.startTimeBank(g.getId(), current.getId(), g.getActionSequence())).isTrue();
            assertThat(current.isUsingTimeBank()).isTrue();
            assertThat(g.getTurnEndsAt()).isAfter(Instant.now().plusSeconds(25));
            assertThat(h.poker.startTimeBank(g.getId(), current.getId(), g.getActionSequence()))
                    .as("not twice in one turn").isFalse();

            current.setTimeBankStartedAt(Instant.now().minusSeconds(12));
            h.poker.playerAct(g.getId(), current.getId(), PlayerAction.FOLD, 0);
            assertThat(current.isUsingTimeBank()).isFalse();
            assertThat(current.getTimeBankSeconds()).isBetween(17, 18);

            Player next = g.getCurrentPlayer();
            next.setConsecutiveTimeouts(2);
            assertThat(h.poker.startTimeBank(g.getId(), next.getId(), g.getActionSequence()))
                    .as("an absent seat gets the short clock, not its bank").isFalse();
        }
    }

    // ================================================================== clock ==

    @Nested
    @DisplayName("The clock")
    class Clock {

        private Tournament running(int levelMinutes) {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("Clock").type(TournamentType.FREEZEOUT).players(2, 9)
                    .blindStructure(BlindStructure.standard().withLevelDuration(levelMinutes)).breaks(4, 5));
            h.register(t, 3);
            t.start();
            return t;
        }

        @Test
        @DisplayName("levels change on their exact boundaries: no drift, however late the clock is run")
        void noDrift() {
            Tournament t = running(15);
            Instant start = t.getLevelStartTime();
            // 40 minutes in, run once: level 3 started exactly 30 minutes after the start.
            t.setClockCheckedAt(start.plus(Duration.ofMinutes(40)).minusSeconds(1));
            t.advanceClock(start.plus(Duration.ofMinutes(40)), Duration.ofSeconds(15));
            assertThat(t.getCurrentLevel()).isEqualTo(3);
            assertThat(t.getLevelStartTime()).isEqualTo(start.plus(Duration.ofMinutes(30)));
        }

        @Test
        @DisplayName("time the server was down is given back: the level keeps the time it had left")
        void downtime() {
            Tournament t = running(15);
            Instant start = t.getLevelStartTime();
            Instant beforeDown = start.plus(Duration.ofMinutes(10));
            t.setClockCheckedAt(beforeDown);
            Instant afterRestart = beforeDown.plus(Duration.ofMinutes(25));
            var changes = t.advanceClock(afterRestart, Duration.ofSeconds(15));
            assertThat(changes).anyMatch(c -> c.kind() == Tournament.ClockChange.Kind.DOWNTIME_RECOVERED);
            assertThat(t.getCurrentLevel()).as("still level 1").isEqualTo(1);
            assertThat(t.getSecondsLeftInLevel(afterRestart)).isEqualTo(5 * 60);
        }

        @Test
        @DisplayName("breaks start at their level's end and the next level starts when the break ends")
        void breaks() {
            Tournament t = running(15);
            Instant start = t.getLevelStartTime();
            Instant during = start.plus(Duration.ofMinutes(62));
            t.setClockCheckedAt(during.minusSeconds(1));
            t.advanceClock(during, Duration.ofSeconds(15));
            assertThat(t.getStatus()).isEqualTo(TournamentStatus.ON_BREAK);
            assertThat(t.getBreakEndsAt()).isEqualTo(start.plus(Duration.ofMinutes(65)));

            Instant after = start.plus(Duration.ofMinutes(66));
            t.setClockCheckedAt(after.minusSeconds(1));
            t.advanceClock(after, Duration.ofSeconds(15));
            assertThat(t.getCurrentLevel()).isEqualTo(5);
            assertThat(t.getLevelStartTime()).isEqualTo(start.plus(Duration.ofMinutes(65)));
        }

        @Test
        @DisplayName("past the last level the blinds keep rising")
        void pastTheEnd() {
            BlindStructure s = BlindStructure.standard();
            BlindLevel last = s.getLevelAt(s.getTotalLevels());
            int previous = last.getBigBlind();
            for (int n = s.getTotalLevels() + 1; n <= s.getTotalLevels() + 8; n++) {
                BlindLevel level = s.getLevelAt(n);
                assertThat(level.getBigBlind()).isGreaterThan(previous);
                assertThat(level.getAnte()).isEqualTo(level.getBigBlind());
                previous = level.getBigBlind();
            }
        }

        @Test
        @DisplayName("pausing during a break keeps the break's remaining time")
        void pauseOnBreak() {
            Tournament t = running(1);
            Instant start = t.getLevelStartTime();
            Instant onBreak = start.plus(Duration.ofMinutes(4)).plusSeconds(30);
            t.setClockCheckedAt(onBreak.minusSeconds(1));
            t.advanceClock(onBreak, Duration.ofSeconds(15));
            assertThat(t.getStatus()).isEqualTo(TournamentStatus.ON_BREAK);
            t.pause();
            long left = t.getSecondsLeftInBreak(Instant.now());
            assertThat(left).isGreaterThan(0);
            t.resume(1);
            assertThat(t.getStatus()).isEqualTo(TournamentStatus.ON_BREAK);
            assertThat(t.getSecondsLeftInBreak(Instant.now())).isBetween(left - 1, left);
        }
    }
}
