import { HttpInterceptorFn } from '@angular/common/http';

import { adminPreviewInterceptor } from './admin-preview/admin-preview.interceptor';
import { tournamentPreviewInterceptor } from './tournament-preview/preview.interceptor';

/**
 * The previews' sample-data interceptors: the tournament table at /dev/tournament-table and
 * the admin dashboard at /dev/admin. Development builds only: a production build swaps this
 * file for dev-interceptors.prod.ts (see angular.json), so none of it ships.
 */
export const DEV_INTERCEPTORS: HttpInterceptorFn[] = [tournamentPreviewInterceptor, adminPreviewInterceptor];
