package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;

import com.truholdem.dto.HandSettlementDto;
import com.truholdem.dto.HandSettlementSummaryDto;
import com.truholdem.model.Card;
import com.truholdem.model.Game;
import com.truholdem.model.HandHistory;
import com.truholdem.model.HandSettlement;
import com.truholdem.model.HandViewer;
import com.truholdem.model.Player;
import com.truholdem.model.RunItChoice;
import com.truholdem.model.RunItOutcome;
import com.truholdem.model.Suit;
import com.truholdem.model.Value;
import com.truholdem.repository.GameRepository;
import com.truholdem.repository.HandHistoryRepository;
import com.truholdem.repository.HandSettlementRepository;

/**
 * Reading settlement records: a player who was in the hand sees it as the table did, their own
 * cards and those shown, nobody else's; an administrator sees all of it.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Settlement records, read")
class SettlementRecordServiceTest {

    @Mock
    private HandSettlementRepository settlements;
    @Mock
    private HandHistoryRepository histories;
    @Mock
    private GameRepository games;

    private SettlementRecordService service;
    private Game game;
    private Player alice;
    private Player bob;
    private Player carol;
    private final UUID aliceUser = UUID.randomUUID();
    private HandSettlement record;
    private HandHistory history;

    @BeforeEach
    void setUp() {
        service = new SettlementRecordService(settlements, histories, games);
        game = new Game();
        game.setId(UUID.randomUUID());
        game.setName("London #2");
        game.setHandNumber(7);
        alice = player("Alice", 0, aliceUser, new Card(Suit.SPADES, Value.ACE), new Card(Suit.HEARTS, Value.ACE));
        bob = player("Bob", 1, UUID.randomUUID(), new Card(Suit.SPADES, Value.KING), new Card(Suit.HEARTS, Value.KING));
        carol = player("Carol", 2, UUID.randomUUID(), new Card(Suit.CLUBS, Value.TWO), new Card(Suit.DIAMONDS, Value.SEVEN));
        carol.setFolded(true);
        alice.setRunItChoice(RunItChoice.TWICE);
        bob.setRunItChoice(RunItChoice.TWICE);
        game.addPlayer(alice);
        game.addPlayer(bob);
        game.addPlayer(carol);

        // Alice wins run 1, Bob run 2; Carol folded her big blind.
        record = new HandSettlement(game, HandSettlement.Outcome.SHOWDOWN, Instant.now());
        record.setRunCount(2);
        record.setRunItOutcome(RunItOutcome.ALL_TWICE);
        record.getSeats().add(new HandSettlement.Seat(alice, 500, 0, 0, 510, true));
        record.getSeats().add(new HandSettlement.Seat(bob, 500, 0, 0, 510, true));
        record.getSeats().add(new HandSettlement.Seat(carol, 20, 0, 0, 0, false));
        record.getPots().add(new HandSettlement.PotRecord(0, 1020, 0, true, List.of(alice.getId(), bob.getId())));
        record.getPayouts().add(new HandSettlement.PayoutRecord(1, 0, alice.getId(), 510, "One Pair, Aces"));
        record.getPayouts().add(new HandSettlement.PayoutRecord(2, 0, bob.getId(), 510, "Three of a Kind, Kings"));
        record.getRuns().add(new HandSettlement.Run(1, List.of(new Card(Suit.CLUBS, Value.FOUR))));
        record.getRuns().add(new HandSettlement.Run(2, List.of(new Card(Suit.DIAMONDS, Value.KING))));
        record.setTotalInPot(1020);
        record.setTotalPaid(1020);

        history = new HandHistory(game);
        history.setId(UUID.randomUUID());
        List<Object[]> names = new java.util.ArrayList<>();
        names.add(new Object[] {game.getId(), "London #2"});
        lenient().when(games.findNamesByIdIn(any())).thenReturn(names);
    }

    private static Player player(String name, int seat, UUID user, Card... cards) {
        Player p = new Player(name, 0);
        p.setId(UUID.randomUUID());
        p.setSeatPosition(seat);
        p.setUserId(user);
        for (Card card : cards) {
            p.addCardToHand(card);
        }
        return p;
    }

    private static HandSettlementDto.SeatDto seat(HandSettlementDto dto, String name) {
        return dto.seats().stream().filter(s -> s.playerName().equals(name)).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("a player in the hand sees their own cards and those shown, nobody else's, and every pot run by run")
    void playerSeesWhatTheTableSaw() {
        when(histories.findById(history.getId())).thenReturn(Optional.of(history));
        when(settlements.findByGameIdAndHandNumber(game.getId(), 7)).thenReturn(Optional.of(record));

        HandSettlementDto dto = service.forHistory(history.getId(), new HandViewer(aliceUser, "Alice")).orElseThrow();

        assertThat(dto.tableName()).isEqualTo("London #2");
        assertThat(dto.runCount()).isEqualTo(2);
        assertThat(dto.runItOutcome()).isEqualTo("ALL_TWICE");
        assertThat(seat(dto, "Alice").holeCards()).isEqualTo("As Ah");
        assertThat(seat(dto, "Alice").mine()).isTrue();
        assertThat(seat(dto, "Bob").holeCards()).isEqualTo("Ks Kh");
        assertThat(seat(dto, "Bob").mine()).isFalse();
        assertThat(seat(dto, "Carol").holeCards()).isNull();
        assertThat(seat(dto, "Carol").runItChoice()).isNull();
        assertThat(seat(dto, "Alice").runItChoice()).isEqualTo("TWICE");
        HandSettlementDto.PotDto main = dto.pots().get(0);
        assertThat(main.eligible()).containsExactly("Alice", "Bob");
        assertThat(main.runShares()).containsExactly(new HandSettlementDto.RunShareDto(1, 510),
                new HandSettlementDto.RunShareDto(2, 510));
        assertThat(main.payouts()).extracting(HandSettlementDto.PayoutDto::run, HandSettlementDto.PayoutDto::playerName,
                        HandSettlementDto.PayoutDto::amount)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(1, "Alice", 510),
                        org.assertj.core.groups.Tuple.tuple(2, "Bob", 510));
        assertThat(dto.runs()).extracting(HandSettlementDto.RunDto::board).containsExactly("4c", "Kd");
    }

    @Test
    @DisplayName("somebody who was not in the hand is told nothing about it")
    void strangerSeesNothing() {
        when(histories.findById(history.getId())).thenReturn(Optional.of(history));

        assertThat(service.forHistory(history.getId(), new HandViewer(UUID.randomUUID(), "Mallory"))).isEmpty();
        verify(settlements, never()).findByGameIdAndHandNumber(any(), anyInt());
    }

    @Test
    @DisplayName("an administrator sees every seat's cards, the folded ones included")
    void adminSeesEverything() {
        when(settlements.findById(record.getId())).thenReturn(Optional.of(record));

        HandSettlementDto dto = service.detail(record.getId()).orElseThrow();

        assertThat(seat(dto, "Carol").holeCards()).isEqualTo("2c 7d");
        assertThat(seat(dto, "Bob").holeCards()).isEqualTo("Ks Kh");
        assertThat(dto.seats()).noneMatch(HandSettlementDto.SeatDto::mine);
    }

    @Test
    @DisplayName("lists one hand, one table's latest first, or the latest everywhere, at most 200")
    void lists() {
        when(settlements.findByGameIdAndHandNumber(game.getId(), 7)).thenReturn(Optional.of(record));
        when(settlements.findByGameIdOrderByHandNumberDesc(game.getId(), PageRequest.of(0, 20))).thenReturn(List.of(record));
        when(settlements.findAllByOrderBySettledAtDesc(PageRequest.of(0, SettlementRecordService.MAX_LISTED)))
                .thenReturn(List.of(record));

        List<HandSettlementSummaryDto> one = service.list(game.getId(), 7, 50);
        assertThat(one).singleElement().satisfies(line -> {
            assertThat(line.tableName()).isEqualTo("London #2");
            assertThat(line.players()).containsExactly("Alice", "Bob", "Carol");
            assertThat(line.winners()).containsExactlyInAnyOrder("Alice", "Bob");
            assertThat(line.runCount()).isEqualTo(2);
            assertThat(line.runItOutcome()).isEqualTo("ALL_TWICE");
        });
        assertThat(service.list(game.getId(), null, 20)).hasSize(1);
        assertThat(service.list(null, null, 10_000)).hasSize(1);
    }
}
