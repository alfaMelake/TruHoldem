import { Component, inject } from '@angular/core';
import { Router, RouterModule } from '@angular/router';
import { AuthService } from '../services/auth.service';
import { BrandLogoComponent } from '../shared/brand-logo/brand-logo.component';
import { IconComponent } from '../shared/icon/icon.component';
import { BRAND } from '../shared/brand';

@Component({
  selector: 'app-home',
  standalone: true,
  imports: [RouterModule, BrandLogoComponent, IconComponent],
  template: `
    <div class="home" data-cy="home-page">
      <section class="hero">
        <h1 class="hero-title" data-cy="app-title">
          <app-brand-logo class="hero-logo" data-cy="logo" />
          <span class="sr-only">{{ brand.name }}</span>
        </h1>
        <p class="hero-tagline" data-cy="tagline">
          Real hands, real players, no-limit Texas Hold'em.
        </p>

        <div class="cta" data-cy="cta-section">
          @if (isLoggedIn) {
            <p class="welcome" data-cy="welcome-message">Welcome back, {{ currentUsername }}</p>
            <div class="cta-row" data-cy="action-buttons">
              <button class="btn-primary btn-lg" data-cy="new-game-btn" (click)="navigateToLobby()">
                <app-icon name="play" [size]="17" /> Play now
              </button>
              <button class="btn-secondary btn-lg" data-cy="leaderboard-btn" (click)="navigateToLeaderboard()">
                <app-icon name="trophy" [size]="17" /> Leaderboard
              </button>
              <button class="btn-secondary btn-lg" data-cy="history-btn" (click)="navigateToHistory()">
                <app-icon name="history" [size]="17" /> Hand history
              </button>
            </div>
          } @else {
            <div class="cta-row" data-cy="auth-buttons">
              <button class="btn-primary btn-lg" data-cy="login-btn" (click)="navigateToLogin()">
                Sign in
              </button>
              <button class="btn-secondary btn-lg" data-cy="register-btn" (click)="navigateToRegister()">
                Create account
              </button>
            </div>
            <button class="btn-link guest" data-cy="guest-play-btn" (click)="playAsGuest()">
              Browse the poker room first
              <app-icon name="chevron" [size]="14" />
            </button>
          }
        </div>
      </section>

      <section class="features" data-cy="features-section">
        <div class="feature" data-cy="feature-ai">
          <app-icon name="cards" [size]="22" />
          <h3>Live cash tables</h3>
          <p>Take a seat at any open table and play real hands against other people.</p>
        </div>
        <div class="feature" data-cy="feature-stats">
          <app-icon name="chart" [size]="22" />
          <h3>Track your game</h3>
          <p>Detailed statistics and full hand history to work out where the edge went.</p>
        </div>
        <div class="feature" data-cy="feature-compete">
          <app-icon name="trophy" [size]="22" />
          <h3>Compete</h3>
          <p>Climb the leaderboard, or enter a tournament and play it down to one seat.</p>
        </div>
        <div class="feature" data-cy="feature-replay">
          <app-icon name="history" [size]="22" />
          <h3>Replay any hand</h3>
          <p>Step back through a hand action by action and see how it actually played.</p>
        </div>
      </section>
    </div>
  `,
  styles: [
    `
      :host {
        display: block;
      }

      .home {
        max-width: 1100px;
        margin: 0 auto;
        padding: var(--space-10) var(--space-6) var(--space-12);
      }

      .hero {
        display: flex;
        flex-direction: column;
        align-items: center;
        text-align: center;
        padding-bottom: var(--space-12);
      }

      // Confident, not a billboard. The app is the product, not this page.
      .hero-title {
        margin-bottom: var(--space-2);
      }

      .hero-logo {
        width: min(78vw, 360px);
      }

      .hero-tagline {
        margin-top: var(--space-3);
        max-width: 44ch;
        color: var(--text-secondary);
        font-size: var(--text-lg);
      }

      .cta {
        display: flex;
        flex-direction: column;
        align-items: center;
        gap: var(--space-4);
        margin-top: var(--space-8);
      }

      .welcome {
        color: var(--text-muted);
        font-size: var(--text-base);
      }

      .cta-row {
        display: flex;
        flex-wrap: wrap;
        justify-content: center;
        gap: var(--space-3);
      }

      .guest {
        display: inline-flex;
        align-items: center;
        gap: var(--space-1);
        color: var(--text-secondary);

        &:hover {
          color: var(--accent);
        }
      }

      .features {
        display: grid;
        grid-template-columns: repeat(auto-fit, minmax(230px, 1fr));
        gap: var(--space-4);
      }

      .feature {
        padding: var(--space-5);
        background: var(--bg-surface);
        border: 1px solid var(--border-subtle);
        border-radius: var(--radius-lg);
        transition:
          border-color var(--duration-base) var(--ease-out),
          transform var(--duration-base) var(--ease-out);

        &:hover {
          transform: translateY(-2px);
          border-color: var(--border-muted);
        }

        app-icon {
          color: var(--accent);
        }

        h3 {
          margin: var(--space-3) 0 var(--space-2);
          font-size: var(--text-md);
        }

        p {
          color: var(--text-muted);
          font-size: var(--text-base);
          line-height: 1.55;
        }
      }

      @media (width <= 640px) {
        .home {
          padding: var(--space-6) var(--space-4) var(--space-10);
        }

        .hero {
          padding-bottom: var(--space-8);
        }

        .hero-title {
          font-size: var(--text-2xl);
        }

        .hero-tagline {
          font-size: var(--text-md);
        }

        .cta-row {
          width: 100%;
          flex-direction: column;

          .btn-primary,
          .btn-secondary {
            width: 100%;
          }
        }
      }
    `,
  ],
})
export class HomeComponent {
  private readonly authService = inject(AuthService);
  private readonly router = inject(Router);

  protected readonly brand = BRAND;

  get isLoggedIn(): boolean {
    return this.authService.isAuthenticated();
  }

  get currentUsername(): string {
    return this.authService.getCurrentUserValue()?.username ?? 'Player';
  }

  navigateToLobby(): void {
    this.router.navigate(['/lobby']);
  }

  navigateToLeaderboard(): void {
    this.router.navigate(['/leaderboard']);
  }

  navigateToHistory(): void {
    this.router.navigate(['/history']);
  }

  navigateToLogin(): void {
    this.router.navigate(['/auth/login']);
  }

  navigateToRegister(): void {
    this.router.navigate(['/auth/register']);
  }

  playAsGuest(): void {
    this.router.navigate(['/lobby']);
  }
}
