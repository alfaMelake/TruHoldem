import { TestBed } from '@angular/core/testing';
import { UrlTree, ActivatedRouteSnapshot, convertToParamMap } from '@angular/router';
import { RouterTestingModule } from '@angular/router/testing';
import { gameGuard, replayGuard } from './game.guard';
import { OpenTablesService } from '../services/open-tables.service';

/** Whether the player has tables open from before, for the guard to send them back to. */
let savedTables = false;

describe('Game Guards', () => {
  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [RouterTestingModule],
      providers: [{ provide: OpenTablesService, useValue: { hasSaved: () => savedTables } }]
    });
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

    it('should redirect to the poker room when no table is named', () => {
      const route = createRouteSnapshot(null);

      const result = TestBed.runInInjectionContext(() =>
        gameGuard(route, {} as never)
      );

      expect(result instanceof UrlTree).toBe(true);
      expect((result as UrlTree).toString()).toBe('/tables');
    });

    it('should redirect to the poker room for an empty tableId', () => {
      const route = createRouteSnapshot('');

      const result = TestBed.runInInjectionContext(() =>
        gameGuard(route, {} as never)
      );

      expect(result instanceof UrlTree).toBe(true);
      expect((result as UrlTree).toString()).toBe('/tables');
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
