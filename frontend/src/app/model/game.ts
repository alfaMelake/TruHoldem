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

	/** The table's name, e.g. "Sunday Cup · Table 2". */
	name?: string;

	/** The tournament this table belongs to; absent at a cash table. */
	tournamentId?: string | null;

	/** The big blind ante paid this hand; 0 when there is none. */
	ante?: number;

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


