package com.truholdem.service;

import com.truholdem.domain.event.TournamentNotice;
import com.truholdem.domain.event.TournamentTablesRebalanced;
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

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tournaments played for real: dealt at real tables by the real engine, settled and
 * balanced by the director, from the first hand to the winner.
 *
 * <p>The cards are shuffled for real too, so these tests check what must hold for any
 * deal -- chips are never created or lost, places and prizes add up, tables stay balanced
 * -- rather than one particular outcome.
 */
@DisplayName("Tournament play")
class TournamentFlowTest {

    private final UUID organiser = UUID.randomUUID();

    private Tournament create(TournamentHarness h, Tournament.TournamentBuilder builder) {
        return h.save(builder.createdBy(organiser, "organiser").build());
    }

    @Nested
    @DisplayName("Starting")
    class Starting {

        @Test
        @DisplayName("a full Sit & Go starts by itself, seats everybody and deals")
        void sitAndGoStartsWhenFull() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("SNG").type(TournamentType.SIT_AND_GO)
                    .players(2, 6).seatsPerTable(6).startingChips(1500));

            h.register(t, 6);

            assertThat(t.getStatus()).isEqualTo(TournamentStatus.RUNNING);
            assertThat(t.getActiveTables()).hasSize(1);
            Game game = h.gameOf(t.getActiveTables().get(0));
            assertThat(game.getPlayers()).hasSize(6);
            assertThat(game.getPlayers()).allMatch(p -> p.getChips() == 1500 && p.getUserId() != null);
            assertThat(game.isTournamentTable()).isTrue();

            h.direct(t);
            assertThat(game.getTableStatus()).isEqualTo(TableStatus.RUNNING);
            assertThat(game.getSmallBlind()).isEqualTo(t.getCurrentBlindLevel().getSmallBlind());
        }

        @Test
        @DisplayName("a big field is split over as few tables as hold it, dealt evenly")
        void bigFieldIsSplitEvenly() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("MTT").type(TournamentType.FREEZEOUT)
                    .players(2, 100).seatsPerTable(9));
            h.register(t, 20);

            h.service.startTournament(t.getId(), organiser);

            List<Integer> counts = t.getActiveTables().stream().map(TournamentTable::getPlayerCount).toList();
            assertThat(counts).hasSize(3);
            assertThat(counts.stream().mapToInt(Integer::intValue).sum()).isEqualTo(20);
            assertThat(counts.stream().mapToInt(Integer::intValue).max().getAsInt()
                    - counts.stream().mapToInt(Integer::intValue).min().getAsInt()).isLessThanOrEqualTo(1);
        }

        @Test
        @DisplayName("a scheduled tournament starts at its time, or is cancelled if short of players")
        void scheduledStart() {
            TournamentHarness h = new TournamentHarness();
            Tournament ready = create(h, Tournament.builder("Ready").type(TournamentType.FREEZEOUT)
                    .players(2, 10).scheduledStart(java.time.Instant.now().minusSeconds(1)));
            h.register(ready, 3);
            Tournament empty = create(h, Tournament.builder("Empty").type(TournamentType.FREEZEOUT)
                    .players(4, 10).scheduledStart(java.time.Instant.now().minusSeconds(1)));
            h.register(empty, 1);

            h.director.tick();

            assertThat(ready.getStatus()).isEqualTo(TournamentStatus.RUNNING);
            assertThat(empty.getStatus()).isEqualTo(TournamentStatus.CANCELLED);
        }
    }

    @Nested
    @DisplayName("Playing to a winner")
    class PlayingToAWinner {

        @RepeatedTest(5)
        @DisplayName("chips are never created or lost, and every place and prize is accounted for")
        void multiTableToTheEnd() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("MTT").type(TournamentType.FREEZEOUT)
                    .players(2, 100).seatsPerTable(6).startingChips(1000).buyIn(10));
            h.register(t, 20);
            h.service.startTournament(t.getId(), organiser);
            long totalChips = 20 * 1000L;

            int rounds = 0;
            while (t.getStatus() != TournamentStatus.COMPLETED && rounds++ < 500) {
                h.direct(t);
                if (t.getStatus() == TournamentStatus.COMPLETED) {
                    break;
                }
                assertThat(h.chipsOnTables(t)).as("chips at the tables").isEqualTo(totalChips);
                assertBalanced(h, t);
                h.playHandsAllIn(t);
                assertThat(h.chipsOnTables(t)).as("chips after the hands").isEqualTo(totalChips);
            }

            assertThat(t.getStatus()).isEqualTo(TournamentStatus.COMPLETED);
            assertPlacesAndPrizes(t);
            assertThat(h.eventsOf(com.truholdem.domain.event.TournamentCompleted.class)).hasSize(1);
            // Every table but the one the winner finished at was broken up along the way.
            assertThat(t.getTables()).allMatch(tt -> !tt.isActive());
            assertThat(t.getTables().stream().filter(TournamentTable::isFinalTable)).hasSize(1);
        }

        @RepeatedTest(5)
        @DisplayName("with one bust at a time the field passes the bubble hand for hand")
        void handForHandOnTheBubble() {
            TournamentHarness h = new TournamentHarness();
            // 3-seat tables and three places paid: the bubble (4 left) needs two tables.
            Tournament t = create(h, Tournament.builder("Bubble").type(TournamentType.FREEZEOUT)
                    .players(2, 100).seatsPerTable(3).startingChips(1000).buyIn(10)
                    .payoutStructure(List.of(50, 30, 20)));
            h.register(t, 9);
            h.service.startTournament(t.getId(), organiser);

            boolean sawHandForHand = false;
            int rounds = 0;
            while (t.getStatus() != TournamentStatus.COMPLETED && rounds++ < 800) {
                h.direct(t);
                if (t.isHandForHand()) {
                    sawHandForHand = true;
                    assertHandForHandDealsTogether(h, t);
                }
                // One table at a time, heads-up all-ins: at most one player busts per round.
                TournamentTable first = t.getActiveTables().isEmpty() ? null : t.getActiveTables().get(0);
                for (TournamentTable table : t.getActiveTables()) {
                    if (table == first) {
                        playHeadsUpAllIn(h, h.gameOf(table));
                    } else {
                        foldAround(h, h.gameOf(table));
                    }
                }
            }

            assertThat(t.getStatus()).isEqualTo(TournamentStatus.COMPLETED);
            assertThat(sawHandForHand).as("hand-for-hand was played on the bubble").isTrue();
            assertThat(h.eventsOf(TournamentNotice.class))
                    .anyMatch(n -> n.getType().equals("HAND_FOR_HAND") && Boolean.TRUE.equals(n.getData().get("active")));
            assertPlacesAndPrizes(t);
        }

        @Test
        @DisplayName("players busted in the same hand are ranked by starting stack, and equal stacks tie")
        void simultaneousBustsRankedByStartingStack() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("Ranks").type(TournamentType.FREEZEOUT)
                    .players(2, 10).seatsPerTable(6).startingChips(1000).buyIn(100));
            List<UUID> ids = h.register(t, 4);
            h.service.startTournament(t.getId(), organiser);
            h.direct(t);

            // Hand 1 is over: p3 has won everything. p0 started it with 400, p1 and p2 with
            // 800 each, so p1 and p2 tie for 2nd and p0 is 4th.
            Game game = h.gameOf(t.getActiveTables().get(0));
            int[] startStacks = {400, 800, 800, 2000};
            for (int i = 0; i < 4; i++) {
                Player seat = seatOf(game, ids.get(i));
                seat.setHandStartChips(startStacks[i]);
                seat.setChips(i == 3 ? 4000 : 0);
            }
            game.setCurrentPot(0);
            game.setFinished(true);
            game.setTableStatus(TableStatus.WAITING);
            game.getWinnerIds().clear();
            game.getWinnerIds().add(seatOf(game, ids.get(3)).getId());

            h.direct(t);

            TournamentRegistration p0 = t.findRegistration(ids.get(0)).orElseThrow();
            TournamentRegistration p1 = t.findRegistration(ids.get(1)).orElseThrow();
            TournamentRegistration p2 = t.findRegistration(ids.get(2)).orElseThrow();
            TournamentRegistration p3 = t.findRegistration(ids.get(3)).orElseThrow();
            assertThat(t.getStatus()).isEqualTo(TournamentStatus.COMPLETED);
            assertThat(p3.getFinishPosition()).isEqualTo(1);
            assertThat(p1.getFinishPosition()).isEqualTo(2);
            assertThat(p2.getFinishPosition()).isEqualTo(2);
            assertThat(p0.getFinishPosition()).isEqualTo(4);

            // Four entrants pay 65/35 of 400. The tie shares 2nd and 3rd: (140 + 0) / 2.
            assertThat(p3.getPrizeWon()).isEqualTo(260);
            assertThat(p1.getPrizeWon()).isEqualTo(70);
            assertThat(p2.getPrizeWon()).isEqualTo(70);
            assertThat(p0.getPrizeWon()).isZero();
        }

        @RepeatedTest(10)
        @DisplayName("a blind that puts a short stack all in never leaves the table waiting on nobody")
        void allInOnTheBlindDoesNotFreezeTheTable() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("Short").type(TournamentType.FREEZEOUT)
                    .players(2, 10).seatsPerTable(6).startingChips(1000).buyIn(100));
            List<UUID> ids = h.register(t, 2);
            h.service.startTournament(t.getId(), organiser);
            Game game = h.gameOf(t.getActiveTables().get(0));
            seatOf(game, ids.get(0)).setChips(5);

            h.direct(t);

            Player current = game.getCurrentPlayer();
            assertThat(game.isFinished() || (current != null && current.canAct()))
                    .as("the hand is over, or someone who can act has the turn").isTrue();
        }

        @Test
        @DisplayName("once it has started, only an administrator can pause it: the organiser cannot")
        void organiserCannotPauseARunningTournament() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("Control").type(TournamentType.FREEZEOUT)
                    .players(2, 10).seatsPerTable(6));
            h.register(t, 3);
            h.service.startTournament(t.getId(), organiser);

            TournamentActor asOrganiser = TournamentActor.player(organiser, "organiser");
            assertThatThrownBy(() -> h.service.pauseTournament(t.getId(), asOrganiser))
                    .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
            assertThatThrownBy(() -> h.service.cancelTournament(t.getId(), asOrganiser, "changed my mind"))
                    .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);

            h.service.pauseTournament(t.getId(), TournamentActor.admin(UUID.randomUUID(), "admin"));
            assertThat(t.getStatus()).isEqualTo(TournamentStatus.PAUSED);
        }
    }

    @Nested
    @DisplayName("The clock")
    class TheClock {

        @Test
        @DisplayName("levels go up on time and apply from the next hand; breaks stop the dealing")
        void levelsAndBreaks() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("Clock").type(TournamentType.FREEZEOUT)
                    .players(2, 10).seatsPerTable(6).breaks(2, 5));
            h.register(t, 4);
            h.service.startTournament(t.getId(), organiser);
            h.direct(t);
            Game game = h.gameOf(t.getActiveTables().get(0));
            int levelOneSmallBlind = game.getSmallBlind();

            // Level 1 runs out mid-hand: the hand finishes at the old blinds.
            h.expireLevel(t);
            h.direct(t);
            assertThat(t.getCurrentLevel()).isEqualTo(2);
            assertThat(game.getSmallBlind()).isEqualTo(levelOneSmallBlind);

            h.playHandsFolding(t);
            h.direct(t);
            assertThat(game.getSmallBlind()).isEqualTo(t.getBlindStructure().getLevelAt(2).getSmallBlind());

            // Level 2 is followed by a break: no new hand is dealt during it.
            h.playHandsFolding(t);
            h.expireLevel(t);
            h.direct(t);
            assertThat(t.getStatus()).isEqualTo(TournamentStatus.ON_BREAK);
            h.direct(t);
            assertThat(game.getTableStatus()).isEqualTo(TableStatus.WAITING);

            h.expireBreak(t);
            h.direct(t);
            assertThat(t.getStatus()).isEqualTo(TournamentStatus.RUNNING);
            assertThat(t.getCurrentLevel()).isEqualTo(3);
            assertThat(game.getTableStatus()).isEqualTo(TableStatus.RUNNING);
            assertThat(game.getSmallBlind()).isEqualTo(t.getBlindStructure().getLevelAt(3).getSmallBlind());
        }

        @Test
        @DisplayName("the big blind pays one ante for the table, as dead money")
        void bigBlindAnte() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("Ante").type(TournamentType.FREEZEOUT)
                    .players(2, 10).seatsPerTable(6).startingChips(1500)
                    .blindStructure(BlindStructure.custom(List.of(BlindLevel.withAnte(1, 50, 100, 100)), 10)));
            h.register(t, 3);
            h.service.startTournament(t.getId(), organiser);
            h.direct(t);

            Game game = h.gameOf(t.getActiveTables().get(0));
            assertThat(game.getCurrentPot()).isEqualTo(50 + 100 + 100);
            assertThat(game.getCurrentBet()).isEqualTo(100);
            assertThat(game.getPlayers().stream().mapToInt(Player::getChips).sum()).isEqualTo(4500 - 250);
            assertThat(game.getPlayers()).anyMatch(p -> p.getChips() == 1300 && p.getBetAmount() == 100);
        }

        @Test
        @DisplayName("pausing freezes the clock and stops the dealing until resumed")
        void pauseAndResume() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("Pause").type(TournamentType.FREEZEOUT)
                    .players(2, 10).seatsPerTable(6));
            h.register(t, 3);
            h.service.startTournament(t.getId(), organiser);
            h.direct(t);
            h.playHandsFolding(t);

            TournamentActor admin = TournamentActor.admin(UUID.randomUUID(), "admin");
            h.service.pauseTournament(t.getId(), admin);
            long frozen = t.getSecondsLeftInLevel(java.time.Instant.now());
            h.direct(t);
            assertThat(h.gameOf(t.getActiveTables().get(0)).getTableStatus()).isEqualTo(TableStatus.WAITING);

            h.service.resumeTournament(t.getId(), admin);
            assertThat(t.getSecondsLeftInLevel(java.time.Instant.now())).isBetween(frozen - 1, frozen);
            h.direct(t);
            assertThat(h.gameOf(t.getActiveTables().get(0)).getTableStatus()).isEqualTo(TableStatus.RUNNING);
        }
    }

    @Nested
    @DisplayName("Rebuys and add-ons")
    class RebuysAndAddOns {

        @Test
        @DisplayName("a busted player is offered a rebuy, and rebuying seats them with a new stack")
        void rebuyAfterBusting() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("Rebuy").type(TournamentType.REBUY)
                    .players(2, 10).seatsPerTable(6).startingChips(1000).buyIn(100).rebuy(100, 3, 2));
            h.register(t, 2);
            h.service.startTournament(t.getId(), organiser);

            TournamentRegistration busted = playUntilSomebodyBusts(h, t);
            assertThat(busted.getStatus()).isEqualTo(RegistrationStatus.AWAITING_REBUY);
            assertThat(t.getStatus()).isNotEqualTo(TournamentStatus.COMPLETED);
            assertThat(h.eventsOf(TournamentNotice.class)).anyMatch(n -> n.getType().equals("REBUY_OFFERED"));

            int poolBefore = t.getPrizePool();
            h.service.processRebuy(t.getId(), busted.getPlayerId());
            assertThat(busted.getStatus()).isEqualTo(RegistrationStatus.PLAYING);
            assertThat(t.getPrizePool()).isEqualTo(poolBefore + 100);

            h.direct(t);
            assertThat(t.findTableOf(busted.getPlayerId())).isPresent();
            Game game = h.gameOf(t.findTableOf(busted.getPlayerId()).get());
            Player seat = game.getPlayers().stream()
                    .filter(p -> p.getUserId().equals(busted.getPlayerId())).findFirst().orElseThrow();
            assertThat(seat.getChips() + seat.getTotalBetInRound()).isGreaterThan(0);
            assertThat(h.chipsOnTables(t)).isEqualTo(3000);
        }

        @Test
        @DisplayName("a rebuy offer that runs out eliminates the player")
        void rebuyOfferExpires() {
            TournamentHarness h = new TournamentHarness(0);
            Tournament t = create(h, Tournament.builder("Rebuy").type(TournamentType.REBUY)
                    .players(2, 10).seatsPerTable(6).startingChips(1000).buyIn(100).rebuy(100, 3, 2));
            h.register(t, 2);
            h.service.startTournament(t.getId(), organiser);

            TournamentRegistration busted = playUntilSomebodyBusts(h, t);
            h.direct(t);

            assertThat(busted.getStatus()).isEqualTo(RegistrationStatus.ELIMINATED);
            assertThat(busted.getFinishPosition()).isEqualTo(2);
            assertThat(t.getStatus()).isEqualTo(TournamentStatus.COMPLETED);
        }

        @Test
        @DisplayName("the add-on is sold at the break that ends the rebuy period, and only then")
        void addOnAtTheBreak() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("AddOn").type(TournamentType.REBUY)
                    .players(2, 10).seatsPerTable(6).startingChips(1000).buyIn(100)
                    .rebuy(100, 1, 2).addOn(50, 2000));
            List<UUID> ids = h.register(t, 3);
            h.service.startTournament(t.getId(), organiser);
            h.direct(t);
            h.playHandsFolding(t);

            org.assertj.core.api.Assertions.assertThatThrownBy(() -> h.service.processAddOn(t.getId(), ids.get(0)))
                    .isInstanceOf(IllegalStateException.class);

            h.expireLevel(t);
            h.direct(t);
            assertThat(t.getStatus()).isEqualTo(TournamentStatus.ON_BREAK);
            assertThat(t.isAddOnWindowOpen()).isTrue();

            h.service.processAddOn(t.getId(), ids.get(0));
            h.direct(t);
            Game game = h.gameOf(t.findTableOf(ids.get(0)).orElseThrow());
            Player seat = game.getPlayers().stream().filter(p -> p.getUserId().equals(ids.get(0))).findFirst().orElseThrow();
            assertThat(seat.getChips()).isGreaterThanOrEqualTo(2000);
            assertThat(t.getPrizePool()).isEqualTo(3 * 100 + 50);

            org.assertj.core.api.Assertions.assertThatThrownBy(() -> h.service.processAddOn(t.getId(), ids.get(0)))
                    .isInstanceOf(IllegalStateException.class);

            h.expireBreak(t);
            h.direct(t);
            assertThat(t.isAddOnWindowOpen()).isFalse();
        }
    }

    @Nested
    @DisplayName("Late registration")
    class LateRegistration {

        @Test
        @DisplayName("a late entrant gets a full stack and a seat, until registration closes")
        void lateEntrantIsSeated() {
            TournamentHarness h = new TournamentHarness();
            Tournament t = create(h, Tournament.builder("Late").type(TournamentType.FREEZEOUT)
                    .players(2, 10).seatsPerTable(6).startingChips(1000).buyIn(100).lateRegistration(1));
            h.register(t, 3);
            h.service.startTournament(t.getId(), organiser);
            assertThat(t.getStatus()).isEqualTo(TournamentStatus.LATE_REGISTRATION);

            UUID late = h.register(t, 1).get(0);
            h.direct(t);
            assertThat(t.findTableOf(late)).isPresent();
            assertThat(t.getPrizePool()).isEqualTo(400);
            assertThat(t.isFieldFinalized()).as("entries can still come: nothing frozen").isFalse();

            h.playHandsFolding(t);
            h.expireLevel(t);
            h.direct(t);
            assertThat(t.getStatus()).isEqualTo(TournamentStatus.RUNNING);
            assertThat(t.isFieldFinalized()).as("registration closed: entries and pool frozen").isTrue();
            assertThat(t.getFinalEntries()).isEqualTo(4);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> h.register(t, 1))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    // ------------------------------------------------------------------ checks --

    /** Tables between hands are never more than one player apart. */
    private static void assertBalanced(TournamentHarness h, Tournament t) {
        List<TournamentTable> active = t.getActiveTables();
        if (active.size() < 2) {
            return;
        }
        int max = active.stream().mapToInt(TournamentTable::getPlayerCount).max().getAsInt();
        int min = active.stream().mapToInt(TournamentTable::getPlayerCount).min().getAsInt();
        assertThat(max - min).as("table sizes %s",
                active.stream().map(TournamentTable::getPlayerCount).toList()).isLessThanOrEqualTo(1);
        // And the tournament's record of who sits where agrees with the tables themselves.
        for (TournamentTable table : active) {
            List<UUID> seated = h.gameOf(table).getPlayers().stream().map(Player::getUserId).sorted().toList();
            assertThat(seated).containsExactlyInAnyOrderElementsOf(table.getPlayerIds());
        }
    }

    /** Hand for hand, no table is dealt while another that could play is idle. */
    private static void assertHandForHandDealsTogether(TournamentHarness h, Tournament t) {
        List<Game> playable = t.getActiveTables().stream()
                .map(h::gameOf)
                .filter(g -> g.getPlayers().stream().filter(p -> p.getChips() > 0 || p.getTotalBetInRound() > 0).count() >= 2)
                .toList();
        boolean anyRunning = playable.stream().anyMatch(g -> g.getTableStatus() == TableStatus.RUNNING);
        if (anyRunning) {
            assertThat(playable).allMatch(g -> g.getTableStatus() == TableStatus.RUNNING);
        }
    }

    /**
     * Places run from 1 to the field size, tied players sharing the best place of their
     * tie, and the prizes paid add up to the pool (give or take odd chips).
     */
    private static void assertPlacesAndPrizes(Tournament t) {
        List<TournamentRegistration> regs = t.getRegistrations().stream()
                .sorted(Comparator.comparing(TournamentRegistration::getFinishPosition))
                .toList();
        assertThat(regs).allMatch(r -> r.getFinishPosition() != null);
        assertThat(regs.get(0).getFinishPosition()).isEqualTo(1);
        assertThat(regs.stream().filter(r -> r.getFinishPosition() == 1)).hasSize(1);
        assertThat(regs.get(0).getStatus()).isEqualTo(RegistrationStatus.FINISHED);

        for (int i = 0; i < regs.size(); i++) {
            int position = regs.get(i).getFinishPosition();
            long better = regs.stream().filter(r -> r.getFinishPosition() < position).count();
            assertThat(position).as("place of %s", regs.get(i).getPlayerName()).isEqualTo((int) better + 1);
        }

        int paid = regs.stream().mapToInt(TournamentRegistration::getPrizeWon).sum();
        assertThat(paid).isBetween(t.getPrizePool() - regs.size(), t.getPrizePool());
    }

    // ---------------------------------------------------------------- tactics --

    private static Player seatOf(Game game, UUID userId) {
        return game.getPlayers().stream().filter(p -> userId.equals(p.getUserId())).findFirst().orElseThrow();
    }

    private static TournamentRegistration playUntilSomebodyBusts(TournamentHarness h, Tournament t) {
        for (int round = 0; round < 50; round++) {
            h.direct(t);
            var out = t.getRegistrations().stream()
                    .filter(r -> r.getStatus() != RegistrationStatus.PLAYING && r.getStatus() != RegistrationStatus.REGISTERED)
                    .findFirst();
            if (out.isPresent()) {
                return out.get();
            }
            h.playHandsAllIn(t);
        }
        throw new AssertionError("Nobody busted in 50 all-in hands");
    }

    /** The first two players to act move all in; everybody after them gets out of the way. */
    private static void playHeadsUpAllIn(TournamentHarness h, Game game) {
        int guard = 0;
        while (game.getTableStatus() == TableStatus.RUNNING && !game.isFinished() && guard++ < 30) {
            Player current = game.getCurrentPlayer();
            if (current == null || !current.canAct()) {
                break;
            }
            long allIn = game.getPlayers().stream().filter(p -> p.isAllIn() && !p.isFolded()).count();
            PlayerAction action;
            if (allIn < 2 && current.getChips() > 0) {
                action = PlayerAction.ALL_IN;
            } else {
                action = game.getCurrentBet() - current.getBetAmount() <= 0 ? PlayerAction.CHECK : PlayerAction.FOLD;
            }
            h.poker.playerAct(game.getId(), current.getId(), action, 0);
        }
    }

    private static void foldAround(TournamentHarness h, Game game) {
        int guard = 0;
        while (game.getTableStatus() == TableStatus.RUNNING && !game.isFinished() && guard++ < 30) {
            Player current = game.getCurrentPlayer();
            if (current == null || !current.canAct()) {
                break;
            }
            boolean free = game.getCurrentBet() - current.getBetAmount() <= 0;
            h.poker.playerAct(game.getId(), current.getId(), free ? PlayerAction.CHECK : PlayerAction.FOLD, 0);
        }
    }
}
