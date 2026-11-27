package com.truholdem.service;

import com.truholdem.dto.CreateTournamentRequest;
import com.truholdem.model.RegistrationStatus;
import com.truholdem.model.Tournament;
import com.truholdem.model.TournamentStatus;
import com.truholdem.model.TournamentType;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What players, organisers and administrators may do to a tournament, and what they may not.
 */
@DisplayName("Tournament service")
class TournamentServiceTest {

    private TournamentHarness h;
    private final UUID organiser = UUID.randomUUID();
    private final TournamentActor asOrganiser = TournamentActor.player(organiser, "organiser");
    private final TournamentActor stranger = TournamentActor.player(UUID.randomUUID(), "stranger");
    private final TournamentActor admin = TournamentActor.admin(UUID.randomUUID(), "admin");

    @BeforeEach
    void setUp() {
        h = new TournamentHarness();
    }

    private CreateTournamentRequest.Builder request(TournamentType type, int min, int max) {
        return CreateTournamentRequest.builder("Test Cup", type).players(min, max).buyIn(100).blinds("STANDARD");
    }

    private Tournament create(CreateTournamentRequest request) {
        return h.service.createTournament(request, organiser, "organiser");
    }

    @Nested
    @DisplayName("Creating and editing")
    class Creating {

        @Test
        @DisplayName("records the organiser and applies the requested options")
        void recordsOrganiserAndOptions() {
            Instant start = Instant.now().plusSeconds(3600);
            Instant opens = Instant.now().plusSeconds(600);
            Tournament t = create(CreateTournamentRequest.builder("Sunday", TournamentType.REBUY)
                    .startingChips(2000).players(2, 50).buyIn(100).blinds("TURBO").levelMinutes(7)
                    .rebuys(100, 4, 2).addOn(100, 3000).seats(6).scheduledStart(start).registrationOpens(opens)
                    .lateRegistration(3).breaks(4, 10).waitlist(true).timeBank(45).description("Weekly")
                    .build());

            assertThat(t.isCreatedBy(organiser)).isTrue();
            assertThat(t.getCreatedByName()).isEqualTo("organiser");
            assertThat(t.getSeatsPerTable()).isEqualTo(6);
            assertThat(t.getScheduledStartTime()).isEqualTo(start);
            assertThat(t.getRegistrationOpensAt()).isEqualTo(opens);
            assertThat(t.getLateRegistrationLevels()).isEqualTo(3);
            assertThat(t.getBreakEveryLevels()).isEqualTo(4);
            assertThat(t.getBreakDurationMinutes()).isEqualTo(10);
            assertThat(t.getBlindStructure().getLevelDurationMinutes()).isEqualTo(7);
            assertThat(t.getRebuyDeadlineLevel()).isEqualTo(4);
            assertThat(t.getMaxRebuys()).isEqualTo(2);
            assertThat(t.getAddOnAmount()).isEqualTo(100);
            assertThat(t.getAddOnChips()).isEqualTo(3000);
            assertThat(t.isWaitlistEnabled()).isTrue();
            assertThat(t.getTimeBankSeconds()).isEqualTo(45);
            assertThat(t.getDescription()).isEqualTo("Weekly");
        }

        @Test
        @DisplayName("takes a custom blind structure, whose antes must be big-blind antes")
        void customStructure() {
            Tournament t = create(request(TournamentType.FREEZEOUT, 2, 9).levelMinutes(12).blindLevels(List.of(
                    new CreateTournamentRequest.BlindLevelRequest(25, 50, 0),
                    new CreateTournamentRequest.BlindLevelRequest(50, 100, 100))).build());
            assertThat(t.getBlindStructure().getTotalLevels()).isEqualTo(2);
            assertThat(t.getBlindStructure().getLevelAt(2).getAnte()).isEqualTo(100);
            assertThat(t.getBlindStructure().getLevelDurationMinutes()).isEqualTo(12);

            assertThatThrownBy(() -> create(request(TournamentType.FREEZEOUT, 2, 9).blindLevels(List.of(
                    new CreateTournamentRequest.BlindLevelRequest(50, 100, 25))).build()))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("big-blind ante");
        }

        @Test
        @DisplayName("refuses a past start, payouts that do not add up, ten seats, and a re-entry without late registration")
        void validates() {
            assertThatThrownBy(() -> create(request(TournamentType.FREEZEOUT, 2, 9)
                    .scheduledStart(Instant.now().minusSeconds(60)).build()))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> create(request(TournamentType.FREEZEOUT, 2, 9).payouts(List.of(60, 30)).build()))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> create(request(TournamentType.FREEZEOUT, 5, 3).build()))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> create(request(TournamentType.FREEZEOUT, 2, 20).seats(10).build()))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("9");
            assertThatThrownBy(() -> create(request(TournamentType.REENTRY, 2, 20).build()))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("late registration");
        }

        @Test
        @DisplayName("seats nine a table at most, and a Sit & Go, one table, six")
        void seatLimits() {
            Tournament ring = create(request(TournamentType.FREEZEOUT, 2, 40).seats(9).build());
            assertThat(ring.getSeatsPerTable()).isEqualTo(9);

            Tournament sng = create(request(TournamentType.SIT_AND_GO, 6, 6).build());
            assertThat(sng.getSeatsPerTable()).isEqualTo(6);
            assertThat(sng.getMaxPlayers()).isEqualTo(6);
            assertThat(create(CreateTournamentRequest.sitAndGo("Quick", 50)).getSeatsPerTable()).isEqualTo(6);

            assertThatThrownBy(() -> create(request(TournamentType.SIT_AND_GO, 7, 7).build()))
                    .as("seven players cannot sit at one six-seat table")
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("6");
            assertThatThrownBy(() -> create(request(TournamentType.SIT_AND_GO, 6, 6).seats(9).build()))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Sit & Go table has at most 6 seats");
            assertThatThrownBy(() -> create(request(TournamentType.FREEZEOUT, 2, 40).seats(10).build()))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("at most 9 seats");
        }

        @Test
        @DisplayName("only a rebuy tournament sells rebuys, and only a re-entry tournament allows re-entries")
        void extrasOnlyWhereTheyBelong() {
            Tournament freezeout = create(request(TournamentType.FREEZEOUT, 2, 9).build());
            assertThat(freezeout.getRebuyAmount()).isZero();
            assertThat(freezeout.getAddOnAmount()).isZero();
            assertThat(freezeout.getMaxReentries()).isZero();

            Tournament reentry = create(request(TournamentType.REENTRY, 2, 9).lateRegistration(2).reentries(2).build());
            assertThat(reentry.getMaxReentries()).isEqualTo(2);
            assertThat(reentry.getRebuyAmount()).isZero();
        }

        @Test
        @DisplayName("the organiser can edit before the start; nobody but an administrator after it")
        void editing() {
            Tournament t = create(request(TournamentType.FREEZEOUT, 2, 9).build());
            h.register(t, 3);

            assertThatThrownBy(() -> h.service.updateTournament(t.getId(),
                    request(TournamentType.FREEZEOUT, 2, 9).startingChips(5000).build(), stranger))
                    .isInstanceOf(AccessDeniedException.class);
            h.service.updateTournament(t.getId(), request(TournamentType.FREEZEOUT, 2, 9).startingChips(5000).build(),
                    asOrganiser);
            assertThat(t.getStartingChips()).isEqualTo(5000);
            assertThat(t.getRegistrations()).allMatch(r -> r.getCurrentChips() == 5000);

            assertThatThrownBy(() -> h.service.updateTournament(t.getId(),
                    request(TournamentType.FREEZEOUT, 2, 2).build(), asOrganiser))
                    .as("the maximum cannot go below those already registered")
                    .isInstanceOf(IllegalArgumentException.class);

            h.service.startTournament(t.getId(), asOrganiser);
            assertThatThrownBy(() -> h.service.updateTournament(t.getId(),
                    request(TournamentType.FREEZEOUT, 2, 9).build(), asOrganiser))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> h.service.updateTournament(t.getId(),
                    request(TournamentType.FREEZEOUT, 2, 9).build(), admin))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Nested
    @DisplayName("Registering")
    class Registering {

        @Test
        @DisplayName("players register and unregister themselves before the start")
        void registerAndUnregister() {
            Tournament t = create(request(TournamentType.FREEZEOUT, 2, 9).build());
            UUID me = UUID.randomUUID();

            h.service.registerPlayer(t.getId(), me, "me");
            assertThat(t.isPlayerRegistered(me)).isTrue();
            assertThatThrownBy(() -> h.service.registerPlayer(t.getId(), me, "me"))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("already");

            h.service.unregisterPlayer(t.getId(), me);
            assertThat(t.isPlayerRegistered(me)).isFalse();
        }

        @Test
        @DisplayName("registration opens at its opening time, not before")
        void openingTime() {
            Tournament t = create(request(TournamentType.FREEZEOUT, 2, 9)
                    .registrationOpens(Instant.now().plusSeconds(3600)).build());
            assertThatThrownBy(() -> h.register(t, 1))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("not opened");
        }

        @Test
        @DisplayName("a full tournament turns registrations away, or onto its waiting list")
        void fullAndWaitlist() {
            Tournament plain = create(request(TournamentType.FREEZEOUT, 2, 2).build());
            h.register(plain, 2);
            assertThatThrownBy(() -> h.register(plain, 1))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("full");

            Tournament t = create(request(TournamentType.FREEZEOUT, 2, 2).waitlist(true).build());
            List<UUID> ids = h.register(t, 2);
            UUID first = UUID.randomUUID();
            UUID second = UUID.randomUUID();
            h.service.joinWaitlist(t.getId(), first, "first");
            h.service.joinWaitlist(t.getId(), second, "second");
            assertThat(t.waitlistPosition(second)).isEqualTo(2);

            // A place frees up: the first in line gets it.
            h.service.unregisterPlayer(t.getId(), ids.get(0));
            assertThat(t.isPlayerRegistered(first)).isTrue();
            assertThat(t.isWaiting(first)).isFalse();
            assertThat(t.waitlistPosition(second)).isEqualTo(1);

            h.service.leaveWaitlist(t.getId(), second);
            assertThat(t.getWaitlist()).isEmpty();
        }

        @Test
        @DisplayName("nobody can unregister once it has started")
        void noUnregisteringAfterTheStart() {
            Tournament t = create(request(TournamentType.FREEZEOUT, 2, 9).build());
            List<UUID> ids = h.register(t, 3);
            h.service.startTournament(t.getId(), asOrganiser);

            assertThatThrownBy(() -> h.service.unregisterPlayer(t.getId(), ids.get(0)))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(t.findRegistration(ids.get(0)).orElseThrow().getStatus())
                    .isEqualTo(RegistrationStatus.PLAYING);
        }
    }

    @Nested
    @DisplayName("Control")
    class Control {

        @Test
        @DisplayName("the organiser may start and cancel before the start; pausing and resuming are an administrator's")
        void whoControls() {
            Tournament t = create(request(TournamentType.FREEZEOUT, 2, 9).build());
            h.register(t, 3);

            assertThatThrownBy(() -> h.service.startTournament(t.getId(), stranger))
                    .isInstanceOf(AccessDeniedException.class);
            h.service.startTournament(t.getId(), asOrganiser);

            assertThatThrownBy(() -> h.service.pauseTournament(t.getId(), asOrganiser))
                    .isInstanceOf(AccessDeniedException.class);
            h.service.pauseTournament(t.getId(), admin);
            assertThat(t.getStatus()).isEqualTo(TournamentStatus.PAUSED);

            assertThatThrownBy(() -> h.service.resumeTournament(t.getId(), asOrganiser))
                    .isInstanceOf(AccessDeniedException.class);
            h.service.resumeTournament(t.getId(), admin);
            assertThat(t.getStatus()).isIn(TournamentStatus.RUNNING, TournamentStatus.FINAL_TABLE);

            assertThatThrownBy(() -> h.service.cancelTournament(t.getId(), asOrganiser, "no"))
                    .isInstanceOf(AccessDeniedException.class);
            h.service.cancelTournament(t.getId(), admin, "Server trouble");
            assertThat(t.getStatus()).isEqualTo(TournamentStatus.CANCELLED);
            assertThat(t.getActiveTables()).isEmpty();
        }

        @Test
        @DisplayName("a tournament with no recorded organiser is an administrator's")
        void ownerless() {
            Tournament t = h.service.createTournament(request(TournamentType.FREEZEOUT, 2, 9).build(),
                    new TournamentActor(null, "system", false));
            h.register(t, 2);
            assertThatThrownBy(() -> h.service.startTournament(t.getId(), stranger))
                    .isInstanceOf(AccessDeniedException.class);
            h.service.startTournament(t.getId(), admin);
            assertThat(t.getStatus().isInProgress()).isTrue();
        }

        @Test
        @DisplayName("cannot start a tournament short of its minimum")
        void notBelowTheMinimum() {
            Tournament t = create(request(TournamentType.FREEZEOUT, 4, 9).build());
            h.register(t, 3);
            assertThatThrownBy(() -> h.service.startTournament(t.getId(), asOrganiser))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("3 of the 4");
        }
    }

    @Nested
    @DisplayName("Rebuys and re-entries")
    class Rebuys {

        @Test
        @DisplayName("rebuys are refused in a freezeout, and above the starting stack")
        void refusedWhereNotAllowed() {
            Tournament freezeout = create(request(TournamentType.FREEZEOUT, 2, 9).build());
            List<UUID> ids = h.register(freezeout, 2);
            h.service.startTournament(freezeout.getId(), asOrganiser);
            assertThatThrownBy(() -> h.service.processRebuy(freezeout.getId(), ids.get(0)))
                    .isInstanceOf(IllegalStateException.class);

            Tournament rebuy = create(request(TournamentType.REBUY, 2, 9).build());
            List<UUID> players = h.register(rebuy, 2);
            h.service.startTournament(rebuy.getId(), asOrganiser);
            rebuy.findRegistration(players.get(0)).orElseThrow().updateChips(1501);
            assertThatThrownBy(() -> h.service.processRebuy(rebuy.getId(), players.get(0)))
                    .isInstanceOf(IllegalStateException.class);
        }

        @Test
        @DisplayName("while seated, the chips wait for the next hand and count towards the limit")
        void rebuyWhileSeated() {
            Tournament t = create(request(TournamentType.REBUY, 2, 9).build());
            List<UUID> ids = h.register(t, 2);
            h.service.startTournament(t.getId(), asOrganiser);

            var reg = h.service.processRebuy(t.getId(), ids.get(0));
            assertThat(reg.getPendingChips()).isEqualTo(1500);
            assertThat(reg.getRebuysUsed()).isEqualTo(1);
            assertThat(t.getPrizePool()).isEqualTo(300);
            // 1500 on the table plus 1500 waiting is above the starting stack.
            assertThat(reg.canRebuy()).isFalse();
        }

        @Test
        @DisplayName("a busted player re-enters as a new entry while late registration is open, up to the limit")
        void reentry() {
            Tournament t = create(request(TournamentType.REENTRY, 2, 9).lateRegistration(2).reentries(1).build());
            List<UUID> ids = h.register(t, 3);
            h.service.startTournament(t.getId(), asOrganiser);
            var first = t.findRegistration(ids.get(0)).orElseThrow();

            assertThatThrownBy(() -> h.service.reenter(t.getId(), ids.get(0), "p0"))
                    .as("not while the entry is in play").isInstanceOf(IllegalStateException.class);
            t.eliminate(first);

            var second = h.service.reenter(t.getId(), ids.get(0), "p0");
            assertThat(second.getEntryNumber()).isEqualTo(2);
            assertThat(t.getEntryCount()).isEqualTo(4);
            assertThat(t.getPrizePool()).isEqualTo(400);

            t.eliminate(second);
            assertThatThrownBy(() -> h.service.reenter(t.getId(), ids.get(0), "p0"))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("No re-entries left");
        }
    }
}
