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
 * What players and organisers may do to a tournament, and what they may not.
 */
@DisplayName("Tournament service")
class TournamentServiceTest {

    private TournamentHarness h;
    private final UUID organiser = UUID.randomUUID();
    private final UUID stranger = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        h = new TournamentHarness();
    }

    private CreateTournamentRequest request(TournamentType type, int min, int max) {
        return new CreateTournamentRequest("Test Cup", type, 1500, min, max, 100, "STANDARD",
                null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    private Tournament create(CreateTournamentRequest request) {
        return h.service.createTournament(request, organiser, "organiser");
    }

    @Nested
    @DisplayName("Creating")
    class Creating {

        @Test
        @DisplayName("records the organiser and applies the requested options")
        void recordsOrganiserAndOptions() {
            Instant start = Instant.now().plusSeconds(3600);
            Tournament t = create(new CreateTournamentRequest("Sunday", TournamentType.REBUY, 2000, 2, 50, 100,
                    "TURBO", 7, 100, 4, 2, 100, null, null, 6, start, 3, 4, 10, 3000));

            assertThat(t.isCreatedBy(organiser)).isTrue();
            assertThat(t.getCreatedByName()).isEqualTo("organiser");
            assertThat(t.getSeatsPerTable()).isEqualTo(6);
            assertThat(t.getScheduledStartTime()).isEqualTo(start);
            assertThat(t.getLateRegistrationLevels()).isEqualTo(3);
            assertThat(t.getBreakEveryLevels()).isEqualTo(4);
            assertThat(t.getBreakDurationMinutes()).isEqualTo(10);
            assertThat(t.getBlindStructure().getLevelDurationMinutes()).isEqualTo(7);
            assertThat(t.getRebuyDeadlineLevel()).isEqualTo(4);
            assertThat(t.getMaxRebuys()).isEqualTo(2);
            assertThat(t.getAddOnAmount()).isEqualTo(100);
            assertThat(t.getAddOnChips()).isEqualTo(3000);
        }

        @Test
        @DisplayName("refuses a start time in the past and payouts that do not add up to 100")
        void validates() {
            assertThatThrownBy(() -> create(new CreateTournamentRequest("Late", TournamentType.FREEZEOUT, 1500, 2,
                    9, 100, null, null, null, null, null, null, null, null, null,
                    Instant.now().minusSeconds(60), null, null, null, null)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> create(new CreateTournamentRequest("Odd", TournamentType.FREEZEOUT, 1500, 2,
                    9, 100, null, null, null, null, null, null, null, List.of(60, 30), null, null, null, null,
                    null, null)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> create(request(TournamentType.FREEZEOUT, 5, 3)))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        @DisplayName("only a rebuy tournament sells rebuys, and only a knockout carries bounties")
        void extrasOnlyWhereTheyBelong() {
            Tournament freezeout = create(request(TournamentType.FREEZEOUT, 2, 9));
            assertThat(freezeout.getRebuyAmount()).isZero();
            assertThat(freezeout.getAddOnAmount()).isZero();
            assertThat(freezeout.getBountyAmount()).isZero();

            Tournament knockout = create(request(TournamentType.BOUNTY, 2, 9));
            assertThat(knockout.getBountyAmount()).isEqualTo(50);
        }
    }

    @Nested
    @DisplayName("Registering")
    class Registering {

        @Test
        @DisplayName("players register and unregister themselves before the start")
        void registerAndUnregister() {
            Tournament t = create(request(TournamentType.FREEZEOUT, 2, 9));
            UUID me = UUID.randomUUID();

            h.service.registerPlayer(t.getId(), me, "me");
            assertThat(t.isPlayerRegistered(me)).isTrue();
            assertThatThrownBy(() -> h.service.registerPlayer(t.getId(), me, "me"))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("already");

            h.service.unregisterPlayer(t.getId(), me);
            assertThat(t.isPlayerRegistered(me)).isFalse();
        }

        @Test
        @DisplayName("a full tournament turns registrations away")
        void full() {
            Tournament t = create(request(TournamentType.FREEZEOUT, 2, 2));
            h.register(t, 2);
            assertThatThrownBy(() -> h.register(t, 1))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("full");
        }

        @Test
        @DisplayName("nobody can unregister once it has started")
        void noUnregisteringAfterTheStart() {
            Tournament t = create(request(TournamentType.FREEZEOUT, 2, 9));
            List<UUID> ids = h.register(t, 3);
            h.service.startTournament(t.getId(), organiser);

            assertThatThrownBy(() -> h.service.unregisterPlayer(t.getId(), ids.get(0)))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(t.findRegistration(ids.get(0)).orElseThrow().getStatus())
                    .isEqualTo(RegistrationStatus.PLAYING);
        }
    }

    @Nested
    @DisplayName("The organiser")
    class TheOrganiser {

        @Test
        @DisplayName("alone can start, pause, resume and cancel")
        void onlyTheOrganiserControls() {
            Tournament t = create(request(TournamentType.FREEZEOUT, 2, 9));
            h.register(t, 3);

            assertThatThrownBy(() -> h.service.startTournament(t.getId(), stranger))
                    .isInstanceOf(AccessDeniedException.class);
            h.service.startTournament(t.getId(), organiser);

            assertThatThrownBy(() -> h.service.pauseTournament(t.getId(), stranger))
                    .isInstanceOf(AccessDeniedException.class);
            h.service.pauseTournament(t.getId(), organiser);
            assertThat(t.getStatus()).isEqualTo(TournamentStatus.PAUSED);

            assertThatThrownBy(() -> h.service.resumeTournament(t.getId(), stranger))
                    .isInstanceOf(AccessDeniedException.class);
            h.service.resumeTournament(t.getId(), organiser);
            assertThat(t.getStatus()).isEqualTo(TournamentStatus.RUNNING);

            assertThatThrownBy(() -> h.service.cancelTournament(t.getId(), stranger))
                    .isInstanceOf(AccessDeniedException.class);
            h.service.cancelTournament(t.getId(), organiser);
            assertThat(t.getStatus()).isEqualTo(TournamentStatus.CANCELLED);
            assertThat(t.getActiveTables()).isEmpty();
        }

        @Test
        @DisplayName("cannot start a tournament short of its minimum")
        void notBelowTheMinimum() {
            Tournament t = create(request(TournamentType.FREEZEOUT, 4, 9));
            h.register(t, 3);
            assertThatThrownBy(() -> h.service.startTournament(t.getId(), organiser))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("3 of the 4");
        }
    }

    @Nested
    @DisplayName("Rebuys")
    class Rebuys {

        @Test
        @DisplayName("are refused in a freezeout, and above the starting stack")
        void refusedWhereNotAllowed() {
            Tournament freezeout = create(request(TournamentType.FREEZEOUT, 2, 9));
            List<UUID> ids = h.register(freezeout, 2);
            h.service.startTournament(freezeout.getId(), organiser);
            assertThatThrownBy(() -> h.service.processRebuy(freezeout.getId(), ids.get(0)))
                    .isInstanceOf(IllegalStateException.class);

            Tournament rebuy = create(request(TournamentType.REBUY, 2, 9));
            List<UUID> players = h.register(rebuy, 2);
            h.service.startTournament(rebuy.getId(), organiser);
            rebuy.findRegistration(players.get(0)).orElseThrow().updateChips(1501);
            assertThatThrownBy(() -> h.service.processRebuy(rebuy.getId(), players.get(0)))
                    .isInstanceOf(IllegalStateException.class);
        }

        @Test
        @DisplayName("while seated, the chips wait for the next hand and count towards the limit")
        void rebuyWhileSeated() {
            Tournament t = create(request(TournamentType.REBUY, 2, 9));
            List<UUID> ids = h.register(t, 2);
            h.service.startTournament(t.getId(), organiser);

            var reg = h.service.processRebuy(t.getId(), ids.get(0));
            assertThat(reg.getPendingChips()).isEqualTo(1500);
            assertThat(reg.getRebuysUsed()).isEqualTo(1);
            assertThat(t.getPrizePool()).isEqualTo(300);
            // 1500 on the table plus 1500 waiting is above the starting stack.
            assertThat(reg.canRebuy()).isFalse();
        }
    }
}
