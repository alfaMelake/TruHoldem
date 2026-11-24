package com.truholdem.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import com.truholdem.config.TestConfig;
import com.truholdem.config.TestSecurityConfig;
import com.truholdem.controller.TableController;
import com.truholdem.dto.TableSummaryDto;
import com.truholdem.model.Game;
import com.truholdem.model.HandHistory;
import com.truholdem.repository.HandHistoryRepository;
import com.truholdem.service.HandHistoryService;
import com.truholdem.service.PokerGameService;

/**
 * The lobby's average pots, worked out from the hands really saved. Its own database, and
 * the real hand history service rather than the stand-in the other tests share.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({ TestConfig.class, TestSecurityConfig.class })
@TestPropertySource(properties = {
        "app.lobby.seed=true",
        "spring.datasource.url=jdbc:h2:mem:truholdem_average_pot;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;"
                + "DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=VALUE",
})
@DisplayName("Average pots in the lobby")
class AveragePotIntegrationTest {

    @Autowired
    private PokerGameService pokerGameService;

    @Autowired
    private HandHistoryRepository handHistoryRepository;

    private void playHand(UUID table, int pot, LocalDateTime when) {
        HandHistory hand = new HandHistory();
        hand.setGameId(table);
        hand.setHandNumber(1);
        hand.setPlayedAt(when);
        hand.setFinalPot(pot);
        handHistoryRepository.save(hand);
    }

    @Test
    @DisplayName("each table has the average of its own last hour's hands, and none without any")
    void averagesTheLastHour() {
        List<Game> lobby = pokerGameService.listTables();
        UUID busy = lobby.get(0).getId();
        UUID quiet = lobby.get(1).getId();
        UUID idle = lobby.get(2).getId();
        LocalDateTime now = LocalDateTime.now();
        playHand(busy, 100, now.minusMinutes(50));
        playHand(busy, 201, now.minusMinutes(1));
        playHand(busy, 90_000, now.minusHours(2));
        playHand(quiet, 60, now.minusMinutes(30));
        playHand(idle, 700, now.minusHours(2));
        playHand(UUID.randomUUID(), 5_000, now);

        HandHistoryService hands = new HandHistoryService(handHistoryRepository);
        List<TableSummaryDto> listed = new TableController(pokerGameService, null, null, hands).listTables().getBody();

        assertThat(listed).extracting(TableSummaryDto::getId).containsExactlyElementsOf(lobby.stream().map(Game::getId).toList());
        // 150.5, to the nearest chip.
        assertThat(listed).extracting(TableSummaryDto::getAveragePot).containsExactly(151, 60, 0, 0, 0, 0);
    }
}
