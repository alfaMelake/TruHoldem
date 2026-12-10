/**
 * The wallet as administrators see it. Mirrors the backend AdminWalletDto. Every amount is in
 * santim (100 to the birr); dates are ISO strings.
 */

import { DepositStatus, PaymentMethod, WithdrawalStatus } from './wallet';

export interface AdminRequestEvent {
  from: string | null;
  to: string;
  actorName: string | null;
  actorRole: string;
  note: string | null;
  at: string;
}

export interface AdminEvidence {
  id: string;
  fileName: string;
  contentType: string;
  sizeBytes: number;
  at: string;
}

/** A player's money: spendable, held for withdrawals, waiting deposits, at tables. */
export interface AdminPlayerWallet {
  userId: string;
  username: string;
  active: boolean;
  available: number;
  held: number;
  pendingDeposits: number;
  atTables: number;
  approvedDeposits: number;
  paidWithdrawals: number;
}

export interface AdminDepositRow {
  id: string;
  reference: string;
  userId: string;
  username: string;
  method: PaymentMethod;
  amount: number;
  providerReference: string;
  status: DepositStatus;
  createdAt: string;
  decidedBy: string | null;
  decidedAt: string | null;
  evidenceCount: number;
  /** Another request names the same payment reference. */
  referenceSeenElsewhere: boolean;
}

export interface AdminDepositDetail {
  deposit: AdminDepositRow;
  payerName: string | null;
  payerAccount: string | null;
  playerNote: string | null;
  decisionNote: string | null;
  internalNote: string | null;
  ledgerTransactionId: string | null;
  reversalTransactionId: string | null;
  /** Sent back with a decision: refused if the request changed meanwhile. */
  version: number;
  evidence: AdminEvidence[];
  sameReference: AdminDepositRow[];
  events: AdminRequestEvent[];
  wallet: AdminPlayerWallet | null;
}

export interface AdminWithdrawalRow {
  id: string;
  reference: string;
  userId: string;
  username: string;
  method: PaymentMethod;
  amount: number;
  payeeName: string;
  payeeAccount: string;
  status: WithdrawalStatus;
  createdAt: string;
  updatedAt: string;
  lastActor: string | null;
  paymentReference: string | null;
}

export interface AdminWithdrawalDetail {
  withdrawal: AdminWithdrawalRow;
  playerNote: string | null;
  decisionNote: string | null;
  internalNote: string | null;
  approvedBy: string | null;
  approvedAt: string | null;
  processingBy: string | null;
  processingAt: string | null;
  completedBy: string | null;
  completedAt: string | null;
  closedBy: string | null;
  closedAt: string | null;
  holdTransactionId: string | null;
  releaseTransactionId: string | null;
  payoutTransactionId: string | null;
  version: number;
  events: AdminRequestEvent[];
  wallet: AdminPlayerWallet | null;
}

export interface QueueCount {
  count: number;
  amount: number;
}

/** How many requests wait in each status, and for how much. */
export interface WalletQueues {
  deposits: Record<string, QueueCount>;
  withdrawals: Record<string, QueueCount>;
}

export interface LedgerLeg {
  account: string;
  accountType: string;
  userId: string | null;
  tableId: string | null;
  amount: number;
}

export interface LedgerRow {
  id: string;
  kind: string;
  at: string;
  businessDate: string;
  userId: string | null;
  username: string | null;
  tableId: string | null;
  handNumber: number | null;
  depositId: string | null;
  withdrawalId: string | null;
  reversesId: string | null;
  adminName: string | null;
  providerReference: string | null;
  gameType: string | null;
  memo: string | null;
  legs: LedgerLeg[];
}

export interface AdminPage<T> {
  items: T[];
  page: number;
  size: number;
  total: number;
}

export interface ReconciliationIssue {
  check: string;
  subjectType: string | null;
  subjectId: string | null;
  expected: number | null;
  actual: number | null;
  detail: string | null;
}

export interface ReconciliationRun {
  id: string;
  trigger: string;
  triggeredBy: string | null;
  status: string;
  startedAt: string;
  finishedAt: string | null;
  checksRun: number;
  issuesFound: number;
  error: string | null;
  issues: ReconciliationIssue[];
}

export type SettingKind =
  | 'BOOLEAN' | 'OPTIONAL_BOOLEAN' | 'COUNT' | 'MONEY' | 'TEXT' | 'TELEBIRR_ACCOUNT' | 'CBE_ACCOUNT'
  | 'BIG_BLINDS' | 'TURN_SECONDS' | 'SECONDS';

export interface PlatformSetting {
  key: string;
  kind: SettingKind;
  /** As stored: money in santim. */
  value: string;
  defaultValue: string;
  description: string;
  /** For a setting that may be left empty: what the server uses meanwhile. */
  serverValue: string | null;
  updatedAt: string | null;
  updatedBy: string | null;
}

/** The platform's own accounts and what players and tables hold. */
export interface PlatformTotals {
  rake: number;
  adjustments: number;
  depositsReceived: number;
  withdrawalsPaid: number;
  playersAvailable: number;
  playersHeld: number;
  tablesEscrow: number;
}

/** A decision on a deposit or withdrawal. */
export interface AdminDecision {
  /** Shown to the player. */
  note?: string | null;
  /** For administrators only; an approval's says what was checked. */
  internalNote?: string | null;
  expectedVersion?: number | null;
}

export interface AdminCompletion {
  paymentReference: string;
  note?: string | null;
  internalNote?: string | null;
  expectedVersion?: number | null;
}

export interface AdminAdjustment {
  userId: string;
  direction: 'CREDIT' | 'DEBIT';
  /** Birr as written: "150" or "150.50". */
  amount: string;
  reason: string;
  clientKey: string;
}

export interface DepositSearch {
  status?: DepositStatus[];
  method?: PaymentMethod | null;
  userId?: string | null;
  q?: string | null;
  from?: string | null;
  to?: string | null;
  page?: number;
  size?: number;
}

export interface WithdrawalSearch {
  status?: WithdrawalStatus[];
  method?: PaymentMethod | null;
  userId?: string | null;
  q?: string | null;
  from?: string | null;
  to?: string | null;
  page?: number;
  size?: number;
}

export interface LedgerSearch {
  transactionId?: string | null;
  userId?: string | null;
  tableId?: string | null;
  hand?: number | null;
  kind?: string[];
  from?: string | null;
  to?: string | null;
  page?: number;
  size?: number;
}

/** The ledger's transaction kinds, as the backend names them. */
export const LEDGER_KINDS: readonly string[] = [
  'DEPOSIT', 'DEPOSIT_REVERSAL', 'WITHDRAWAL_HOLD', 'WITHDRAWAL_RELEASE', 'WITHDRAWAL_PAYOUT',
  'BUY_IN', 'REBUY', 'TOP_UP', 'CASH_OUT', 'RAKE', 'ADMIN_CREDIT', 'ADMIN_DEBIT', 'REVERSAL',
];
