package com.truholdem.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;

/** What a player is told when a settlement is refused. */
@DisplayName("Settlement errors, as the API answers them")
class SettlementErrorResponsesTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private final WebRequest request = new ServletWebRequest(new MockHttpServletRequest("POST", "/api/v1/poker/game/x/action"));

    @Test
    @DisplayName("a second settlement of the same hand is a conflict to retry, like any lost race for a table")
    void duplicateSettlementIsAConflict() {
        DataIntegrityViolationException duplicate = new DataIntegrityViolationException("could not execute batch",
                new RuntimeException("Unique index or primary key violation: \"PUBLIC.UK_HAND_SETTLEMENTS_GAME_HAND_INDEX_4\""));

        ResponseEntity<GlobalExceptionHandler.ErrorResponse> response = handler.handleDataIntegrity(duplicate, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().getMessage()).contains("try again");
    }

    @Test
    @DisplayName("any other broken constraint is a fault")
    void otherConstraintIsAFault() {
        DataIntegrityViolationException other = new DataIntegrityViolationException("could not execute",
                new RuntimeException("NULL not allowed for column \"NAME\""));

        assertThat(handler.handleDataIntegrity(other, request).getStatusCode())
                .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    @DisplayName("chips that would not add up: the player is told nothing changed, and not the details")
    void accountingFailure() {
        ChipAccountingException refused = new ChipAccountingException(UUID.randomUUID(), "settling hand 3",
                List.of("the pot holds 37 but the seats put in 30"));

        ResponseEntity<GlobalExceptionHandler.ErrorResponse> response = handler.handleChipAccounting(refused, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody().getMessage()).contains("nothing was changed").doesNotContain("37");
    }
}
