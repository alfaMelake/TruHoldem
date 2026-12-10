import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of } from 'rxjs';

import { AdminSettingsComponent } from './admin-settings.component';
import { AdminWalletService } from '../services/admin-wallet.service';
import { PlatformSetting } from '../model/admin-wallet';

const SETTINGS: PlatformSetting[] = [
  { key: 'cash.real-money.enabled', kind: 'BOOLEAN', value: 'false', defaultValue: 'false', description: 'Real money.',
    serverValue: null, updatedAt: null, updatedBy: null },
  { key: 'cash.absent-seconds', kind: 'SECONDS', value: '', defaultValue: '', description: 'Held seat.',
    serverValue: '180', updatedAt: null, updatedBy: null },
  { key: 'cash.straddles', kind: 'OPTIONAL_BOOLEAN', value: '', defaultValue: '', description: 'Straddles.',
    serverValue: 'true', updatedAt: null, updatedBy: null },
  { key: 'wallet.deposit.min', kind: 'MONEY', value: '15050', defaultValue: '10000', description: 'Smallest deposit.',
    serverValue: null, updatedAt: '2026-12-09T09:00:00Z', updatedBy: 'boss' },
  { key: 'wallet.deposit.max', kind: 'MONEY', value: '0', defaultValue: '0', description: 'Largest deposit.',
    serverValue: null, updatedAt: null, updatedBy: null },
];

describe('AdminSettingsComponent', () => {
  let fixture: ComponentFixture<AdminSettingsComponent>;
  let api: { settings: jest.Mock; changeSetting: jest.Mock };

  beforeEach(async () => {
    api = { settings: jest.fn(() => of(SETTINGS)), changeSetting: jest.fn(() => of({ key: 'x', value: 'y' })) };
    await TestBed.configureTestingModule({
      imports: [AdminSettingsComponent],
      providers: [{ provide: AdminWalletService, useValue: api }],
    }).compileComponents();
    fixture = TestBed.createComponent(AdminSettingsComponent);
    fixture.detectChanges();
  });

  afterEach(() => fixture.destroy());

  const row = (key: string): HTMLElement => fixture.nativeElement.querySelector(`[data-cy="admin-setting-${key}"]`);

  it('shows money in birr, no limit as such, and the server’s value for an empty setting', () => {
    expect(row('wallet.deposit.min').textContent).toContain('150.50 birr');
    expect(row('wallet.deposit.min').textContent).toContain('by boss');
    expect(row('wallet.deposit.max').textContent).toContain('no limit');
    expect(row('cash.absent-seconds').textContent).toContain("server's value: 180");
    expect(row('cash.straddles').textContent).toContain("server's value: on");
    expect(fixture.nativeElement.textContent).toContain('Cash games');
    expect(fixture.nativeElement.textContent).toContain('Deposits');
  });

  it('edits money in birr and saves it with a reason', async () => {
    (row('wallet.deposit.min').querySelector('[data-cy="admin-setting-edit"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    await fixture.whenStable();
    const input = row('wallet.deposit.min').querySelector('[data-cy="admin-setting-input"]') as HTMLInputElement;
    expect(fixture.componentInstance.draft()).toBe('150.50');
    input.value = '200';
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    (row('wallet.deposit.min').querySelector('[data-cy="admin-setting-save"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    await fixture.whenStable();

    const dialog = fixture.nativeElement.querySelector('[data-cy="admin-confirm"]') as HTMLElement;
    expect(dialog.textContent).toContain('From 150.50 birr to 200 birr');
    const reason = dialog.querySelector('[data-cy="admin-confirm-reason"]') as HTMLTextAreaElement;
    reason.value = 'Fewer tiny deposits';
    reason.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    (dialog.querySelector('[data-cy="admin-confirm-btn"]') as HTMLButtonElement).click();
    expect(api.changeSetting).toHaveBeenCalledWith('wallet.deposit.min', '200', 'Fewer tiny deposits');
  });

  it('warns what switching real money on does before it is saved', () => {
    const component = fixture.componentInstance;
    expect(component.confirmMessage(SETTINGS[0], 'true')).toContain('Every buy-in will then need money in a wallet');
    expect(component.confirmMessage(SETTINGS[0], 'false')).toContain('free chips');
  });
});
