import { Injectable, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { distinctUntilChanged, map, skip } from 'rxjs';

import { Card } from '../model/card';
import { AuthService } from './auth.service';

/** The most tables a player can have open at once, watching or seated. */
export const MAX_OPEN_TABLES = 6;

/** A table the player has open: one tab. */
export interface OpenTable {
  id: string;
  /** What the tab is called until the table has said its own name. */
  name: string;
  /**
   * Whether the player was last known to be seated there, rather than watching. What a
   * reload falls back on when the server cannot be asked which seats are theirs.
   */
  seated?: boolean;
}

/**
 * What a table's tab shows, as reported by the table itself. Every open table keeps
 * playing while another is on screen, and keeps its tab up to date as it does.
 */
export interface TableTabState {
  name: string;
  /** "25/50" */
  stakes: string;
  seated: boolean;
  /** The player's own two cards in the hand being played; empty when they hold none. */
  heroCards: Card[];
  /** The player is being asked to act here. */
  heroTurn: boolean;
  /** When the player's decision is due, by this browser's clock; null when nothing is. */
  turnEndsAt: number | null;
  /** The whole length of a turn, in seconds. */
  turnSeconds: number | null;
  /** The decision due is whether to straddle, on its own short clock drawn all in purple. */
  straddle: boolean;
  /** The player folded the hand being played here. */
  folded: boolean;
  /** Chat messages that arrived while the chat board was shut. */
  unreadChat: number;
}

/** Where the open tables are kept between visits, per account. */
const STORAGE_PREFIX = 'truholdem.open-tables.';

interface StoredTables {
  tables: OpenTable[];
  activeId: string | null;
}

/**
 * The tables a player has open, which one is on screen, and what each one's tab shows.
 *
 * <p>Only the list is kept here. Each table's game -- seats, cards, turns, chat -- belongs
 * to its own table view, which stays alive and connected for as long as its tab is open;
 * switching tabs changes which one is shown, never what any of them is doing.
 *
 * <p>The list is saved in the browser, so a refresh opens the player's tables again --
 * the ones they are seated at. Watching does not survive a reload: a table is not
 * reopened just because it was on screen before.
 */
@Injectable({ providedIn: 'root' })
export class OpenTablesService {
  private readonly auth = inject(AuthService);

  private readonly _tables = signal<OpenTable[]>([]);
  readonly tables = this._tables.asReadonly();

  private readonly _activeId = signal<string | null>(null);
  readonly activeId = this._activeId.asReadonly();

  private readonly _states = signal<ReadonlyMap<string, TableTabState>>(new Map());
  readonly states = this._states.asReadonly();

  readonly isFull = computed(() => this._tables().length >= MAX_OPEN_TABLES);
  readonly count = computed(() => this._tables().length);

  /**
   * Whether this page has put back the tables from before it loaded. Held in memory, so it
   * is false again after every reload -- which is exactly when it has to be done again.
   */
  private _restored = false;

  get restored(): boolean {
    return this._restored;
  }

  constructor() {
    // Signing out, or another account signing in on this page, starts from that account's
    // own tables: the last one's tabs -- their cards among them -- are not kept in memory
    // for whoever signs in next.
    this.auth.currentUser$
      .pipe(
        map(user => user?.username?.toLowerCase() ?? null),
        distinctUntilChanged(),
        skip(1),
        takeUntilDestroyed(),
      )
      .subscribe(() => this.forget());
  }

  /**
   * Puts back the tables this account had open before the page loaded: the ones it holds
   * a seat at, in the order they were in, and nothing it was only watching.
   *
   * @param seatedIds the tables the server says the player is seated at; null when it
   *   could not be asked, and each table's last-known seat stands in for its answer
   */
  restoreSeated(seatedIds: ReadonlySet<string> | null): void {
    const saved = this.read();
    const seated = (table: OpenTable) => (seatedIds ? seatedIds.has(table.id) : table.seated === true);
    const tables = (saved?.tables ?? [])
      .filter(t => t && typeof t.id === 'string' && t.id.length > 0)
      .filter(seated)
      .map(t => ({ ...t, seated: true }))
      .slice(0, MAX_OPEN_TABLES);
    this._tables.set(tables);
    const active = tables.some(t => t.id === saved?.activeId) ? saved!.activeId : tables[0]?.id ?? null;
    this._activeId.set(active);
    this._restored = true;
    this.save();
  }

  /** Whether this account has tables saved from before, to come back to. */
  hasSaved(): boolean {
    return (this.read()?.tables.length ?? 0) > 0;
  }

  /**
   * Opens a table and puts it on screen; a table already open is just put on screen.
   * Refused, with nothing closed to make room, when six are already open.
   */
  open(id: string, name = ''): 'opened' | 'shown' | 'full' {
    if (this._tables().some(t => t.id === id)) {
      this.activate(id);
      return 'shown';
    }
    if (this.isFull()) return 'full';
    this._tables.update(list => [...list, { id, name }]);
    this.activate(id);
    return 'opened';
  }

  activate(id: string): void {
    if (!this._tables().some(t => t.id === id)) return;
    this._activeId.set(id);
    this.save();
  }

  /** Closes a table's tab; the one beside it goes on screen if it was the active one. */
  close(id: string): void {
    const list = this._tables();
    const index = list.findIndex(t => t.id === id);
    if (index < 0) return;
    const remaining = list.filter(t => t.id !== id);
    this._tables.set(remaining);
    this._states.update(map => {
      const next = new Map(map);
      next.delete(id);
      return next;
    });
    if (this._activeId() === id) {
      this._activeId.set(remaining[Math.min(index, remaining.length - 1)]?.id ?? null);
    }
    this.save();
  }

  /** The next tab along, wrapping round; `step` is -1 for the previous one. */
  step(step: 1 | -1): void {
    const list = this._tables();
    if (list.length < 2) return;
    const index = list.findIndex(t => t.id === this._activeId());
    const next = list[(index + step + list.length) % list.length];
    this.activate(next.id);
  }

  /** A table reporting what its tab should show. */
  report(id: string, state: TableTabState): void {
    if (!this._tables().some(t => t.id === id)) return;
    this._states.update(map => new Map(map).set(id, state));
    // Remember the table's real name, so a restored tab is labelled before it loads, and
    // whether the player is seated there, for a reload that cannot reach the server.
    const table = this._tables().find(t => t.id === id);
    const name = state.name || table?.name || '';
    if (table && (table.name !== name || table.seated !== state.seated)) {
      this._tables.update(list => list.map(t => (t.id === id ? { ...t, name, seated: state.seated } : t)));
      this.save();
    }
  }

  /** Forgets every open table, as when the player signs out. */
  clear(): void {
    this._tables.set([]);
    this._activeId.set(null);
    this._states.set(new Map());
    this.save();
  }

  /** Drops what this page holds in memory, leaving what is saved for the account to come back to. */
  private forget(): void {
    this._tables.set([]);
    this._activeId.set(null);
    this._states.set(new Map());
    this._restored = false;
  }

  private key(): string | null {
    const user = this.auth.getCurrentUserValue()?.username;
    return user ? STORAGE_PREFIX + user.toLowerCase() : null;
  }

  private read(): StoredTables | null {
    const key = this.key();
    if (!key) return null;
    try {
      const raw = localStorage.getItem(key);
      if (!raw) return null;
      const parsed = JSON.parse(raw) as StoredTables;
      return Array.isArray(parsed?.tables) ? parsed : null;
    } catch {
      return null;
    }
  }

  private save(): void {
    const key = this.key();
    if (!key) return;
    try {
      const stored: StoredTables = { tables: this._tables(), activeId: this._activeId() };
      localStorage.setItem(key, JSON.stringify(stored));
    } catch {
      // Storage unavailable: the tables stay open for this visit, just not the next.
    }
  }
}
