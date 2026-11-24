import { TestBed } from '@angular/core/testing';
import { UrlTree, ActivatedRouteSnapshot, convertToParamMap } from '@angular/router';
import { RouterTestingModule } from '@angular/router/testing';
import { gameGuard, replayGuard } from './game.guard';
import { AuthService } from '../services/auth.service';
import { OpenTablesService } from '../services/open-tables.service';

/** Whether the player has tables open from before, for the guard to send them back to. */
let savedTables = false;
let signedIn = true;

describe('Game Guards', () => {
  beforeEach(() => {
    signedIn = true;
    TestBed.configureTestingModule({
      imports: [RouterTestingModule],
      providers: [
        { provide: OpenTablesService, useValue: { hasSaved: () => savedTables } },
        { provide: AuthService, useValue: { isAuthenticated: () => signedIn } },
      ]
    });
  });

  it('should send anybody not signed in to sign in, whatever they came for', () => {
    signedIn = false;
    const game = { queryParamMap: convertToParamMap({ tableId: 't1' }) } as ActivatedRouteSnapshot;
    const replay = { paramMap: convertToParamMap({ handId: 'h1' }) } as ActivatedRouteSnapshot;

    for (const result of [
      TestBed.runInInjectionContext(() => gameGuard(game, {} as never)),
      TestBed.runInInjectionContext(() => replayGuard(replay, {} as never)),
    ]) {
      expect((result as UrlTree).toString()).toBe('/auth/login');
    }
  });

  describe('gameGuard', () => {
    function createRouteSnapshot(tableId: string | null): ActivatedRouteSnapshot {
      return {
        queryParamMap: convertToParamMap(tableId ? { tableId } : {})
      } as ActivatedRouteSnapshot;
    }

    it('should allow access when a table is named', () => {
      const route = createRouteSnapshot('550e8400-e29b-41d4-a716-446655440000');

      const result = TestBed.runInInjectionContext(() =>
        gameGuard(route, {} as never)
      );

      expect(result).toBe(true);
    });

    it('should redirect to the lobby when no table is named', () => {
      const route = createRouteSnapshot(null);

      const result = TestBed.runInInjectionContext(() =>
        gameGuard(route, {} as never)
      );

      expect(result instanceof UrlTree).toBe(true);
      expect((result as UrlTree).toString()).toBe('/lobby');
    });

    it('should redirect to the lobby for an empty tableId', () => {
      const route = createRouteSnapshot('');

      const result = TestBed.runInInjectionContext(() =>
        gameGuard(route, {} as never)
      );

      expect(result instanceof UrlTree).toBe(true);
      expect((result as UrlTree).toString()).toBe('/lobby');
    });

    it('should let a player with tables open from before back to them', () => {
      savedTables = true;
      try {
        const result = TestBed.runInInjectionContext(() =>
          gameGuard(createRouteSnapshot(null), {} as never)
        );
        expect(result).toBe(true);
      } finally {
        savedTables = false;
      }
    });
  });

  describe('replayGuard', () => {
    function createRouteSnapshot(handId: string | null): ActivatedRouteSnapshot {
      return {
        paramMap: convertToParamMap(handId ? { handId } : {})
      } as ActivatedRouteSnapshot;
    }

    it('should allow access when handId is provided', () => {
      const route = createRouteSnapshot('abc123');

      const result = TestBed.runInInjectionContext(() =>
        replayGuard(route, {} as never)
      );

      expect(result).toBe(true);
    });

    it('should redirect to history when handId is missing', () => {
      const route = createRouteSnapshot(null);

      const result = TestBed.runInInjectionContext(() =>
        replayGuard(route, {} as never)
      );

      expect(result instanceof UrlTree).toBe(true);
      expect((result as UrlTree).toString()).toBe('/history');
    });

    it('should redirect to history when handId is empty string', () => {
      const route = createRouteSnapshot('');

      const result = TestBed.runInInjectionContext(() =>
        replayGuard(route, {} as never)
      );

      expect(result instanceof UrlTree).toBe(true);
      expect((result as UrlTree).toString()).toBe('/history');
    });

    it('should allow access with UUID-style handId', () => {
      const route = createRouteSnapshot('550e8400-e29b-41d4-a716-446655440000');

      const result = TestBed.runInInjectionContext(() =>
        replayGuard(route, {} as never)
      );

      expect(result).toBe(true);
    });

    it('should allow access with numeric handId', () => {
      const route = createRouteSnapshot('12345');

      const result = TestBed.runInInjectionContext(() =>
        replayGuard(route, {} as never)
      );

      expect(result).toBe(true);
    });
  });
});
