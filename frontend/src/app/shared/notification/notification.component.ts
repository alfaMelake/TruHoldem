import { Component, OnInit, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { Observable } from 'rxjs';
import { trigger, style, transition, animate } from '@angular/animations';
import { ErrorHandlerService, AppError } from '../../services/error-handler.service';
import { IconComponent, IconName } from '../icon/icon.component';

@Component({
  selector: 'app-notification',
  standalone: true,
  imports: [CommonModule, IconComponent],
  templateUrl: './notification.component.html',
  styleUrls: ['./notification.component.scss'],
  animations: [
    trigger('slideInOut', [
      transition(':enter', [
        style({ 
          transform: 'translateX(100%)', 
          opacity: 0,
          height: '0',
          marginBottom: '0',
          padding: '0'
        }),
        animate('300ms ease-out', style({ 
          transform: 'translateX(0)', 
          opacity: 1,
          height: '*',
          marginBottom: '*',
          padding: '*'
        }))
      ]),
      transition(':leave', [
        style({ 
          transform: 'translateX(0)', 
          opacity: 1 
        }),
        animate('250ms ease-in', style({ 
          transform: 'translateX(100%)', 
          opacity: 0,
          height: '0',
          marginBottom: '0',
          padding: '0'
        }))
      ])
    ])
  ]
})
export class NotificationComponent implements OnInit {
  private errorHandler = inject(ErrorHandlerService);
  
  errors$: Observable<AppError[]>;

  // Font Awesome class names used to live here, but the project has never had
  // Font Awesome installed, so every notification rendered with a blank icon.
  private iconMap: Record<string, IconName> = {
    'error': 'error',
    'warning': 'warning',
    'info': 'info',
    'success': 'success'
  };

  private autoDismissTimeMap: Record<string, number> = {
    'error': 0, 
    'warning': 0, 
    'info': 5000, 
    'success': 3000 
  };

  constructor() {
    this.errors$ = this.errorHandler.errors$;
  }

  ngOnInit(): void {
    
    this.errors$ = this.errorHandler.errors$;
  }

  dismissError(errorId: string): void {
    this.errorHandler.dismissError(errorId);
  }

  getIconClass(type: string): IconName {
    return this.iconMap[type] || 'info';
  }

  getAutoDismissTime(type: string): number {
    return this.autoDismissTimeMap[type] || 0;
  }

  trackByErrorId(index: number, error: AppError): string {
    return error.id;
  }
}
