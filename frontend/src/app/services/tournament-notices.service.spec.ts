import { TestBed } from '@angular/core/testing';
import { Subject } from 'rxjs';

import { TournamentMessage } from '../model/tournament';
import { ErrorHandlerService } from './error-handler.service';
import { TournamentNoticesService, describeNotice } from './tournament-notices.service';
import { WebSocketService } from './websocket.service';

describe('TournamentNoticesService', () => {
  const notice = (type: string, data: Record<string, unknown> = {}): TournamentMessage =>
    ({ type, tournamentId: 't-1', data: { tournamentName: 'Sunday Cup', ...data } });

  describe('the words for each notice', () => {
    it('says where a moved player now sits, and calls out the final table', () => {
      expect(describeNotice(notice('MOVED', { fromTableNumber: 1, toTableNumber: 3, finalTable: false }))?.text)
        .toBe('Sunday Cup: you\'ve been moved from table 1 to table 3.');
      const final = describeNotice(notice('MOVED', { toTableNumber: 4, finalTable: true }));
      expect(final?.text).toContain('Final table');
      expect(final?.tone).toBe('success');
    });

    it('tells a busted player whether they can re-enter, or that their place comes later', () => {
      expect(describeNotice(notice('BUSTED', { canReenter: true }))?.text).toContain('You can re-enter');
      expect(describeNotice(notice('BUSTED', { canReenter: false, placePending: true }))?.text)
        .toContain('Your place is settled when late registration closes');
    });

    it('gives the result, with the prize when there is one', () => {
      expect(describeNotice(notice('YOUR_RESULT', { position: 2, prize: 1500 }))?.text)
        .toBe('You finished 2nd in Sunday Cup and won 1,500 chips.');
      expect(describeNotice(notice('YOUR_RESULT', { position: 9, prize: 0 }))?.tone).toBe('info');
      expect(describeNotice(notice('YOUR_RESULT', { disqualified: true }))?.text).toContain('disqualified');
    });

    it('passes on the reason for a cancellation or a disqualification', () => {
      expect(describeNotice(notice('TOURNAMENT_CANCELLED', { reason: 'Server maintenance' }))?.text)
        .toBe('Sunday Cup was cancelled: Server maintenance');
      expect(describeNotice(notice('DISQUALIFIED', { reason: 'Collusion' }))?.text).toContain('Collusion');
    });

    it('has nothing to say about a notice it does not know', () => {
      expect(describeNotice(notice('SOMETHING_NEW'))).toBeNull();
    });
  });

  it('shows each notice once, as a toast of its tone', () => {
    const notices = new Subject<TournamentMessage>();
    const toasts = { addInfo: jest.fn(), addSuccess: jest.fn(), addWarning: jest.fn() };
    TestBed.configureTestingModule({
      providers: [
        { provide: WebSocketService, useValue: { tournamentNotices$: notices } },
        { provide: ErrorHandlerService, useValue: toasts },
      ],
    });
    const service = TestBed.inject(TournamentNoticesService);
    service.start();
    service.start();

    notices.next(notice('REGISTERED'));
    notices.next(notice('REBUY_OFFERED', { secondsLeft: 30 }));
    notices.next(notice('SEATED', { tableNumber: 2 }));
    notices.next(notice('SOMETHING_NEW'));

    expect(toasts.addSuccess).toHaveBeenCalledTimes(1);
    expect(toasts.addWarning).toHaveBeenCalledWith('Out of chips in Sunday Cup: rebuy within 30s to stay in.');
    expect(toasts.addInfo).toHaveBeenCalledWith('You\'re seated at table 2 in Sunday Cup.');
    expect(toasts.addInfo).toHaveBeenCalledTimes(1);
  });
});
