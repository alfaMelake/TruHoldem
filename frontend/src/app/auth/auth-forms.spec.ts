import { Type } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { of, throwError } from 'rxjs';

import { AuthService } from '../services/auth.service';
import { ErrorHandlerService } from '../services/error-handler.service';
import { LoginComponent } from './login.component';
import { RegisterComponent } from './register.component';

describe('signing in and up', () => {
  let auth: { isAuthenticated: jest.Mock; login: jest.Mock; register: jest.Mock };
  let errors: { addSuccess: jest.Mock; handleHttpError: jest.Mock };
  let navigate: jest.SpyInstance;
  let page: HTMLElement;

  const open = <T>(component: Type<T>): ComponentFixture<T> => {
    const fixture = TestBed.createComponent(component);
    page = fixture.nativeElement;
    fixture.detectChanges();
    return fixture;
  };

  const input = (name: string) => page.querySelector<HTMLInputElement>(`[data-cy="${name}-input"]`)!;
  const fields = () => Array.from(page.querySelectorAll<HTMLInputElement>('form input'), el => el.id || el.type);
  const submitButton = () => page.querySelector<HTMLButtonElement>('button[type="submit"]')!;
  const error = (name: string) => page.querySelector(`[data-cy="${name}-error"]`)?.textContent?.trim();

  const fill = (fixture: ComponentFixture<unknown>, values: Record<string, string>) => {
    for (const [name, value] of Object.entries(values)) {
      input(name).value = value;
      input(name).dispatchEvent(new Event('input'));
      input(name).dispatchEvent(new Event('blur'));
    }
    fixture.detectChanges();
  };

  const submit = (fixture: ComponentFixture<unknown>) => {
    page.querySelector('form')!.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
  };

  beforeEach(() => {
    auth = {
      isAuthenticated: jest.fn().mockReturnValue(false),
      login: jest.fn().mockReturnValue(of({ username: 'abebe' })),
      register: jest.fn().mockReturnValue(of({ message: 'ok' })),
    };
    errors = { addSuccess: jest.fn(), handleHttpError: jest.fn() };
    TestBed.configureTestingModule({
      imports: [LoginComponent, RegisterComponent],
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: auth },
        { provide: ErrorHandlerService, useValue: errors },
      ],
    });
    navigate = jest.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
  });

  describe('signing in', () => {
    it('asks for a phone number and a password, and offers no other way in', () => {
      open(LoginComponent);
      expect(fields()).toEqual(['phoneNumber', 'password', 'checkbox']);
      expect(input('phone').type).toBe('tel');
      expect(page.textContent).not.toMatch(/email|google|github|username/i);
    });

    it('sends the number in the one form the server keeps, however it was typed', () => {
      const fixture = open(LoginComponent);
      fill(fixture, { phone: '0911 234 567', password: 'password1' });
      submit(fixture);

      expect(auth.login).toHaveBeenCalledWith({ phoneNumber: '+251911234567', password: 'password1' });
      expect(navigate).toHaveBeenCalledWith(['/game']);
    });

    it('does not send a username in place of a number', () => {
      const fixture = open(LoginComponent);
      fill(fixture, { phone: 'abebe', password: 'password1' });
      expect(error('phone')).toContain('valid phone number');
      expect(submitButton().disabled).toBe(true);

      submit(fixture);
      expect(auth.login).not.toHaveBeenCalled();
    });

    it('says that a password cannot be reset yet, and goes nowhere', () => {
      const fixture = open(LoginComponent);
      const note = () => page.querySelector('[data-cy="forgot-password-note"]');
      expect(note()).toBeNull();

      page.querySelector<HTMLElement>('[data-cy="forgot-password-link"]')!.click();
      fixture.detectChanges();

      expect(note()!.textContent).toContain('be reset here yet');
      expect(auth.login).not.toHaveBeenCalled();
      expect(page.querySelector('a[href="#"]')).toBeNull();
    });

    it('keeps the number and clears the password when it is refused', () => {
      const refusal = { status: 401, error: { message: 'Invalid phone number or password' } };
      auth.login.mockReturnValue(throwError(() => refusal));
      const fixture = open(LoginComponent);
      fill(fixture, { phone: '0911234567', password: 'wrongpass' });
      submit(fixture);

      expect(errors.handleHttpError).toHaveBeenCalledWith(refusal);
      expect(input('phone').value).toBe('0911234567');
      expect(input('password').value).toBe('');
    });
  });

  describe('signing up', () => {
    it('asks for a phone number, a username and a password, and nothing else', () => {
      open(RegisterComponent);
      expect(fields().sort()).toEqual(['password', 'phoneNumber', 'username']);
      expect(page.querySelector('[data-cy="terms-note"]')?.textContent).toContain('Terms of Service');
      expect(page.querySelector('a[href="#"]')).toBeNull();
    });

    it('sends those three', () => {
      const fixture = open(RegisterComponent);
      expect(submitButton().disabled).toBe(true);
      fill(fixture, { username: 'abebe_b', phone: '+251 911-234-567', password: 'password1' });
      expect(submitButton().disabled).toBe(false);
      submit(fixture);

      expect(auth.register).toHaveBeenCalledWith({
        phoneNumber: '+251911234567', username: 'abebe_b', password: 'password1',
      });
      expect(navigate).toHaveBeenCalledWith(['/auth/login']);
    });

    it('says what is wrong with each', () => {
      const fixture = open(RegisterComponent);
      fill(fixture, { username: 'a b', phone: '12345', password: 'short' });
      expect(error('username')).toContain('letters, numbers, and underscores');
      expect(error('phone')).toContain('valid phone number');
      expect(error('password')).toContain('at least 8');

      fill(fixture, { username: '', phone: '', password: '' });
      expect(error('username')).toContain('required');
      expect(error('phone')).toContain('required');
      expect(error('password')).toContain('required');
      submit(fixture);
      expect(auth.register).not.toHaveBeenCalled();
    });

    it('shows why the server refused, and stays', () => {
      const refusal = { status: 409, error: { message: 'This phone number is already registered' } };
      auth.register.mockReturnValue(throwError(() => refusal));
      const fixture = open(RegisterComponent);
      fill(fixture, { username: 'abebe_b', phone: '0911234567', password: 'password1' });
      submit(fixture);

      expect(errors.handleHttpError).toHaveBeenCalledWith(refusal);
      expect(navigate).not.toHaveBeenCalled();
      expect(input('phone').value).toBe('0911234567');
    });
  });
});
