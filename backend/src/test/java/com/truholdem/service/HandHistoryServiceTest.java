package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import com.truholdem.model.Card;
import com.truholdem.model.Game;
import com.truholdem.model.GamePhase;
import com.truholdem.model.HandHistory;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.Suit;
import com.truholdem.model.Value;
import com.truholdem.repository.HandHistoryRepository;

@ExtendWith(MockitoExtension.class)
@DisplayName("HandHistoryService Tests")
class HandHistoryServiceTest {

    @Mock
    private HandHistoryRepository handHistoryRepository;

    @InjectMocks
    private HandHistoryService handHistoryService;

    @Captor
    private ArgumentCaptor<HandHistory> handHistoryCaptor;

    private Game testGame;
    private Player player1;
    private Player player2;

    @BeforeEach
    void setUp() {
        testGame = new Game();
        testGame.setId(UUID.randomUUID());
        testGame.setHandNumber(1);
        testGame.setSmallBlind(10);
        testGame.setBigBlind(20);
        testGame.setDealerPosition(0);

        player1 = new Player("Alice", 1000);
        player1.setId(UUID.randomUUID());
        player1.setSeatPosition(0);
        player1.addCardToHand(new Card(Suit.HEARTS, Value.ACE));
        player1.addCardToHand(new Card(Suit.HEARTS, Value.KING));

        player2 = new Player("Bob", 1000);
        player2.setId(UUID.randomUUID());
        player2.setSeatPosition(1);
        player2.addCardToHand(new Card(Suit.SPADES, Value.QUEEN));
        player2.addCardToHand(new Card(Suit.SPADES, Value.JACK));

        testGame.addPlayer(player1);
        testGame.addPlayer(player2);
    }

    @Nested
    @DisplayName("Recording Tests")
    class RecordingTests {

        @Test
        @DisplayName("Should start recording a new hand")
        void shouldStartRecording() {
            
            handHistoryService.startRecording(testGame);

            
            handHistoryService.recordAction(
                    testGame.getId(), player1, PlayerAction.CALL, 20, GamePhase.PRE_FLOP);

            
            when(handHistoryRepository.save(any(HandHistory.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            handHistoryService.finishRecording(
                    testGame.getId(), "Alice", "Pair of Aces", 100);

            verify(handHistoryRepository).save(handHistoryCaptor.capture());
            HandHistory saved = handHistoryCaptor.getValue();

            assertThat(saved.getGameId()).isEqualTo(testGame.getId());
            assertThat(saved.getHandNumber()).isEqualTo(1);
            assertThat(saved.getSmallBlind()).isEqualTo(10);
            assertThat(saved.getBigBlind()).isEqualTo(20);
            assertThat(saved.getPlayers()).hasSize(2);
        }

        @Test
        @DisplayName("Should record player actions")
        void shouldRecordActions() {
            handHistoryService.startRecording(testGame);

            
            handHistoryService.recordAction(
                    testGame.getId(), player1, PlayerAction.RAISE, 60, GamePhase.PRE_FLOP);
            handHistoryService.recordAction(
                    testGame.getId(), player2, PlayerAction.CALL, 60, GamePhase.PRE_FLOP);
            handHistoryService.recordAction(
                    testGame.getId(), player1, PlayerAction.BET, 100, GamePhase.FLOP);

            when(handHistoryRepository.save(any(HandHistory.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            handHistoryService.finishRecording(
                    testGame.getId(), "Alice", "Two Pair", 220);

            verify(handHistoryRepository).save(handHistoryCaptor.capture());
            HandHistory saved = handHistoryCaptor.getValue();

            assertThat(saved.getActions()).hasSize(3);
            assertThat(saved.getActions().get(0).action()).isEqualTo("RAISE");
            assertThat(saved.getActions().get(0).amount()).isEqualTo(60);
            assertThat(saved.getActions().get(1).playerName()).isEqualTo("Bob");
            assertThat(saved.getActions().get(2).phase()).isEqualTo("FLOP");
        }

        @Test
        @DisplayName("Should record community cards")
        void shouldRecordCommunityCards() {
            handHistoryService.startRecording(testGame);

            List<Card> communityCards = Arrays.asList(
                    new Card(Suit.DIAMONDS, Value.TEN),
                    new Card(Suit.CLUBS, Value.NINE),
                    new Card(Suit.HEARTS, Value.EIGHT),
                    new Card(Suit.SPADES, Value.SEVEN),
                    new Card(Suit.DIAMONDS, Value.SIX));

            handHistoryService.recordCommunityCards(testGame.getId(), communityCards);

            when(handHistoryRepository.save(any(HandHistory.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            handHistoryService.finishRecording(
                    testGame.getId(), "Alice", "Straight", 500);

            verify(handHistoryRepository).save(handHistoryCaptor.capture());
            HandHistory saved = handHistoryCaptor.getValue();

            assertThat(saved.getBoard()).hasSize(5);
        }

        @Test
        @DisplayName("Should handle recording for non-existent game gracefully")
        void shouldHandleNonExistentGame() {
            UUID nonExistentId = UUID.randomUUID();

            
            assertThatCode(() -> handHistoryService.recordAction(
                    nonExistentId, player1, PlayerAction.FOLD, 0, GamePhase.PRE_FLOP)).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("Should finish recording with winner info")
        void shouldFinishRecordingWithWinnerInfo() {
            handHistoryService.startRecording(testGame);

            when(handHistoryRepository.save(any(HandHistory.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            handHistoryService.finishRecording(
                    testGame.getId(), "Alice", "Royal Flush", 10000);

            verify(handHistoryRepository).save(handHistoryCaptor.capture());
            HandHistory saved = handHistoryCaptor.getValue();

            assertThat(saved.getWinnerName()).isEqualTo("Alice");
            assertThat(saved.getWinningHandDescription()).isEqualTo("Royal Flush");
            assertThat(saved.getFinalPot()).isEqualTo(10000);
            assertThat(saved.getPlayedAt()).isNotNull();
        }
    }

    @Nested
    @DisplayName("Retrieval Tests")
    class RetrievalTests {

        @Test
        @DisplayName("Should get hand history by ID")
        void shouldGetHandHistoryById() {
            UUID historyId = UUID.randomUUID();
            HandHistory history = createTestHistory(historyId);

            when(handHistoryRepository.findById(historyId))
                    .thenReturn(Optional.of(history));

            Optional<HandHistory> result = handHistoryService.getHandHistory(historyId);

            assertThat(result).isPresent();
            assertThat(result.get().getId()).isEqualTo(historyId);
        }

        @Test
        @DisplayName("Should get all hands for a game")
        void shouldGetGameHistory() {
            UUID gameId = UUID.randomUUID();
            List<HandHistory> histories = Arrays.asList(
                    createTestHistory(UUID.randomUUID()),
                    createTestHistory(UUID.randomUUID()),
                    createTestHistory(UUID.randomUUID()));

            when(handHistoryRepository.findByGameIdOrderByHandNumberDesc(gameId))
                    .thenReturn(histories);

            List<HandHistory> result = handHistoryService.getGameHistory(gameId);

            assertThat(result).hasSize(3);
        }

        @Test
        @DisplayName("Should get paged game history")
        void shouldGetPagedGameHistory() {
            UUID gameId = UUID.randomUUID();
            Page<HandHistory> page = new PageImpl<>(
                    Collections.singletonList(createTestHistory(UUID.randomUUID())));

            when(handHistoryRepository.findByGameId(eq(gameId), any(PageRequest.class)))
                    .thenReturn(page);

            Page<HandHistory> result = handHistoryService.getGameHistory(gameId, 0, 10);

            assertThat(result.getTotalElements()).isEqualTo(1);
        }

        @Test
        @DisplayName("Should get recent hands")
        void shouldGetRecentHands() {
            List<HandHistory> recentHands = Arrays.asList(
                    createTestHistory(UUID.randomUUID()),
                    createTestHistory(UUID.randomUUID()));

            when(handHistoryRepository.findTop50ByOrderByPlayedAtDesc())
                    .thenReturn(recentHands);

            List<HandHistory> result = handHistoryService.getRecentHands();

            assertThat(result).hasSize(2);
        }

        @Test
        @DisplayName("Should get biggest pots")
        void shouldGetBiggestPots() {
            List<HandHistory> bigPots = Collections.singletonList(
                    createTestHistory(UUID.randomUUID()));

            when(handHistoryRepository.findTop10ByOrderByFinalPotDesc())
                    .thenReturn(bigPots);

            List<HandHistory> result = handHistoryService.getBiggestPots();

            assertThat(result).hasSize(1);
        }
    }

    @Nested
    @DisplayName("Average pot")
    class AveragePotTests {

        @Test
        @DisplayName("Should not ask the database about no tables")
        void shouldNotAskAboutNoTables() {
            assertThat(handHistoryService.getAveragePots(List.of())).isEmpty();

            verify(handHistoryRepository, never()).findAveragePots(any(), any());
        }
    }

    @Nested
    @DisplayName("Replay Tests")
    class ReplayTests {

        @Test
        @DisplayName("Should generate replay data")
        void shouldGenerateReplayData() {
            UUID historyId = UUID.randomUUID();
            HandHistory history = createTestHistoryWithActions(historyId);

            when(handHistoryRepository.findById(historyId))
                    .thenReturn(Optional.of(history));

            HandHistoryService.ReplayData result = handHistoryService.generateReplayData(historyId);

            assertThat(result).isNotNull();
            assertThat(result.handNumber()).isEqualTo(history.getHandNumber());
            assertThat(result.actions()).isNotEmpty();
        }

        @Test
        @DisplayName("Should return null for non-existent replay")
        void shouldReturnNullForNonExistentReplay() {
            UUID historyId = UUID.randomUUID();

            when(handHistoryRepository.findById(historyId))
                    .thenReturn(Optional.empty());

            HandHistoryService.ReplayData result = handHistoryService.generateReplayData(historyId);

            assertThat(result).isNull();
        }
    }

    @Nested
    @DisplayName("A hand run twice")
    class RunTwice {

        /** Alice wins run 1, Bob run 2, 1,000 each, recorded as the settlement records it. */
        private HandHistory playedTwice() {
            handHistoryService.startRecording(testGame);
            handHistoryService.recordRunCount(testGame.getId(), 2);
            handHistoryService.recordCommunityCards(testGame.getId(), List.of(
                    new Card(Suit.CLUBS, Value.TWO), new Card(Suit.DIAMONDS, Value.SEVEN), new Card(Suit.HEARTS, Value.NINE),
                    new Card(Suit.SPADES, Value.FOUR), new Card(Suit.CLUBS, Value.JACK)));
            handHistoryService.recordRunResults(testGame.getId(), List.of(
                    new Card(Suit.DIAMONDS, Value.KING), new Card(Suit.CLUBS, Value.THREE), new Card(Suit.HEARTS, Value.EIGHT),
                    new Card(Suit.DIAMONDS, Value.FIVE), new Card(Suit.CLUBS, Value.TEN)), List.of(
                    new HandHistory.ResultRecord(1, 0, player1.getId(), "Alice", 1000, "One Pair, Aces"),
                    new HandHistory.ResultRecord(2, 0, player2.getId(), "Bob", 1000, "Three of a Kind, Kings")));
            handHistoryService.recordPlayerResult(testGame.getId(), player1, 1000, 1000, true);
            handHistoryService.recordPlayerResult(testGame.getId(), player2, 1000, 1000, true);
            when(handHistoryRepository.save(any(HandHistory.class))).thenAnswer(inv -> inv.getArgument(0));
            handHistoryService.finishRecording(testGame.getId(), "Alice", "Run 1: One Pair, Aces", 2000);
            verify(handHistoryRepository).save(handHistoryCaptor.capture());
            HandHistory saved = handHistoryCaptor.getValue();
            saved.setId(UUID.randomUUID());
            return saved;
        }

        @Test
        @DisplayName("keeps both boards, run 1's as the board and run 2's apart, and who won what on each")
        void keepsBothBoards() {
            HandHistory saved = playedTwice();

            assertThat(saved.getRunoutCount()).isEqualTo(2);
            assertThat(saved.getBoard()).extracting(HandHistory.CardRecord::value)
                    .containsExactly("TWO", "SEVEN", "NINE", "FOUR", "JACK");
            assertThat(saved.getSecondBoard()).extracting(HandHistory.CardRecord::value)
                    .containsExactly("KING", "THREE", "EIGHT", "FIVE", "TEN");
            assertThat(saved.getResults()).extracting(HandHistory.ResultRecord::runNumber, HandHistory.ResultRecord::playerName,
                            HandHistory.ResultRecord::amount)
                    .containsExactly(org.assertj.core.groups.Tuple.tuple(1, "Alice", 1000),
                            org.assertj.core.groups.Tuple.tuple(2, "Bob", 1000));
        }

        @Test
        @DisplayName("shows both boards and each run's winners, and names every winner of the hand, not one")
        void showsEveryWinner() {
            HandHistory saved = playedTwice();
            com.truholdem.model.HandViewer alice = new com.truholdem.model.HandViewer(null, "Alice");

            com.truholdem.dto.HandHistoryDto hand = com.truholdem.dto.HandHistoryDto.of(saved, alice);
            assertThat(hand.runoutCount()).isEqualTo(2);
            assertThat(hand.secondBoard()).hasSize(5);
            assertThat(hand.results()).hasSize(2);

            com.truholdem.dto.HandSummaryDto line = com.truholdem.dto.HandSummaryDto.of(saved, alice);
            assertThat(line.runoutCount()).isEqualTo(2);
            assertThat(line.winners()).containsExactlyInAnyOrder(
                    new com.truholdem.dto.HandSummaryDto.Winner("Alice", 1000),
                    new com.truholdem.dto.HandSummaryDto.Winner("Bob", 1000));

            HandHistoryService.ReplayData replay = new HandHistoryService.ReplayData(saved);
            assertThat(replay.runoutCount()).isEqualTo(2);
            assertThat(replay.board()).first().isEqualTo("TWO of CLUBS");
            assertThat(replay.secondBoard()).containsExactly("KING of DIAMONDS", "THREE of CLUBS", "EIGHT of HEARTS",
                    "FIVE of DIAMONDS", "TEN of CLUBS");
            assertThat(replay.results()).containsExactly(
                    new HandHistoryService.ReplayResult(1, 0, "Alice", 1000, "One Pair, Aces"),
                    new HandHistoryService.ReplayResult(2, 0, "Bob", 1000, "Three of a Kind, Kings"));
        }

        @Test
        @DisplayName("a hand from before winners were kept still names its one winner")
        void olderHandNamesItsWinner() {
            HandHistory old = createTestHistory(UUID.randomUUID());
            old.setWinnerName("Alice");
            old.setFinalPot(300);

            assertThat(com.truholdem.dto.HandSummaryDto.winners(old))
                    .containsExactly(new com.truholdem.dto.HandSummaryDto.Winner("Alice", 300));
        }
    }

    
    private HandHistory createTestHistory(UUID id) {
        HandHistory history = new HandHistory();
        history.setId(id);
        history.setGameId(UUID.randomUUID());
        history.setHandNumber(1);
        history.setSmallBlind(10);
        history.setBigBlind(20);
        history.setPlayedAt(LocalDateTime.now());
        history.setWinnerName("TestWinner");
        history.setFinalPot(100);
        return history;
    }

    private HandHistory createTestHistoryWithActions(UUID id) {
        HandHistory history = createTestHistory(id);

        HandHistory.HandHistoryPlayer player = new HandHistory.HandHistoryPlayer();
        player.setPlayerId(UUID.randomUUID());
        player.setPlayerName("Alice");
        player.setStartingChips(1000);
        history.getPlayers().add(player);

        
        HandHistory.ActionRecord action = new HandHistory.ActionRecord(
                UUID.randomUUID(), 
                "Alice", 
                "RAISE", 
                60, 
                "PRE_FLOP", 
                LocalDateTime.now() 
        );
        history.getActions().add(action);

        return history;
    }
}
