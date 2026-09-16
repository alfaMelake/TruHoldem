import { Component, OnInit, OnDestroy, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterModule } from '@angular/router';
import { Subject } from 'rxjs';
import { takeUntil } from 'rxjs/operators';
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
  private destroy$ = new Subject<void>();

  title = 'TruHoldem';
  soundEnabled = true;

  ngOnInit(): void {
    this.soundService.settings$.pipe(
      takeUntil(this.destroy$)
    ).subscribe(settings => {
      this.soundEnabled = settings.enabled;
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
}
