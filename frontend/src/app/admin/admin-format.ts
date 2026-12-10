import { HttpErrorResponse } from '@angular/common/http';

import { formatBirr } from '../model/wallet';
import { DownloadedFile } from '../services/admin-cash.service';

/** Santim as birr: 1234550 is "12,345.50". */
export const birr = formatBirr;

/** Santim as a plain number of birr, for charts. */
export function birrValue(santim: number): number {
  return santim / 100;
}

/** Whole chips with thousands separators. */
export function chips(n: number | null | undefined): string {
  if (n === null || n === undefined || Number.isNaN(n)) return '—';
  return Math.trunc(n).toLocaleString('en-US');
}

/** A count with thousands separators. */
export function count(n: number | null | undefined): string {
  return chips(n);
}

/** A share from 0 to 1 as a percentage. */
export function percent(share: number | null | undefined, digits = 0): string {
  if (share === null || share === undefined || Number.isNaN(share)) return '—';
  return `${(share * 100).toFixed(digits)}%`;
}

/** Basis points as a percentage: 700 is "7%", 725 is "7.25%". */
export function bpPercent(bp: number): string {
  return `${Number((bp / 100).toFixed(2))}%`;
}

/** The change from one figure to another as a signed percentage, or null when there was nothing before. */
export function change(now: number, before: number): number | null {
  if (!before) return null;
  return (now - before) / Math.abs(before);
}

/** "2026-12-09" moved by some days. Dates are calendar days: no time zone is involved. */
export function addDays(day: string, days: number): string {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(day)) return day;
  const [y, m, d] = day.split('-').map(Number);
  const date = new Date(Date.UTC(y, m - 1, d + days));
  return date.toISOString().slice(0, 10);
}

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

/** "2026-12-09" as "9 Dec". */
export function shortDay(day: string): string {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(day)) return day;
  const [, m, d] = day.split('-').map(Number);
  return `${d} ${MONTHS[m - 1] ?? ''}`;
}

/** This browser's calendar day, as a first guess before the server has said what day it is. */
export function localToday(): string {
  const now = new Date();
  return new Date(Date.UTC(now.getFullYear(), now.getMonth(), now.getDate())).toISOString().slice(0, 10);
}

/**
 * What the server said went wrong: its message, or its field errors joined, or the fallback.
 * The server's messages are written for administrators and safe to show as text.
 */
export function messageOf(error: unknown, otherwise: string): string {
  const body = (error as HttpErrorResponse | null)?.error as
    { message?: string; fieldErrors?: { message?: string }[] } | null | undefined;
  const fields = body?.fieldErrors?.map(f => f.message).filter(Boolean) ?? [];
  if (fields.length > 0) return fields.join(' ');
  if (typeof body?.message === 'string' && body.message.trim()) return body.message;
  return otherwise;
}

/** Saves a downloaded file through the browser's own download. */
export function saveFile(file: DownloadedFile): void {
  const url = URL.createObjectURL(file.blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = file.fileName;
  link.rel = 'noopener';
  document.body.appendChild(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
