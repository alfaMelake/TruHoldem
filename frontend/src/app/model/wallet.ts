/**
 * The wallet as the server sends it. Every amount is in santim (100 to the birr); one table chip
 * is one birr. Mirrors the backend WalletDto.
 */

/** The player's money in its three states, and what they have at real-money tables. */
export interface WalletSummary {
  currency: string;
  /** Spendable now: at a real-money table, or withdrawn. */
  available: number;
  /** Set aside for withdrawals asked for and not yet paid or given back. */
  held: number;
  /** Deposits waiting for approval: not money yet. */
  pendingDeposits: number;
  /** Stacks and waiting top-ups at real-money tables. */
  atTables: number;
  pendingDepositCount: number;
  openWithdrawalCount: number;
}

export interface WalletTransaction {
  id: string;
  kind: string;
  at: string;
  /** What it did to the available balance: positive in, negative out. */
  availableChange: number;
  heldChange: number;
  /** The deposit or withdrawal reference, when it was one. */
  reference: string | null;
  tableId: string | null;
  handNumber: number | null;
  memo: string | null;
}

export interface WalletPage<T> {
  items: T[];
  page: number;
  size: number;
  total: number;
}

/** A way to deposit, with the platform's account to pay. */
export interface DepositMethod {
  method: PaymentMethod;
  label: string;
  account: string;
  accountName: string;
  min: number;
  /** 0 for no limit. */
  max: number;
}

export interface WithdrawalMethod {
  method: PaymentMethod;
  label: string;
  min: number;
  max: number;
}

export interface WalletMethods {
  deposit: DepositMethod[];
  withdrawal: WithdrawalMethod[];
  depositPendingLimit: number;
  withdrawalPendingLimit: number;
}

export type PaymentMethod = 'TELEBIRR' | 'CBE';

export type DepositStatus = 'PENDING' | 'APPROVED' | 'REJECTED' | 'CANCELLED' | 'REVERSED';
export type WithdrawalStatus = 'PENDING' | 'APPROVED' | 'PROCESSING' | 'COMPLETED' | 'REJECTED' | 'CANCELLED' | 'FAILED';

/** One step in a request's life. */
export interface RequestEvent {
  from: string | null;
  to: string;
  /** "You", or "TruHoldem" for the platform. */
  by: string;
  note: string | null;
  at: string;
}

export interface DepositRequest {
  id: string;
  reference: string;
  method: PaymentMethod;
  amount: number;
  providerReference: string;
  payerName: string | null;
  payerAccount: string | null;
  note: string | null;
  status: DepositStatus;
  decisionNote: string | null;
  createdAt: string;
  decidedAt: string | null;
  evidenceCount: number;
  events: RequestEvent[];
}

export interface WithdrawalRequest {
  id: string;
  reference: string;
  method: PaymentMethod;
  amount: number;
  payeeName: string;
  payeeAccount: string;
  note: string | null;
  status: WithdrawalStatus;
  decisionNote: string | null;
  paymentReference: string | null;
  createdAt: string;
  updatedAt: string;
  events: RequestEvent[];
}

/** What a player sends to ask for a deposit to be credited. Amounts are birr as written. */
export interface NewDeposit {
  method: PaymentMethod;
  amount: string;
  providerReference: string;
  payerName?: string | null;
  payerAccount: string;
  note?: string | null;
}

export interface NewWithdrawal {
  method: PaymentMethod;
  amount: string;
  payeeName: string;
  payeeAccount: string;
  note?: string | null;
}

/** Santim as birr with two decimals and thousands separators: 1234550 is "12,345.50". */
export function formatBirr(santim: number | null | undefined): string {
  if (santim === null || santim === undefined || Number.isNaN(santim)) return '—';
  const negative = santim < 0;
  const abs = Math.abs(Math.trunc(santim));
  const whole = Math.floor(abs / 100);
  const cents = String(abs % 100).padStart(2, '0');
  return `${negative ? '-' : ''}${whole.toLocaleString('en-US')}.${cents}`;
}

/** The whole chips (birr) an amount of santim pays for at a real-money table. */
export function wholeChips(santim: number): number {
  return Math.floor(santim / 100);
}
