import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { BehaviorSubject, Observable, ReplaySubject, defer, fromEvent, throwError, timer } from 'rxjs';
import { catchError, filter, finalize, share, tap } from 'rxjs/operators';
import { Router } from '@angular/router';
import { environment } from '../../environments/environment';
import { ownErrors } from '../interceptors/own-errors';
import { ErrorHandlerService } from './error-handler.service';

export interface User {
  id: string;
  username: string;
  /** Only ever your own: no other player is shown it. */
  phoneNumber?: string;
  firstName: string;
  lastName: string;
  roles: string[];
  totalGamesPlayed: number;
  totalWinnings: number;
}

export interface LoginRequest {
  phoneNumber: string;
  password: string;
}

export interface RegisterRequest {
  phoneNumber: string;
  username: string;
  password: string;
}

export interface AuthResponse {
  accessToken: string;
  refreshToken: string;
  tokenType: string;
  expiresIn: number;
  username: string;
  roles: string[];
}

@Injectable({
  providedIn: 'root'
})
export class AuthService {
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);
  private readonly messages = inject(ErrorHandlerService);

  private readonly API_URL = `${environment.apiUrl}/auth`;
  private readonly TOKEN_KEY = 'access_token';
  private readonly REFRESH_TOKEN_KEY = 'refresh_token';
  private readonly USER_KEY = 'user';

  private currentUserSubject = new BehaviorSubject<User | null>(null);
  public currentUser$ = this.currentUserSubject.asObservable();

  private isAuthenticatedSubject = new BehaviorSubject<boolean>(false);
  public isAuthenticated$ = this.isAuthenticatedSubject.asObservable();

  /** The renewal under way, which every request that wants one waits for. */
  private renewing: Observable<AuthResponse> | null = null;

  constructor() {
    this.initializeAuthState();
    this.startTokenRefreshTimer();

    // Signed out in another tab: this one has no sign-in left either.
    fromEvent<StorageEvent>(window, 'storage')
      .pipe(filter(event => event.key === this.TOKEN_KEY && !event.newValue && this.isAuthenticatedSubject.value))
      .subscribe(() => this.handleLogout());
  }

  private initializeAuthState(): void {
    const token = this.getToken();
    const user = this.getStoredUser();

    if (token && user) {
      this.currentUserSubject.next(user);
      this.isAuthenticatedSubject.next(true);
    }
  }

  login(credentials: LoginRequest): Observable<AuthResponse> {
    return this.http.post<AuthResponse>(`${this.API_URL}/login`, credentials, ownErrors())
      .pipe(
        tap(response => {
          this.handleAuthResponse(response);
        })
      );
  }

  register(userData: RegisterRequest): Observable<{ message: string }> {
    return this.http.post<{ message: string }>(`${this.API_URL}/register`, userData, ownErrors());
  }

  /**
   * Signs out: here at once, and then on the server, which is told which of the account's
   * devices this was. Being signed out does not wait for an answer.
   */
  logout(): Observable<{ message: string }> {
    return defer(() => {
      const refreshToken = this.getRefreshToken();
      const answer = new ReplaySubject<{ message: string }>(1);
      this.http.post<{ message: string }>(`${this.API_URL}/logout`, refreshToken ? { refreshToken } : {}, ownErrors())
        .subscribe(answer);
      // The request has taken the token with it by now.
      this.handleLogout();
      return answer;
    });
  }

  /**
   * Renews the sign-in. Wanted by several requests at once, it is done once for them all.
   *
   * <p>Only the server's refusal ends the session. Not being able to reach it -- a phone
   * between networks, a server still starting -- says nothing about the sign-in, and
   * signing the player out over it would cost them their seat.
   */
  refreshToken(): Observable<AuthResponse> {
    const refreshToken = this.getRefreshToken();

    if (!refreshToken) {
      this.endSession();
      return throwError(() => new Error('No refresh token available'));
    }

    this.renewing ??= this.http.post<AuthResponse>(`${this.API_URL}/refresh`, { refreshToken }, ownErrors())
      .pipe(
        tap(response => {
          this.handleAuthResponse(response);
        }),
        catchError(error => {
          // Signed in afresh meanwhile, it is the old sign-in that has been refused.
          if ([400, 401, 403].includes(error.status) && this.getRefreshToken() === refreshToken) {
            this.endSession();
          }
          return throwError(() => error);
        }),
        finalize(() => (this.renewing = null)),
        share()
      );
    return this.renewing;
  }

  /** The sign-in has run out, so anything sent with it is refused until it is renewed. */
  tokenExpired(): boolean {
    const payload = this.getToken()?.split('.')[1];
    if (!payload) return false;
    try {
      const { exp } = JSON.parse(atob(payload.replace(/-/g, '+').replace(/_/g, '/'))) as { exp?: number };
      return exp !== undefined && exp * 1000 <= Date.now();
    } catch {
      return false;
    }
  }

  changePassword(currentPassword: string, newPassword: string): Observable<{ message: string }> {
    const body = { currentPassword, newPassword };
    return this.http.post<{ message: string }>(`${this.API_URL}/change-password`, body, ownErrors());
  }

  getCurrentUser(): Observable<User> {
    return this.http.get<User>(`${environment.apiUrl}/v1/users/profile`, ownErrors())
      .pipe(
        tap(user => {
          this.currentUserSubject.next(user);
          this.storeUser(user);
        })
      );
  }

  private handleAuthResponse(response: AuthResponse): void {
    this.storeToken(response.accessToken);
    this.storeRefreshToken(response.refreshToken);
    
    // A sign-in renewed is the same player's: what is known of them stands until it is
    // read again.
    const known = this.currentUserSubject.value;
    const user: User = known?.username === response.username
      ? { ...known, roles: response.roles }
      : {
          id: '',
          username: response.username,
          firstName: '',
          lastName: '',
          roles: response.roles,
          totalGamesPlayed: 0,
          totalWinnings: 0
        };

    this.storeUser(user);
    this.currentUserSubject.next(user);
    this.isAuthenticatedSubject.next(true);

    // Signed in either way; the rest of the profile can be read another time.
    this.getCurrentUser().subscribe({ error: () => undefined });
  }

  /** The server will not have this sign-in any more. */
  private endSession(): void {
    if (!this.getToken()) return;
    this.messages.addInfo('Your session has ended. Please sign in again.');
    this.handleLogout();
  }

  private handleLogout(): void {
    this.clearStorage();
    this.currentUserSubject.next(null);
    this.isAuthenticatedSubject.next(false);
    this.router.navigate(['/login']);
  }

  private startTokenRefreshTimer(): void {
    
    timer(0, 50 * 60 * 1000).subscribe(() => {
      if (this.isAuthenticated()) {
        this.refreshToken().subscribe({ error: () => undefined });
      }
    });
  }

  getToken(): string | null {
    return localStorage.getItem(this.TOKEN_KEY);
  }

  private storeToken(token: string): void {
    localStorage.setItem(this.TOKEN_KEY, token);
  }

  private getRefreshToken(): string | null {
    return localStorage.getItem(this.REFRESH_TOKEN_KEY);
  }

  private storeRefreshToken(token: string): void {
    localStorage.setItem(this.REFRESH_TOKEN_KEY, token);
  }

  private getStoredUser(): User | null {
    const userStr = localStorage.getItem(this.USER_KEY);
    if (!userStr) return null;
    try {
      return JSON.parse(userStr);
    } catch {
      localStorage.removeItem(this.USER_KEY);
      return null;
    }
  }

  private storeUser(user: User): void {
    localStorage.setItem(this.USER_KEY, JSON.stringify(user));
  }

  private clearStorage(): void {
    localStorage.removeItem(this.TOKEN_KEY);
    localStorage.removeItem(this.REFRESH_TOKEN_KEY);
    localStorage.removeItem(this.USER_KEY);
  }

  
  isAuthenticated(): boolean {
    return !!this.getToken();
  }

  getCurrentUserValue(): User | null {
    return this.currentUserSubject.value;
  }

  hasRole(role: string): boolean {
    const user = this.getCurrentUserValue();
    return user ? user.roles.includes(role) : false;
  }

  isAdmin(): boolean {
    return this.hasRole('ADMIN');
  }
}
