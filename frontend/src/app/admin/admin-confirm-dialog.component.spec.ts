import { ComponentFixture, TestBed } from '@angular/core/testing';

import { AdminConfirmDialogComponent, AdminConfirmation } from './admin-confirm-dialog.component';

describe('AdminConfirmDialogComponent', () => {
  let fixture: ComponentFixture<AdminConfirmDialogComponent>;
  let component: AdminConfirmDialogComponent;
  let confirmed: AdminConfirmation[];

  beforeEach(async () => {
    await TestBed.configureTestingModule({ imports: [AdminConfirmDialogComponent] }).compileComponents();
    fixture = TestBed.createComponent(AdminConfirmDialogComponent);
    component = fixture.componentInstance;
    fixture.componentRef.setInput('title', 'Disqualify Bob?');
    confirmed = [];
    component.confirmed.subscribe(c => confirmed.push(c));
    fixture.detectChanges();
  });

  const button = (): HTMLButtonElement => fixture.nativeElement.querySelector('[data-cy="admin-confirm-btn"]');

  it('will not go ahead without a reason when one is required', () => {
    expect(button().disabled).toBe(true);
    component.confirm();
    expect(confirmed).toEqual([]);

    component.reason.set('  Collusion  ');
    fixture.detectChanges();
    expect(button().disabled).toBe(false);
    component.confirm();
    expect(confirmed).toEqual([{ reason: 'Collusion', value: null }]);
  });

  it('goes ahead without one when it is optional', () => {
    fixture.componentRef.setInput('reasonRequired', false);
    fixture.detectChanges();
    component.confirm();
    expect(confirmed).toEqual([{ reason: '', value: null }]);
  });

  it('asks for a number too when told to, and wants it at least the minimum', () => {
    fixture.componentRef.setInput('valueLabel', 'Chips to move');
    fixture.componentRef.setInput('valueMin', 1);
    fixture.detectChanges();
    component.reason.set('Dealer error');
    component.value.set(0);
    expect(component.ready()).toBe(false);
    component.value.set(250);
    component.confirm();
    expect(confirmed).toEqual([{ reason: 'Dealer error', value: 250 }]);
  });

  it('cannot be sent twice while the first is on its way', () => {
    fixture.componentRef.setInput('reasonRequired', false);
    fixture.componentRef.setInput('busy', true);
    fixture.detectChanges();
    component.confirm();
    expect(confirmed).toEqual([]);
  });
});
