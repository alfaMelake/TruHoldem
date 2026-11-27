package com.truholdem.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.truholdem.config.AppProperties;
import com.truholdem.config.TestSecurityConfig;
import com.truholdem.dto.CreateTournamentRequest;
import com.truholdem.exception.ResourceNotFoundException;
import com.truholdem.model.Tournament;
import com.truholdem.model.TournamentType;
import com.truholdem.security.JwtUtil;
import com.truholdem.service.GameAuthorizationService;
import com.truholdem.service.TournamentActor;
import com.truholdem.service.TournamentService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The tournament HTTP API as clients call it: paths, request validation, who the action is
 * for (always the signed-in account), and how the service's refusals reach the client.
 */
@WebMvcTest(TournamentController.class)
@ActiveProfiles("test")
@Import({ TestSecurityConfig.class, TournamentControllerTest.RealAppProperties.class })
@DisplayName("TournamentController (HTTP)")
class TournamentControllerTest {

    /** The JWT filter reads its settings while the slice starts; a real instance is all it needs. */
    @org.springframework.boot.test.context.TestConfiguration
    static class RealAppProperties {
        @org.springframework.context.annotation.Bean
        AppProperties appProperties() {
            return new AppProperties();
        }
    }

    private static final String BASE_URL = "/v1/tournaments";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private TournamentService tournamentService;

    @MockitoBean
    private GameAuthorizationService authorizationService;

    @MockitoBean
    private JwtUtil jwtUtil;

    private final UUID me = UUID.randomUUID();
    private Tournament tournament;
    private UUID tournamentId;

    @BeforeEach
    void setUp() throws Exception {
        tournamentId = UUID.randomUUID();
        tournament = Tournament.builder("Sunday Cup").type(TournamentType.FREEZEOUT).startingChips(1500)
                .players(2, 9).buyIn(100).createdBy(me, "alice").build();
        var idField = Tournament.class.getDeclaredField("id");
        idField.setAccessible(true);
        idField.set(tournament, tournamentId);

        when(authorizationService.getCurrentUserId()).thenReturn(Optional.of(me));
        when(authorizationService.getCurrentUsername()).thenReturn(Optional.of("alice"));
        when(authorizationService.isAdmin()).thenReturn(false);
        when(tournamentService.getTournament(tournamentId)).thenReturn(tournament);
    }

    private String json(Object body) throws Exception {
        return objectMapper.writeValueAsString(body);
    }

    @Nested
    @DisplayName("creating and editing")
    class Creating {

        @Test
        @DisplayName("creates a tournament for the signed-in account: 201 with its detail")
        void creates() throws Exception {
            when(tournamentService.createTournament(any(CreateTournamentRequest.class), any(TournamentActor.class)))
                    .thenReturn(tournament);

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON)
                            .content(json(CreateTournamentRequest.freezeout("Sunday Cup", 100, 27))))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.id").value(tournamentId.toString()))
                    .andExpect(jsonPath("$.name").value("Sunday Cup"))
                    .andExpect(jsonPath("$.payoutsFinal").value(false));

            ArgumentCaptor<TournamentActor> actor = ArgumentCaptor.forClass(TournamentActor.class);
            verify(tournamentService).createTournament(any(CreateTournamentRequest.class), actor.capture());
            assertThat(actor.getValue().userId()).isEqualTo(me);
            assertThat(actor.getValue().admin()).isFalse();
        }

        @Test
        @DisplayName("refuses an empty name, too few chips and more than nine seats: 400")
        void validates() throws Exception {
            Map<String, Object> noName = Map.of("name", "", "type", "FREEZEOUT", "startingChips", 1500,
                    "minPlayers", 2, "maxPlayers", 9, "buyIn", 100);
            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json(noName)))
                    .andExpect(status().isBadRequest());

            Map<String, Object> fewChips = Map.of("name", "Cup", "type", "FREEZEOUT", "startingChips", 50,
                    "minPlayers", 2, "maxPlayers", 9, "buyIn", 100);
            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json(fewChips)))
                    .andExpect(status().isBadRequest());

            Map<String, Object> tenSeats = Map.of("name", "Cup", "type", "SIT_AND_GO", "startingChips", 1500,
                    "minPlayers", 10, "maxPlayers", 10, "buyIn", 100, "seatsPerTable", 10);
            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json(tenSeats)))
                    .andExpect(status().isBadRequest());
        }

        @Test
        @DisplayName("edits a tournament before its start; a refusal for anyone else is a 403")
        void edits() throws Exception {
            mockMvc.perform(put(BASE_URL + "/{id}", tournamentId).contentType(MediaType.APPLICATION_JSON)
                            .content(json(CreateTournamentRequest.freezeout("Sunday Cup", 200, 27))))
                    .andExpect(status().isOk());
            verify(tournamentService).updateTournament(eq(tournamentId), any(CreateTournamentRequest.class),
                    any(TournamentActor.class));

            doThrow(new AccessDeniedException("Only the tournament's organiser or an administrator can do that"))
                    .when(tournamentService).updateTournament(eq(tournamentId), any(), any());
            mockMvc.perform(put(BASE_URL + "/{id}", tournamentId).contentType(MediaType.APPLICATION_JSON)
                            .content(json(CreateTournamentRequest.freezeout("Sunday Cup", 200, 27))))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    @DisplayName("reading")
    class Reading {

        @Test
        @DisplayName("lists tournaments by status")
        void lists() throws Exception {
            when(tournamentService.getTournamentsByStatus("open")).thenReturn(List.of(tournament));
            mockMvc.perform(get(BASE_URL).param("status", "open"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].name").value("Sunday Cup"));
        }

        @Test
        @DisplayName("returns a tournament's detail, with its state version; 404 for an unknown one")
        void detail() throws Exception {
            mockMvc.perform(get(BASE_URL + "/{id}", tournamentId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.stateVersion").value(0))
                    .andExpect(jsonPath("$.seatsPerTable").value(9));

            UUID unknown = UUID.randomUUID();
            when(tournamentService.getTournament(unknown)).thenThrow(new ResourceNotFoundException("Tournament not found"));
            mockMvc.perform(get(BASE_URL + "/{id}", unknown)).andExpect(status().isNotFound());
        }

        @Test
        @DisplayName("tells the signed-in player their own standing, and that the organiser may control it before the start")
        void me() throws Exception {
            mockMvc.perform(get(BASE_URL + "/{id}/me", tournamentId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.registered").value(false))
                    .andExpect(jsonPath("$.organiser").value(true))
                    .andExpect(jsonPath("$.canControl").value(true))
                    .andExpect(jsonPath("$.canRegister").value(true));
        }

        @Test
        @DisplayName("returns the signed-in player's tournament record")
        void history() throws Exception {
            when(tournamentService.getPlayerHistory(me)).thenReturn(
                    new TournamentService.PlayerTournamentHistory(1, 1, 1, 1, 1, 1.0, 680, 100, List.of()));
            mockMvc.perform(get(BASE_URL + "/history/me"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.wins").value(1))
                    .andExpect(jsonPath("$.totalPrizes").value(680));
        }
    }

    @Nested
    @DisplayName("registration")
    class Registration {

        @Test
        @DisplayName("registers the signed-in account, whatever the body says")
        void registersSelf() throws Exception {
            mockMvc.perform(post(BASE_URL + "/{id}/register", tournamentId)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"playerId\":\"" + UUID.randomUUID() + "\"}"))
                    .andExpect(status().isOk());
            verify(tournamentService).registerPlayer(tournamentId, me, "alice");
        }

        @Test
        @DisplayName("a refused registration (full, closed, already in) is a 409 with the reason")
        void refused() throws Exception {
            doThrow(new IllegalStateException("Tournament is full"))
                    .when(tournamentService).registerPlayer(tournamentId, me, "alice");
            mockMvc.perform(post(BASE_URL + "/{id}/register", tournamentId))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.message").value("Tournament is full"));
        }

        @Test
        @DisplayName("unregisters, joins and leaves the waiting list, and re-enters -- always as oneself")
        void selfService() throws Exception {
            mockMvc.perform(delete(BASE_URL + "/{id}/register", tournamentId)).andExpect(status().isNoContent());
            verify(tournamentService).unregisterPlayer(tournamentId, me);

            mockMvc.perform(post(BASE_URL + "/{id}/waitlist", tournamentId)).andExpect(status().isOk());
            verify(tournamentService).joinWaitlist(tournamentId, me, "alice");

            mockMvc.perform(delete(BASE_URL + "/{id}/waitlist", tournamentId)).andExpect(status().isNoContent());
            verify(tournamentService).leaveWaitlist(tournamentId, me);

            mockMvc.perform(post(BASE_URL + "/{id}/reenter", tournamentId)).andExpect(status().isOk());
            verify(tournamentService).reenter(tournamentId, me, "alice");
        }

        @Test
        @DisplayName("nobody can unregister somebody else")
        void notSomebodyElse() throws Exception {
            mockMvc.perform(delete(BASE_URL + "/{id}/register/{playerId}", tournamentId, UUID.randomUUID()))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    @DisplayName("control")
    class Control {

        @Test
        @DisplayName("start passes the signed-in account to the service, which decides")
        void start() throws Exception {
            mockMvc.perform(post(BASE_URL + "/{id}/start", tournamentId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(tournamentId.toString()));
            ArgumentCaptor<TournamentActor> actor = ArgumentCaptor.forClass(TournamentActor.class);
            verify(tournamentService).startTournament(eq(tournamentId), actor.capture());
            assertThat(actor.getValue().userId()).isEqualTo(me);
        }

        @Test
        @DisplayName("a start short of players is a 409; a pause by someone who may not is a 403")
        void refusals() throws Exception {
            doThrow(new IllegalStateException("Tournament cannot start: 1 of the 2 players needed are registered"))
                    .when(tournamentService).startTournament(eq(tournamentId), any(TournamentActor.class));
            mockMvc.perform(post(BASE_URL + "/{id}/start", tournamentId)).andExpect(status().isConflict());

            doThrow(new AccessDeniedException("Only an administrator can pause a running tournament"))
                    .when(tournamentService).pauseTournament(eq(tournamentId), any(TournamentActor.class));
            mockMvc.perform(post(BASE_URL + "/{id}/pause", tournamentId)).andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("cancel takes an optional reason")
        void cancel() throws Exception {
            mockMvc.perform(post(BASE_URL + "/{id}/cancel", tournamentId).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"reason\":\"Not enough interest\"}"))
                    .andExpect(status().isOk());
            verify(tournamentService).cancelTournament(eq(tournamentId), any(TournamentActor.class),
                    eq("Not enough interest"));
        }
    }
}
