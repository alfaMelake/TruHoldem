import { Component, OnInit, OnDestroy, inject, signal, computed } from '@angular/core';
import { NavigationEnd, Router, RouterModule } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { Subject, catchError, filter, map, of, startWith, takeUntil } from 'rxjs';
import { AuthService } from './services/auth.service';
import { SoundService } from './services/sound.service';
import { TournamentNoticesService } from './services/tournament-notices.service';
import { WalletService } from './services/wallet.service';
import { formatBirr } from './model/wallet';
import { NotificationComponent } from './shared/notification/notification.component';
import { BrandLogoComponent } from './shared/brand-logo/brand-logo.component';
import { IconComponent } from './shared/icon/icon.component';
import { LoadingScreenComponent } from './shared/loading-screen/loading-screen.component';
import { BRAND } from './shared/brand';

/**
 * Routes that take over everything under the header: a table's.
 *
 * The table is a fixed composition sized against the window, so the shell drops
 * its page padding and stops the page scrolling for these. Everything else keeps
 * the normal scrolling document.
 */
const IMMERSIVE_ROUTES = [
  /^\/game(\/|\?|$)/,
  /^\/tournaments\/[^/]+\/play(\/|\?|$)/,
  // The tournament table's preview, in development builds.
  /^\/dev\/tournament-table(\/|\?|$)/,
];

function isTablePage(url: string): boolean {
  return IMMERSIVE_ROUTES.some((route) => route.test(url));
}

@Component({
  selector: 'app-root',
  templateUrl: './app.component.html',
  styleUrls: ['./app.component.scss'],
  standalone: true,
  imports: [RouterModule, NotificationComponent, BrandLogoComponent, IconComponent, LoadingScreenComponent],
})
export class AppComponent implements OnInit, OnDestroy {
  private readonly soundService = inject(SoundService);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly tournamentNotices = inject(TournamentNoticesService);
  private readonly destroy$ = new Subject<void>();

  protected readonly wallet = inject(WalletService);
  /** Santim as birr, for the header's balance. */
  protected readonly birr = formatBirr;
  protected readonly brand = BRAND;

  title = BRAND.name;
  soundEnabled = true;

  /** The signed-in account's name, or null when nobody is signed in. */
  readonly username = signal<string | null>(null);

  /** The account is an administrator: the Admin link is shown. The server checks the role itself. */
  readonly isAdmin = signal(false);

  readonly accountMenuOpen = signal(false);
  readonly mobileNavOpen = signal(false);

  private readonly url = toSignal(
    this.router.events.pipe(
      filter((e): e is NavigationEnd => e instanceof NavigationEnd),
      map((e) => e.urlAfterRedirects),
      startWith(this.router.url)
    ),
    { initialValue: this.router.url }
  );

  readonly isImmersive = computed(() => isTablePage(this.url()));

  /** On the way to a table's page from any other. Going from table to table is that page's own. */
  readonly openingTable = computed(() => {
    const to = this.router.currentNavigation();
    return !!to && !this.isImmersive() && isTablePage((to.finalUrl ?? to.extractedUrl).toString());
  });

  /** Choosing a game, or a cash table. */
  readonly inPokerRoom = computed(() => /^\/(lobby|tables)(\/|\?|$)/.test(this.url()));

  /**
   * The phone footer: on the app's own pages for a signed-in player, and never at a
   * table -- the table needs every pixel of the screen -- nor on the sign-in pages. The
   * stylesheet keeps it to phones.
   */
  readonly showFooter = computed(
    () => !!this.username() && !this.isImmersive() && !/^\/auth(\/|\?|$)/.test(this.url())
  );

  ngOnInit(): void {
    this.soundService.settings$
      .pipe(takeUntil(this.destroy$))
      .subscribe((settings) => {
        this.soundEnabled = settings.enabled;
      });

    this.auth.currentUser$
      .pipe(takeUntil(this.destroy$))
      .subscribe((user) => {
        this.username.set(user?.username ?? null);
        this.isAdmin.set(!!user?.roles?.includes('ADMIN'));
      });

    // Moved, out, a rebuy on offer, a result: told wherever the player is.
    this.tournamentNotices.start();

    // A menu left open across a navigation would hang over the new page.
    this.router.events
      .pipe(
        filter((e) => e instanceof NavigationEnd),
        takeUntil(this.destroy$)
      )
      .subscribe(() => {
        this.accountMenuOpen.set(false);
        this.mobileNavOpen.set(false);
      });
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  toggleSound(): void {
    this.soundService.toggleSound();
    this.soundService.playClick();
  }

  toggleAccountMenu(): void {
    this.accountMenuOpen.update((open) => !open);
  }

  closeAccountMenu(): void {
    this.accountMenuOpen.set(false);
  }

  toggleMobileNav(): void {
    this.mobileNavOpen.update((open) => !open);
  }

  closeMobileNav(): void {
    this.mobileNavOpen.set(false);
  }

  /**
   * Signs out and goes back to the sign-in page.
   *
   * <p>A failed request still signs you out: the tokens are what this browser treats as
   * being signed in, so refusing to drop them because the server could not be reached
   * would leave somebody stuck signed in as an account they have asked to leave. The
   * auth service clears them and redirects on both paths, so the error is swallowed
   * here rather than surfaced as a sign-out that appears not to have worked.
   */
  logout(): void {
    this.closeAccountMenu();
    this.auth
      .logout()
      .pipe(catchError(() => of(null)), takeUntil(this.destroy$))
      .subscribe();
  }
}
