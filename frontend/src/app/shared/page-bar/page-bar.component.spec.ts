import { Location } from '@angular/common';
import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';

import { goUp } from './go-up';
import { PageBarComponent } from './page-bar.component';

@Component({
  standalone: true,
  imports: [PageBarComponent],
  template: `
    <app-page-bar [heading]="heading" [backLabel]="backLabel" (back)="backs = backs + 1">
      @if (!heading) { <input barMiddle class="box" /> }
      <button barEnd class="end">End</button>
    </app-page-bar>
  `,
})
class HostComponent {
  heading = 'Cash Games';
  backLabel = 'Back to the games';
  backs = 0;
}

describe('PageBarComponent', () => {
  const setup = (change: Partial<HostComponent> = {}) => {
    const fixture = TestBed.createComponent(HostComponent);
    Object.assign(fixture.componentInstance, change);
    fixture.detectChanges();
    return { host: fixture.componentInstance, el: fixture.nativeElement as HTMLElement };
  };

  it('says what the page is, and goes back', () => {
    const { host, el } = setup();

    expect(el.querySelector('h1')!.textContent).toBe('Cash Games');
    expect(el.querySelector('.is-end .end')).toBeTruthy();
    const back = el.querySelector('[data-cy="page-back-btn"]') as HTMLButtonElement;
    expect(back.getAttribute('aria-label')).toBe('Back to the games');
    back.click();
    expect(host.backs).toBe(1);
  });

  it('has no arrow where there is no way back', () => {
    expect(setup({ backLabel: '' }).el.querySelector('[data-cy="page-back-btn"]')).toBeNull();
  });

  it('gives its middle to something else', () => {
    const { el } = setup({ heading: '' });

    expect(el.querySelector('h1')).toBeNull();
    expect(el.querySelector('.bar-middle .box')).toBeTruthy();
  });
});

describe('goUp', () => {
  const back = jest.fn();
  const navigateByUrl = jest.fn();
  const location = { back } as unknown as Location;

  const arrivedFrom = (url: string | null, trigger = 'imperative', replaceUrl = false) =>
    ({
      navigateByUrl,
      lastSuccessfulNavigation: {
        trigger,
        extras: { replaceUrl },
        previousNavigation: url === null ? null : { finalUrl: { toString: () => url } },
      },
    }) as unknown as Router;

  beforeEach(() => jest.clearAllMocks());

  it('goes back when the page above is where the player came from', () => {
    goUp(arrivedFrom('/lobby'), location, '/lobby');

    expect(back).toHaveBeenCalled();
    expect(navigateByUrl).not.toHaveBeenCalled();
  });

  it('goes there when it is not', () => {
    goUp(arrivedFrom('/game?tableId=t1'), location, '/lobby');
    goUp(arrivedFrom(null), location, '/lobby');

    expect(back).not.toHaveBeenCalled();
    expect(navigateByUrl).toHaveBeenCalledTimes(2);
    expect(navigateByUrl).toHaveBeenCalledWith('/lobby', { replaceUrl: false });
  });

  it('trusts nothing about a page reached by the back button, or put in place of another', () => {
    goUp(arrivedFrom('/lobby', 'popstate'), location, '/lobby');
    goUp(arrivedFrom('/lobby', 'imperative', true), location, '/lobby', true);

    expect(back).not.toHaveBeenCalled();
    expect(navigateByUrl).toHaveBeenLastCalledWith('/lobby', { replaceUrl: true });
  });
});
