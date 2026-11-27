import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService } from '../services/auth.service';
import { isAdminPreview } from '../dev/admin-preview/admin-preview-mode';


export const authGuard: CanActivateFn = () => {
  const authService = inject(AuthService);
  const router = inject(Router);

  if (authService.isAuthenticated()) {
    return true;
  }

  
  return router.createUrlTree(['/auth/login']);
};


export const adminGuard: CanActivateFn = () => {
  const authService = inject(AuthService);
  const router = inject(Router);

  // The admin dashboard's preview, with sample data and no server: development builds
  // only, and only in the tab that turned it on at /dev/admin.
  if (isAdminPreview()) {
    return true;
  }

  if (authService.isAuthenticated() && authService.isAdmin()) {
    return true;
  }

  if (!authService.isAuthenticated()) {
    return router.createUrlTree(['/auth/login']);
  }

  
  return router.createUrlTree(['/']);
};
