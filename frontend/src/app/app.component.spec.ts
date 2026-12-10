import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { BehaviorSubject, of, throwError } from 'rxjs';
import { AppComponent } from './app.component';
import { AuthService, User } from './services/auth.service';
import { SoundService, SoundSettings } from './services/sound.service';
import { TournamentNoticesService } from './services/tournament-notices.service';

describe('AppComponent', () => {
  let component: AppComponent;
  let fixture: ComponentFixture<AppComponent>;
  let soundServiceMock: Partial<SoundService>;
  let authServiceMock: Partial<AuthService>;
  let settingsSubject: BehaviorSubject<SoundSettings>;
  let currentUserSubject: BehaviorSubject<User | null>;
  let noticesMock: { start: jest.Mock };

  const signedInAs = (username: string): User => ({
    id: 'user-1',
    username,
    phoneNumber: '+251911234567',
    firstName: 'Test',
    lastName: 'Player',
    roles: ['USER'],
    totalGamesPlayed: 0,
    totalWinnings: 0
  });

  const createMockSoundSettings = (overrides: Partial<SoundSettings> = {}): SoundSettings => ({
    enabled: overrides.enabled ?? true,
    volume: overrides.volume ?? 0.5,
    effects: overrides.effects ?? {
      shuffle: true,
      cardDeal: true,
      flop: true,
      cardFlip: true,
      chips: true,
      check: true,
      call: true,
      raise: true,
      reraise: true,
      fold: true,
      allIn: true,
      win: true,
      lose: true,
      turn: true,
      timer: true,
      click: true
    }
  });

  beforeEach(async () => {
    settingsSubject = new BehaviorSubject<SoundSettings>(createMockSoundSettings());
    currentUserSubject = new BehaviorSubject<User | null>(null);

    noticesMock = { start: jest.fn() };

    soundServiceMock = {
      settings$: settingsSubject.asObservable(),
      toggleSound: jest.fn(),
      playClick: jest.fn()
    };

    // The real service reaches for HttpClient and starts a token refresh timer, neither
    // of which the nav bar is what this suite is about.
    authServiceMock = {
      currentUser$: currentUserSubject.asObservable(),
      logout: jest.fn(() => of({ message: 'ok' }))
    };

    await TestBed.configureTestingModule({
      imports: [AppComponent],
      providers: [
        provideRouter([]),
        // The header's wallet reads its balance over HTTP once somebody is signed in.
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: SoundService, useValue: soundServiceMock },
        { provide: AuthService, useValue: authServiceMock },
        { provide: TournamentNoticesService, useValue: noticesMock }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(AppComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  afterEach(() => {
    fixture.destroy();
    settingsSubject.complete();
    currentUserSubject.complete();
  });

  describe('Initialization', () => {
    it('should create the app', () => {
      expect(component).toBeTruthy();
    });

    it('should have title "TruHoldem"', () => {
      expect(component.title).toBe('TruHoldem');
    });

    it('should start with sound enabled', () => {
      expect(component.soundEnabled).toBe(true);
    });
  });

  describe('Sound Service Subscription', () => {
    it('should update soundEnabled when sound settings change', fakeAsync(() => {
      settingsSubject.next(createMockSoundSettings({ enabled: false }));
      tick();

      expect(component.soundEnabled).toBe(false);
    }));

    it('should track sound enabled state', fakeAsync(() => {
      settingsSubject.next(createMockSoundSettings({ enabled: true, volume: 1 }));
      tick();
      expect(component.soundEnabled).toBe(true);

      settingsSubject.next(createMockSoundSettings({ enabled: false, volume: 0 }));
      tick();
      expect(component.soundEnabled).toBe(false);
    }));

    it('should stop tracking settings once destroyed', fakeAsync(() => {
      fixture.destroy();

      settingsSubject.next(createMockSoundSettings({ enabled: false }));
      tick();

      expect(component.soundEnabled).toBe(true);
    }));
  });

  describe('toggleSound', () => {
    it('should call soundService.toggleSound', () => {
      component.toggleSound();
      expect(soundServiceMock.toggleSound).toHaveBeenCalled();
    });

    it('should play click sound', () => {
      component.toggleSound();
      expect(soundServiceMock.playClick).toHaveBeenCalled();
    });

    it('should call toggle and click in order', () => {
      const callOrder: string[] = [];
      (soundServiceMock.toggleSound as jest.Mock).mockImplementation(() => {
        callOrder.push('toggle');
      });
      (soundServiceMock.playClick as jest.Mock).mockImplementation(() => {
        callOrder.push('click');
      });

      component.toggleSound();

      expect(callOrder).toEqual(['toggle', 'click']);
    });
  });

  describe('signed-in account', () => {
    it('shows a sign-in link when nobody is signed in', () => {
      const nav: HTMLElement = fixture.nativeElement;

      expect(nav.querySelector('[data-cy=login-link]')).toBeTruthy();
      expect(nav.querySelector('[data-cy=logout-btn]')).toBeNull();
    });

    // Sign-out now lives in the account menu rather than directly in the bar, so
    // it exists only once that menu is open.
    it('names the signed-in account and offers a way out', () => {
      currentUserSubject.next(signedInAs('tame'));
      fixture.detectChanges();

      const nav: HTMLElement = fixture.nativeElement;
      expect(nav.querySelector('[data-cy=nav-username]')?.textContent?.trim()).toBe('tame');
      expect(nav.querySelector('[data-cy=login-link]')).toBeNull();

      component.toggleAccountMenu();
      fixture.detectChanges();
      expect(nav.querySelector('[data-cy=logout-btn]')).toBeTruthy();
    });

    it('starts showing the player their tournament notices', () => {
      expect(noticesMock.start).toHaveBeenCalledTimes(1);
    });

    it('offers the administration area to administrators only', () => {
      currentUserSubject.next(signedInAs('tame'));
      component.toggleAccountMenu();
      fixture.detectChanges();
      const nav: HTMLElement = fixture.nativeElement;
      expect(nav.querySelector('[data-cy=account-admin]')).toBeNull();
      expect(nav.querySelector('[data-cy=account-tournament-history]')).toBeTruthy();

      currentUserSubject.next({ ...signedInAs('boss'), roles: ['USER', 'ADMIN'] });
      fixture.detectChanges();
      expect(nav.querySelector('[data-cy=account-admin]')).toBeTruthy();
    });

    it('signs out when the button is pressed', () => {
      currentUserSubject.next(signedInAs('tame'));
      component.toggleAccountMenu();
      fixture.detectChanges();

      const button: HTMLButtonElement | null =
        fixture.nativeElement.querySelector('[data-cy=logout-btn]');
      button?.click();

      expect(authServiceMock.logout).toHaveBeenCalled();
    });

    it('still signs out when the server refuses the request', () => {
      // The tokens in this browser are what "signed in" means, so a sign-out that the
      // server could not be reached for must not leave somebody stuck signed in.
      (authServiceMock.logout as jest.Mock).mockReturnValue(
        throwError(() => new Error('offline'))
      );
      currentUserSubject.next(signedInAs('tame'));
      fixture.detectChanges();

      expect(() => component.logout()).not.toThrow();
      expect(authServiceMock.logout).toHaveBeenCalled();
    });
  });

  describe('header', () => {
    const header = () => fixture.nativeElement.querySelector('.app-header') as HTMLElement | null;

    it('has the logo, by the brand\'s name', () => {
      const home = header()!.querySelector('a.brand') as HTMLAnchorElement;

      expect(home.getAttribute('aria-label')).toBe('TruHoldem home');
      expect(home.querySelector('app-brand-logo img')!.getAttribute('src')).toContain('truholdem-logo');
      expect(home.textContent!.trim()).toBe('');
    });

    it('is on a table\'s page too', async () => {
      const router = TestBed.inject(Router);
      router.resetConfig([{ path: 'game', children: [] }, { path: 'tournaments/:id/play', children: [] }]);

      for (const url of ['/game?tableId=t1', '/tournaments/t-1/play']) {
        await router.navigateByUrl(url);
        fixture.detectChanges();
        expect(component.isImmersive()).toBe(true);
        expect(header()).toBeTruthy();
      }
    });
  });

  describe('on the way to a table', () => {
    const loading = () => fixture.nativeElement.querySelector('[data-cy="loading-overlay"]') as HTMLElement | null;

    it('shows the loading screen until the table\'s page is there, and not from table to table', async () => {
      const router = TestBed.inject(Router);
      let arrive!: () => void;
      const wait = () => new Promise<boolean>(resolve => (arrive = () => resolve(true)));
      router.resetConfig([
        { path: 'tables', children: [] },
        { path: 'game', canActivate: [wait], runGuardsAndResolvers: 'always', children: [] },
      ]);
      await router.navigateByUrl('/tables');
      fixture.detectChanges();
      expect(loading()).toBeNull();

      const going = router.navigateByUrl('/game?tableId=t1');
      await new Promise(resolve => setTimeout(resolve));
      fixture.detectChanges();
      expect(loading()).toBeTruthy();

      arrive();
      await going;
      fixture.detectChanges();
      expect(loading()).toBeNull();

      const switching = router.navigateByUrl('/game?tableId=t2');
      await new Promise(resolve => setTimeout(resolve));
      fixture.detectChanges();
      expect(loading()).toBeNull();
      arrive();
      await switching;
    });
  });

  describe('phone menu', () => {
    it('leads to the choice of games, and marks it on the tables too', async () => {
      const router = TestBed.inject(Router);
      router.resetConfig([{ path: 'lobby', children: [] }, { path: 'tables', children: [] }, { path: 'tournaments', children: [] }]);
      const poker = async (url: string) => {
        await router.navigateByUrl(url);
        component.mobileNavOpen.set(true);
        fixture.detectChanges();
        return fixture.nativeElement.querySelector('[data-cy="mobile-nav-poker"]') as HTMLAnchorElement;
      };

      expect((await poker('/lobby')).getAttribute('href')).toBe('/lobby');
      expect((await poker('/lobby')).classList).toContain('is-active');
      expect((await poker('/tables?filters=open')).classList).toContain('is-active');
      expect((await poker('/tournaments')).classList).not.toContain('is-active');
    });
  });

  describe('phone footer', () => {
    const footer = () => fixture.nativeElement.querySelector('[data-cy="mobile-footer"]') as HTMLElement | null;

    const goTo = async (url: string) => {
      const router = TestBed.inject(Router);
      router.resetConfig([
        { path: 'tables', children: [] },
        { path: 'game', children: [] },
        { path: 'my-tables', children: [] },
        { path: 'auth/login', children: [] },
        { path: 'tournaments/:id/play', children: [] },
      ]);
      await router.navigateByUrl(url);
      fixture.detectChanges();
    };

    it('offers My Tables to a signed-in player, with hand history and settings still to come', async () => {
      currentUserSubject.next(signedInAs('tame'));
      await goTo('/tables');

      expect(footer()).toBeTruthy();
      const myTables = footer()!.querySelector('[data-cy="footer-my-tables"]') as HTMLAnchorElement;
      expect(myTables.getAttribute('href')).toBe('/my-tables');
      // Placeholders: there, but nothing to press yet, and not links to unfinished pages.
      const history = footer()!.querySelector('[data-cy="footer-history"]') as HTMLButtonElement;
      const settings = footer()!.querySelector('[data-cy="footer-settings"]') as HTMLButtonElement;
      expect(history.disabled).toBe(true);
      expect(settings.disabled).toBe(true);
      expect(history.tagName).toBe('BUTTON');
      expect(fixture.nativeElement.querySelector('.app-shell').classList).toContain('has-footer');
    });

    it('marks My Tables as the page on screen', async () => {
      currentUserSubject.next(signedInAs('tame'));
      await goTo('/my-tables');

      const myTables = footer()!.querySelector('[data-cy="footer-my-tables"]') as HTMLElement;
      expect(myTables.classList).toContain('is-active');
      expect(myTables.getAttribute('aria-current')).toBe('page');
    });

    it('is never drawn at a table', async () => {
      currentUserSubject.next(signedInAs('tame'));
      await goTo('/game?tableId=t1');
      expect(footer()).toBeNull();

      await goTo('/tournaments/t-1/play');
      expect(footer()).toBeNull();
    });

    it('is not drawn for somebody signed out, nor on the sign-in page', async () => {
      await goTo('/tables');
      expect(footer()).toBeNull();

      currentUserSubject.next(signedInAs('tame'));
      await goTo('/auth/login');
      expect(footer()).toBeNull();
    });
  });
});
