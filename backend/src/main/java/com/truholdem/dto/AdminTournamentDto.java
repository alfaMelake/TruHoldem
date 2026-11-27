package com.truholdem.dto;

import com.truholdem.model.AdminAuditRecord;
import com.truholdem.model.RegistrationStatus;
import com.truholdem.model.TournamentEventRecord;
import com.truholdem.model.TournamentStatus;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What the administration dashboard reads. */
public final class AdminTournamentDto {

    private AdminTournamentDto() {
    }

    /** Every tournament by where it stands, and how many there are of each. */
    public record Overview(Map<TournamentStatus, Long> counts,
                           List<TournamentSummaryResponse> scheduled,
                           List<TournamentSummaryResponse> inProgress,
                           List<TournamentSummaryResponse> completed,
                           List<TournamentSummaryResponse> cancelled) {
    }

    /** One tournament in full: its public detail plus everything an administrator manages. */
    public record Detail(TournamentDetailResponse tournament,
                         List<Entry> entries,
                         List<Waiting> waitlist,
                         List<Table> tables,
                         Integrity integrity,
                         List<Event> events,
                         List<Audit> audit) {
    }

    public record Entry(UUID entryId, UUID playerId, String playerName, int entryNumber, RegistrationStatus status,
                        int chips, int pendingChips, Integer tableNumber, Integer finishPosition, int prizeWon,
                        int prizeWithheld, int rebuysUsed, int addOnsUsed, int timeBankSeconds, Instant bustedAt,
                        String disqualifiedReason, Instant registeredAt) {
    }

    public record Waiting(UUID id, UUID playerId, String playerName, int position, Instant joinedAt) {
    }

    /** A table as it is now: its hand and every seat. */
    public record Table(UUID tableId, UUID gameId, int tableNumber, boolean finalTable, String tableStatus,
                        int handNumber, String phase, int pot, int buttonSeat, boolean deadButton,
                        int smallBlind, int bigBlind, int ante, List<Seat> seats) {
    }

    public record Seat(UUID playerId, String playerName, int seat, int chips, int bet, boolean folded,
                       boolean allIn, boolean sittingOut, boolean toAct, int timeBankSeconds, int consecutiveTimeouts) {
    }

    /**
     * Whether the tournament's books balance: every chip sold is somewhere, and the prizes
     * recorded are the pool (once complete), each place given once.
     */
    public record Integrity(long chipsExpected, long chipsAccountedFor, int prizePool, long prizesAwarded,
                            boolean fieldFinal, List<Integer> duplicatePlaces, List<Integer> missingPlaces,
                            boolean ok) {
    }

    public record Event(long sequence, String type, String data, Instant createdAt) {
        public static Event from(TournamentEventRecord r) {
            return new Event(r.getSequence(), r.getType(), r.getData(), r.getCreatedAt());
        }
    }

    public record Audit(UUID id, String actorName, String action, String targetType, UUID targetId,
                        UUID tournamentId, String reason, String details, Instant createdAt) {
        public static Audit from(AdminAuditRecord r) {
            return new Audit(r.getId(), r.getActorName(), r.getAction(), r.getTargetType(), r.getTargetId(),
                    r.getTournamentId(), r.getReason(), r.getDetails(), r.getCreatedAt());
        }
    }
}
