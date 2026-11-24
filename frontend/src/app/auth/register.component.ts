import { Component, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { BRAND } from '../shared/brand';
import { BrandLogoComponent } from '../shared/brand-logo/brand-logo.component';
import { IconComponent } from '../shared/icon/icon.component';
import { FormBuilder, FormGroup, Validators, ReactiveFormsModule } from '@angular/forms';
import { Router, RouterModule } from '@angular/router';
import { AuthService, RegisterRequest } from '../services/auth.service';
import { ErrorHandlerService } from '../services/error-handler.service';
import { parsePhoneNumber, phoneNumberValidator } from './phone-number';

@Component({
  selector: 'app-register',
  standalone: true,
  imports: [CommonModule, ReactiveFormsModule, RouterModule, BrandLogoComponent, IconComponent],
  template: `
    <div class="auth-container" data-cy="register-page">
      <div class="auth-card" data-cy="register-card">
        <div class="auth-header" data-cy="register-header">
          <h1 class="auth-title" data-cy="register-title">
            <app-brand-logo class="auth-logo" [alt]="brand.name" />
          </h1>
          <p class="auth-subtitle" data-cy="register-subtitle">Create your account</p>
        </div>

        <form [formGroup]="registerForm" (ngSubmit)="onRegister()" class="auth-form" data-cy="register-form">
          <!-- The phone number comes just before the password because a password manager
               saves that pair, and it is the pair that signs in. -->
          <div class="form-group" data-cy="username-group">
            <label for="username" class="form-label">Username <span class="required">*</span></label>
            <input
              type="text"
              id="username"
              formControlName="username"
              class="form-input"
              placeholder="pokerpro123"
              [class.error]="isFieldInvalid('username')"
              data-cy="username-input"
              autocomplete="nickname">
            @if (isFieldInvalid('username')) {
              <div class="error-message" data-cy="username-error" role="alert">
                @if (registerForm.get('username')?.errors?.['required']) {
                  Username is required
                } @else if (registerForm.get('username')?.errors?.['minlength']) {
                  Username must be at least 3 characters
                } @else if (registerForm.get('username')?.errors?.['maxlength']) {
                  Username must be at most 50 characters
                } @else if (registerForm.get('username')?.errors?.['pattern']) {
                  Username can only contain letters, numbers, and underscores
                }
              </div>
            }
          </div>

          <div class="form-group" data-cy="phone-group">
            <label for="phoneNumber" class="form-label">Phone number <span class="required">*</span></label>
            <input
              type="tel"
              id="phoneNumber"
              formControlName="phoneNumber"
              class="form-input"
              placeholder="0911 234 567"
              inputmode="tel"
              [class.error]="isFieldInvalid('phoneNumber')"
              data-cy="phone-input"
              autocomplete="tel">
            @if (isFieldInvalid('phoneNumber')) {
              <div class="error-message" data-cy="phone-error" role="alert">
                @if (registerForm.get('phoneNumber')?.errors?.['required']) {
                  Phone number is required
                } @else {
                  Enter a valid phone number, such as 0911 234 567
                }
              </div>
            }
          </div>

          <div class="form-group" data-cy="password-group">
            <label for="password" class="form-label">Password <span class="required">*</span></label>
            <div class="input-group">
              <input
                [type]="showPassword ? 'text' : 'password'"
                id="password"
                formControlName="password"
                class="form-input"
                placeholder="Min. 8 characters"
                [class.error]="isFieldInvalid('password')"
                data-cy="password-input"
                autocomplete="new-password">
              <button
                type="button"
                class="password-toggle"
                (click)="togglePassword()"
                data-cy="toggle-password-btn"
                [attr.aria-label]="showPassword ? 'Hide password' : 'Show password'">
                <app-icon [name]="showPassword ? 'eye-off' : 'eye'" [size]="16" />
              </button>
            </div>
            @if (isFieldInvalid('password')) {
              <div class="error-message" data-cy="password-error" role="alert">
                @if (registerForm.get('password')?.errors?.['required']) {
                  Password is required
                } @else if (registerForm.get('password')?.errors?.['minlength']) {
                  Password must be at least 8 characters
                } @else if (registerForm.get('password')?.errors?.['maxlength']) {
                  Password must be at most 100 characters
                }
              </div>
            }
            <div class="password-strength" *ngIf="registerForm.get('password')?.value">
              <div class="strength-bar" [class]="getPasswordStrength()"></div>
              <span class="strength-text">{{ getPasswordStrengthText() }}</span>
            </div>
          </div>

          <p class="terms-note" data-cy="terms-note">
            By creating an account you agree to the Terms of Service and Privacy Policy.
          </p>

          <button
            type="submit"
            class="auth-button primary"
            [disabled]="registerForm.invalid || isLoading"
            data-cy="register-submit-btn">
            @if (isLoading) {
              <span class="loading-spinner" data-cy="register-loading"></span> Creating Account...
            } @else {
              Create Account
            }
          </button>
        </form>

        <div class="auth-footer" data-cy="register-footer">
          <p class="auth-link-text">
            Already have an account?
            <a routerLink="/auth/login" class="auth-link-button" data-cy="switch-to-login-btn">Sign in</a>
          </p>
        </div>
      </div>
    </div>
  `,
  styleUrls: ['./auth.component.scss']
})
export class RegisterComponent {
  private readonly fb = inject(FormBuilder);
  private readonly authService = inject(AuthService);
  private readonly errorHandler = inject(ErrorHandlerService);
  private readonly router = inject(Router);

  protected readonly brand = BRAND;

  registerForm: FormGroup;
  isLoading = false;
  showPassword = false;

  constructor() {
    this.registerForm = this.fb.group({
      username: ['', [
        Validators.required, Validators.minLength(3), Validators.maxLength(50), Validators.pattern(/^[a-zA-Z0-9_]+$/)
      ]],
      phoneNumber: ['', [Validators.required, phoneNumberValidator]],
      password: ['', [Validators.required, Validators.minLength(8), Validators.maxLength(100)]]
    });
  }

  isFieldInvalid(fieldName: string): boolean {
    const field = this.registerForm.get(fieldName);
    return !!field && field.invalid && field.touched;
  }

  togglePassword(): void {
    this.showPassword = !this.showPassword;
  }

  getPasswordStrength(): string {
    const password = this.registerForm.get('password')?.value || '';
    if (password.length < 8) return 'weak';

    let strength = 0;
    if (password.length >= 8) strength++;
    if (/[a-z]/.test(password) && /[A-Z]/.test(password)) strength++;
    if (/\d/.test(password)) strength++;
    if (/[^a-zA-Z0-9]/.test(password)) strength++;

    if (strength <= 1) return 'weak';
    if (strength === 2) return 'medium';
    return 'strong';
  }

  getPasswordStrengthText(): string {
    const strength = this.getPasswordStrength();
    switch (strength) {
      case 'weak': return 'Weak';
      case 'medium': return 'Medium';
      case 'strong': return 'Strong';
      default: return '';
    }
  }

  onRegister(): void {
    if (this.registerForm.invalid) {
      this.markAllAsTouched();
      return;
    }

    this.isLoading = true;
    const formValue = this.registerForm.value;

    const registerRequest: RegisterRequest = {
      phoneNumber: parsePhoneNumber(formValue.phoneNumber) ?? formValue.phoneNumber,
      username: formValue.username,
      password: formValue.password
    };

    this.authService.register(registerRequest).subscribe({
      next: () => {
        this.isLoading = false;
        this.errorHandler.addSuccess('Registration successful!', 'You can now log in.');
        this.router.navigate(['/auth/login']);
      },
      error: (error) => {
        this.isLoading = false;
        this.errorHandler.handleHttpError(error);
      }
    });
  }

  private markAllAsTouched(): void {
    Object.keys(this.registerForm.controls).forEach(key => {
      this.registerForm.get(key)?.markAsTouched();
    });
  }
}
