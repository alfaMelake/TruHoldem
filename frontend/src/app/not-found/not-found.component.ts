import { Component } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterModule } from '@angular/router';
import { IconComponent } from '../shared/icon/icon.component';

@Component({
  selector: 'app-not-found',
  standalone: true,
  imports: [CommonModule, RouterModule, IconComponent],
  template: `
    <div class="not-found" data-cy="not-found-page">
      <div class="error-content" data-cy="error-content">
        <div class="error-art" data-cy="error-icon" aria-hidden="true">
          <app-icon name="cards" [size]="64" [strokeWidth]="1" />
        </div>
        <p class="error-code" data-cy="error-code">404</p>
        <h1 class="error-title" data-cy="error-title">Page not found</h1>
        <p class="error-message" data-cy="error-message">
          This page does not exist. It may have been moved, or the link may be wrong.
        </p>

        <div class="action-buttons" data-cy="action-buttons">
          <a routerLink="/tables" class="btn-primary" data-cy="start-game-btn">Go to the poker room</a>
          <a routerLink="/" class="btn-secondary" data-cy="go-home-btn">Back home</a>
        </div>
      </div>
    </div>
  `,

  styles: [`
    :host { display: block; }

    .not-found {
      display: flex;
      align-items: center;
      justify-content: center;
      min-height: calc(100vh - var(--header-height));
      padding: var(--space-8) var(--space-4);
    }

    .error-content {
      display: flex;
      flex-direction: column;
      align-items: center;
      text-align: center;
    }

    .error-art {
      display: grid;
      place-items: center;
      width: 96px;
      height: 96px;
      margin-bottom: var(--space-5);
      background: var(--bg-surface);
      border: 1px solid var(--border-subtle);
      border-radius: var(--radius-xl);
      color: var(--text-faint);
    }

    .error-code {
      color: var(--accent);
      font-family: var(--font-numeric);
      font-size: var(--text-sm);
      font-weight: var(--weight-bold);
      letter-spacing: 0.2em;
    }

    .error-title {
      margin-top: var(--space-2);
      font-size: var(--text-2xl);
      font-weight: var(--weight-bold);
      letter-spacing: -0.02em;
    }

    .error-message {
      margin-top: var(--space-3);
      max-width: 42ch;
      color: var(--text-muted);
      font-size: var(--text-md);
    }

    .action-buttons {
      display: flex;
      flex-wrap: wrap;
      justify-content: center;
      gap: var(--space-3);
      margin-top: var(--space-6);
    }

    @media (width <= 560px) {
      .not-found { min-height: calc(100vh - var(--header-height-mobile)); }
      .action-buttons { width: 100%; flex-direction: column; }
      .action-buttons a { width: 100%; }
    }
  `]
})
export class NotFoundComponent {}
