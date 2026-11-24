import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';

import { AuthService } from '../services/auth.service';
import { ErrorHandlerService } from '../services/error-handler.service';
import { authInterceptor } from './auth.interceptor';
import { ownErrors } from './own-errors';

describe('authInterceptor', () => {
  let http: HttpClient;
  let server: HttpTestingController;
  let navigate: jest.Mock;

  const answer = { accessToken: 'new', refreshToken: 'refresh', tokenType: 'Bearer', expiresIn: 1, username: 'abebe', roles: [] };
  const refused = { status: 401, statusText: 'Unauthorized' };
  const messages = () => TestBed.inject(ErrorHandlerService).getCurrentErrors().map(m => m.message);

  beforeEach(() => {
    jest.spyOn(console, 'error').mockImplementation(() => undefined);
    jest.spyOn(console, 'info').mockImplementation(() => undefined);
    localStorage.clear();
    navigate = jest.fn().mockResolvedValue(true);
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
        { provide: Router, useValue: { navigate } },
      ],
    });
    http = TestBed.inject(HttpClient);
    server = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    server.verify();
    localStorage.clear();
    jest.restoreAllMocks();
  });

  function signIn(): void {
    localStorage.setItem('access_token', 'old');
    localStorage.setItem('refresh_token', 'refresh');
  }

  it('sends the sign-in with every request', () => {
    signIn();
    http.get('/api/x').subscribe();
    expect(server.expectOne('/api/x').request.headers.get('Authorization')).toBe('Bearer old');
  });

  it('renews a sign-in that has run out, once for everything waiting on it, and sends each again', () => {
    signIn();
    const got = jest.fn();
    http.get('/api/a').subscribe(got);
    http.get('/api/b').subscribe(got);
    server.expectOne('/api/a').flush(null, refused);
    server.expectOne('/api/b').flush(null, refused);

    server.expectOne('/api/auth/refresh').flush(answer);
    server.expectOne('/api/v1/users/profile').flush({ username: 'abebe' });

    for (const url of ['/api/a', '/api/b']) {
      const again = server.expectOne(url);
      expect(again.request.headers.get('Authorization')).toBe('Bearer new');
      again.flush('ok');
    }
    expect(got).toHaveBeenCalledTimes(2);
    expect(messages()).toEqual([]);
  });

  it('fails everything waiting, rather than leaving it to wait, when the session is over -- and says so once', () => {
    signIn();
    const failed = jest.fn();
    http.get('/api/a').subscribe({ error: failed });
    http.get('/api/b').subscribe({ error: failed });
    server.expectOne('/api/a').flush(null, refused);
    server.expectOne('/api/b').flush(null, refused);
    server.expectOne('/api/auth/refresh').flush(null, { status: 403, statusText: 'Forbidden' });

    expect(failed).toHaveBeenCalledTimes(2);
    expect(failed.mock.calls.map(([error]) => error.status)).toEqual([401, 401]);
    expect(messages()).toEqual(['Your session has ended. Please sign in again.']);
    expect(navigate).toHaveBeenCalledWith(['/login']);
  });

  it('asks once to sign out, whatever the answer', () => {
    signIn();
    TestBed.inject(AuthService).logout().subscribe({ error: () => undefined });
    const request = server.expectOne('/api/auth/logout');
    expect(request.request.headers.get('Authorization')).toBe('Bearer old');
    request.flush(null, refused);

    server.expectNone('/api/auth/logout');
    server.expectNone('/api/auth/refresh');
    expect(localStorage.getItem('access_token')).toBeNull();
    expect(messages()).toEqual([]);
  });

  it('does not try again what is refused with nobody signed in, nor make a message of it', () => {
    const failed = jest.fn();
    http.get('/api/a').subscribe({ error: failed });
    server.expectOne('/api/a').flush(null, refused);

    expect(failed).toHaveBeenCalledTimes(1);
    expect(messages()).toEqual([]);
    expect(navigate).not.toHaveBeenCalled();
  });

  it('gives up after one renewal', () => {
    signIn();
    const failed = jest.fn();
    http.get('/api/a').subscribe({ error: failed });
    server.expectOne('/api/a').flush(null, refused);
    server.expectOne('/api/auth/refresh').flush(answer);
    server.expectOne('/api/v1/users/profile').flush({ username: 'abebe' });
    server.expectOne('/api/a').flush(null, refused);

    expect(failed).toHaveBeenCalledTimes(1);
    server.expectNone('/api/auth/refresh');
  });

  it('makes a message of a failure, once however often it comes, unless the caller has one of its own', () => {
    const fail = (options = {}) => {
      http.get('/api/a', options).subscribe({ error: () => undefined });
      server.expectOne('/api/a').flush(null, { status: 403, statusText: 'Forbidden' });
    };
    fail(ownErrors());
    expect(messages()).toEqual([]);

    fail();
    fail();
    expect(messages()).toEqual(['Access Denied']);
  });

  it('puts a failure in the server\'s words, or in plain ones', () => {
    const fail = (status: number, body: object | null) => {
      http.get('/api/a').subscribe({ error: () => undefined });
      server.expectOne('/api/a').flush(body, { status, statusText: 'x' });
    };
    fail(429, { message: 'Too many attempts. Try again in 12 seconds.' });
    fail(502, null);
    http.get('/api/a').subscribe({ error: () => undefined });
    server.expectOne('/api/a').error(new ProgressEvent('error'));

    expect(messages()).toEqual([
      'The server could not be reached. Check your connection.',
      'Something went wrong. Please try again.',
      'Too many attempts. Try again in 12 seconds.',
    ]);
  });
});
