import { Component, OnInit, OnDestroy, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterModule } from '@angular/router';
import { Subject, catchError, of, takeUntil } from 'rxjs';
import { AuthService } from './services/auth.service';
import { SoundService } from './services/sound.service';
import { NotificationComponent } from './shared/notification/notification.component';

@Component({
    selector: 'app-root',
    templateUrl: './app.component.html',
    styleUrls: ['./app.component.scss'],
    standalone: true,
    imports: [CommonModule, RouterModule, NotificationComponent]
})
export class AppComponent implements OnInit, OnDestroy {
  private soundService = inject(SoundService);
  private auth = inject(AuthService);
  private destroy$ = new Subject<void>();

  title = 'TruHoldem';
  soundEnabled = true;

  /** The signed-in account's name, or null when nobody is signed in. */
  readonly username = signal<string | null>(null);

  ngOnInit(): void {
    this.soundService.settings$.pipe(
      takeUntil(this.destroy$)
    ).subscribe(settings => {
      this.soundEnabled = settings.enabled;
    });

    this.auth.currentUser$.pipe(
      takeUntil(this.destroy$)
    ).subscribe(user => this.username.set(user?.username ?? null));
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  toggleSound(): void {
    this.soundService.toggleSound();
    this.soundService.playClick();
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
    this.auth.logout()
      .pipe(catchError(() => of(null)), takeUntil(this.destroy$))
      .subscribe();
  }
}
