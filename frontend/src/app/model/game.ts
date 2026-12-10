import { Card } from "./card";
import { Player } from "./player";

export type GamePhase = 'PRE_FLOP' | 'FLOP' | 'TURN' | 'RIVER' | 'SHOWDOWN';

export class Game {
	id?: string;
	currentPot: number;
	players: Player[];
	communityCards: Card[];
	phase: GamePhase | string;
	currentBet: number;
	currentPlayerIndex?: number;
	playerActions: Record<string, boolean>;
	playersWhoHaveNotActed?: Player[];
	
	
	smallBlind?: number;
	bigBlind?: number;
	dealerPosition?: number;
	
	
	winnerName?: string;
	winningHandDescription?: string;
	/**
	 * What the finished hand was worth to its winner.
	 *
	 * Sent separately from `currentPot`, which is zeroed the moment the pot is pushed --
	 * so by the time a result reaches the table there is nothing left there to read.
	 */
	winningAmount?: number;
	winnerIds?: string[];

	/**
	 * Which seat belongs to whoever asked for this state.
	 *
	 * Sent per-request by the server. Absent from the shared WebSocket broadcast, which
	 * has many recipients and so cannot name any one of them.
	 */
	viewerPlayerId?: string;

	/** How many seats the table has; every one of them is drawn, empty or not. */
	maxSeats?: number;
	
	
	isFinished?: boolean;
	handNumber?: number;

	/**
	 * What the table itself is doing, as opposed to what the hand is doing. RUNNING means
	 * a hand is live; WAITING means the table is between hands or short of players.
	 */
	tableStatus?: 'WAITING' | 'RUNNING' | 'CLOSED';
	
	
	minRaiseAmount?: number;
	lastRaiseAmount?: number;

	/**
	 * How long a seat at this table gets to act, in seconds.
	 *
	 * The full length of the turn timer bar. A property of the table rather than of the
	 * client, so every screen watching the same seat draws the same bar.
	 */
	turnSeconds?: number;

	/**
	 * How much of that the seat on the clock has left, as of the moment the server sent
	 * this state. Absent whenever nobody is being asked to act.
	 *
	 * The server counts the turn, not the client: each client used to start its own
	 * countdown when it happened to hear the action had moved, so the same turn watched
	 * on a phone and a laptop showed two different amounts of time left.
	 */
	turnSecondsRemaining?: number;

	/**
	 * The seat on the clock is deciding whether to straddle -- a blind raise to twice the
	 * bet, before the betting starts -- rather than how to bet. Straddles are blind, so
	 * meanwhile nobody is sent their own cards.
	 */
	straddleOpen?: boolean;

	/** What that seat would straddle to, as its whole bet; 0 when nobody is deciding. */
	straddleAmount?: number;

	/** How long a seat has to decide whether to straddle, in seconds. */
	straddleSeconds?: number;

	/**
	 * Moves on whenever the decision in front of the table changes. Sent back with an action
	 * so the server can refuse one chosen against a table that has since moved on.
	 */
	actionSequence?: number;

	/** The smallest total a raise (or a bet, on a new street) can be made to. */
	minRaiseTo?: number;

	/**
	 * The main pot and each side pot: as they stand during a hand, and as they were paid once
	 * it is settled (with who won what).
	 */
	pots?: PotView[];

	/** The table's name, e.g. "Sunday Cup · Table 2". */
	name?: string;

	/** The tournament this table belongs to; absent at a cash table. */
	tournamentId?: string | null;

	/** The big blind ante paid this hand; 0 when there is none. */
	ante?: number;

	/**
	 * Tournament tables: the seat the button is on. With a dead button (the player who would
	 * have had it is gone) that seat is empty, `deadButton` is true and `dealerPosition` is
	 * the player who acts last before the blinds.
	 */
	buttonSeat?: number;
	deadButton?: boolean;

	/**
	 * The rabbit hunt: the board a hand that ended without a showdown would have had.
	 * Empty unless the hand is over and stopped short of the river.
	 */
	rabbitCards?: Card[];

	/**
	 * Nobody left in the hand can bet, so the cards are face up and the board is being
	 * dealt a street at a time. Nothing to act on meanwhile.
	 */
	runningOut?: boolean;

	/**
	 * Cash tables: the players all in are choosing to run the rest of the board once or
	 * twice. Nobody's cards are turned over and nothing is dealt until they have.
	 */
	runItDeciding?: boolean;

	/** Seconds left to choose, while `runItDeciding`. */
	runItSecondsRemaining?: number | null;

	/** How long the players have to choose, in seconds. */
	runItSeconds?: number;

	/** How many times the hand's board is run: 1, or 2 once every player all in agreed. */
	runCount?: number;

	/** Run twice: how many board cards both runs share (out before the runs began). */
	runItSharedCards?: number;

	/**
	 * Run twice: the second run's board, shared cards first, as far as it has been dealt.
	 * `communityCards` is the first run's. Empty when the board runs once.
	 */
	secondBoard?: Card[];

	/** PLAY (free chips) or REAL (every chip is a birr from the player's wallet). */
	moneyMode?: 'PLAY' | 'REAL';

	/** The mode the table changes to once its players have left; absent when none is waiting. */
	pendingMoneyMode?: 'PLAY' | 'REAL' | null;

	/** The table's buy-in range in chips: also a refill's, and the most a top-up reaches. */
	minBuyIn?: number;
	maxBuyIn?: number;

	/** Whether a new player may sit down: open, in service, not about to change mode. */
	takingNewPlayers?: boolean;

	constructor() {
		this.currentPot = 0;
		this.players = [];
		this.communityCards = [];
		this.phase = 'PRE_FLOP';
		this.currentBet = 0;
		this.playerActions = {};
		this.playersWhoHaveNotActed = [];
		this.smallBlind = 10;
		this.bigBlind = 20;
		this.minRaiseAmount = 20;
		this.isFinished = false;
		this.handNumber = 1;
	}

	
	getPhaseDisplayName(): string {
		const names: Record<string, string> = {
			'PRE_FLOP': 'Pre-Flop',
			'FLOP': 'Flop',
			'TURN': 'Turn',
			'RIVER': 'River',
			'SHOWDOWN': 'Showdown'
		};
		return names[this.phase] || this.phase;
	}

	
	hasFinished(): boolean {
		return this.isFinished || this.phase === 'SHOWDOWN';
	}

	
	getActivePlayersCount(): number {
		return this.players.filter(p => !p.folded).length;
	}

	
	getCurrentPlayer(): Player | undefined {
		if (this.currentPlayerIndex !== undefined && this.currentPlayerIndex < this.players.length) {
			return this.players[this.currentPlayerIndex];
		}
		return undefined;
	}

	
	isPlayerTurn(playerId: string): boolean {
		const currentPlayer = this.getCurrentPlayer();
		return currentPlayer?.id === playerId;
	}
}



/** One pot: the main pot first, then each side pot. */
export interface PotView {
	amount: number;
	/** The seats that can win it (or could, once the hand is settled). */
	eligiblePlayerIds: string[];
	/** Who was paid from it, and how much; empty until the hand is settled. */
	winners: { playerId: string; amount: number }[];
}
