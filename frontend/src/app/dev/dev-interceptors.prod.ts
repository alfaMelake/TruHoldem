import { HttpInterceptorFn } from '@angular/common/http';

/** A production build has no previews and no sample data (see dev-interceptors.ts). */
export const DEV_INTERCEPTORS: HttpInterceptorFn[] = [];
