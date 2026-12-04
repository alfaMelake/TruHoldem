import { Card } from "./card";

export class Player {
	id: string;
	name: string;
	hand: Card[];
	/**
	 * How many cards this player holds, including ones the server withheld. `hand` is
	 * empty for opponents, so this is what tells the table how many backs to draw.
	 *
	 * Optional because not every payload carries it -- tournament seats and any older
	 * server omit it -- so callers fall back to the usual two.
	 */
	cardCount?: number;
	/** True when `hand` was sent because this player is showing down as a winner. */
	revealed?: boolean;
	/**
	 * Seated but not in the current hand: they sat down while it was already running and
	 * are dealt in from the next one. Distinct from having folded.
	 */
	sittingOut?: boolean;
	/**
	 * On the way out: they left while a hand was running, so their seat is folded out of
	 * it and is cleared away before the next one is dealt. They no longer count as a
	 * player at the table.
	 */
	leaving?: boolean;
	/**
	 * Which of this seat's cards the table can see, as bits (1 the first card, 2 the
	 * second). `hand` then holds just those cards, in order. 3 when the whole hand is
	 * public -- a showdown, or an all-in runout.
	 */
	shownCards?: number;
	/** Sitting out by choice: not dealt in until they press "I'm back". */
	away?: boolean;
	/** Seconds left to refill a busted seat before it is given up; absent otherwise. */
	refillSecondsRemaining?: number | null;
	/** Chips added during a hand, which join the stack when it ends. */
	pendingTopUp?: number;
	/** Tournament tables: seconds of time bank left, spent once the turn clock runs out. */
	timeBankSeconds?: number;
	/** Tournament tables: the turn clock ran out and this seat is on its time bank now. */
	usingTimeBank?: boolean;
	/** The owner's profile picture, if they have one. */
	avatarUrl?: string | null;
	/**
	 * Whether this seat may bet or raise now, rather than only call or fold. Decided by the
	 * server: a seat that has already acted and faces only a short all-in may not raise.
	 */
	canRaise?: boolean;
	/** Cash tables: not dealt in until the big blind reaches this seat, or it posts. */
	waitingForBigBlind?: boolean;
	/** The waiting seat has chosen to post and be dealt into the next hand. */
	postBlindNow?: boolean;
	/** Blinds this seat missed while sitting out, owed if it posts to come back early. */
	missedSmallBlind?: boolean;
	missedBigBlind?: boolean;
	/**
	 * Running it once or twice: ONCE or TWICE as answered, NO_ANSWER when the question closed
	 * without one, LEFT when the seat left while asked; while the choice is open, PENDING for a
	 * seat that has not answered and DECIDED for someone else's that has (the choice is blind).
	 * Absent when the seat was not asked.
	 */
	runItChoice?: 'ONCE' | 'TWICE' | 'NO_ANSWER' | 'LEFT' | 'PENDING' | 'DECIDED' | null;
	chips: number;
	betAmount: number;
	totalBetInRound: number;
	folded: boolean;
	isAllIn: boolean;
	hasActed: boolean;
	seatPosition: number;

	constructor() {
		this.id = '';
		this.name = '';
		this.hand = [];
		this.cardCount = 0;
		this.revealed = false;
		this.chips = 0;
		this.betAmount = 0;
		this.totalBetInRound = 0;
		this.folded = false;
		this.isAllIn = false;
		this.hasActed = false;
		this.seatPosition = 0;
	}

	
	canAct(): boolean {
		return !this.folded && !this.isAllIn && this.chips > 0;
	}

	/** A seat is labelled with its owner's account name. */
	getDisplayName(): string {
		return this.name || 'Anonymous';
	}

	
	getStatusText(): string {
		if (this.folded) return 'Folded';
		if (this.isAllIn) return 'All-In';
		if (this.chips === 0) return 'Out';
		return '';
	}
}