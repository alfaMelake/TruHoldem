import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of, throwError } from 'rxjs';

import { AdminSettlementsComponent } from './admin-settlements.component';
import { AdminSettlementDetailComponent } from './admin-settlement-detail.component';
import { AdminSettlementService } from '../services/admin-settlement.service';
import { AdminCashService } from '../services/admin-cash.service';
import { previewSettlement, previewSettlements } from '../dev/admin-preview/admin-preview-settlements';

describe('Admin settlement records', () => {
  let api: { list: jest.Mock; get: jest.Mock };

  const all = (fixture: ComponentFixture<unknown>, cy: string) =>
    Array.from((fixture.nativeElement as HTMLElement).querySelectorAll<HTMLElement>(`[data-cy="${cy}"]`));
  const one = (fixture: ComponentFixture<unknown>, cy: string) =>
    (fixture.nativeElement as HTMLElement).querySelector<HTMLElement>(`[data-cy="${cy}"]`);
  const text = (node: Element | null) => node?.textContent?.replace(/\s+/g, ' ').trim() ?? '';

  beforeEach(() => {
    api = {
      list: jest.fn().mockReturnValue(of(previewSettlements(null, null))),
      get: jest.fn().mockImplementation((id: string) => {
        const record = previewSettlement(id);
        return record ? of(record) : throwError(() => ({ status: 404, error: { message: 'No such settlement record' } }));
      }),
    };
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: AdminSettlementService, useValue: api },
        { provide: AdminCashService, useValue: { handActions: jest.fn(() => of([])) } }],
    });
  });

  describe('the list', () => {
    function page() {
      const fixture = TestBed.createComponent(AdminSettlementsComponent);
      fixture.detectChanges();
      return fixture;
    }

    it('lists the newest hands, who won each, and which were run twice', () => {
      const fixture = page();

      expect(api.list).toHaveBeenCalledWith({ gameId: null, handNumber: null, limit: 100 });
      const rows = all(fixture, 'admin-settlement-row');
      expect(rows).toHaveLength(2);
      expect(text(rows[0])).toContain('London #2 · #42');
      expect(text(rows[0])).toContain('Abebe, Chaltu, Dawit');
      expect(rows[0].getAttribute('href')).toBe('/preview-settlement-1');
      expect(rows[0].querySelector('[data-cy="admin-settlement-run-twice"]')).not.toBeNull();
      expect(rows[1].querySelector('[data-cy="admin-settlement-run-twice"]')).toBeNull();
      expect(text(rows[1])).toContain('Once');
    });

    it('finds one table\'s hand', () => {
      const fixture = page();
      const component = fixture.componentInstance;

      component.gameId.set(' 5e683d40-c5e9-4bee-ac50-6d7e7f6971f2 ');
      component.handNumber.set(7);
      component.search();

      expect(api.list).toHaveBeenLastCalledWith({ gameId: '5e683d40-c5e9-4bee-ac50-6d7e7f6971f2', handNumber: 7, limit: 100 });
    });

    it('turns away what is not a table id without asking the server', () => {
      const fixture = page();
      api.list.mockClear();

      fixture.componentInstance.gameId.set('London #2');
      fixture.componentInstance.search();
      fixture.detectChanges();

      expect(api.list).not.toHaveBeenCalled();
      expect(text((fixture.nativeElement as HTMLElement).querySelector('[role="alert"]'))).toContain('A table id looks like');
    });

    it('says when nothing was found, and when the server could not be asked', () => {
      api.list.mockReturnValue(of([]));
      const empty = page();
      expect(text(one(empty, 'admin-settlements-empty'))).toBe('No settled hands found.');

      api.list.mockReturnValue(throwError(() => ({ status: 500, error: { message: 'Database down' } })));
      const failed = page();
      expect(text((failed.nativeElement as HTMLElement).querySelector('[role="alert"]'))).toContain('Database down');
    });
  });

  describe('one hand', () => {
    function page(id: string) {
      const fixture = TestBed.createComponent(AdminSettlementDetailComponent);
      fixture.componentRef.setInput('id', id);
      fixture.detectChanges();
      return fixture;
    }

    it('shows the whole record: every seat\'s cards, each pot by run, and the summary kept with it', () => {
      const fixture = page('preview-settlement-1');

      expect(api.get).toHaveBeenCalledWith('preview-settlement-1');
      expect(text(fixture.nativeElement.querySelector('h1'))).toBe('London #2 · hand #42');
      expect(all(fixture, 'settlement-pot')).toHaveLength(2);
      expect(all(fixture, 'settlement-payout')).toHaveLength(8);
      expect(all(fixture, 'settlement-seat')).toHaveLength(4);
      expect(text(one(fixture, 'admin-settlement-summary'))).toContain('Run it twice: run 1 9h 9d 9c 9s 5h');
    });

    it('says when there is no record with that id', () => {
      const fixture = page('nope');

      expect(one(fixture, 'settlement-view')).toBeNull();
      expect(text(fixture.nativeElement.querySelector('[role="alert"]'))).toBe('There is no settlement record with that id.');
    });
  });
});
