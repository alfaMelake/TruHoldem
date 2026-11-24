import { Component, OnInit, EventEmitter, Output, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { BRAND } from '../shared/brand';
import { BrandLogoComponent } from '../shared/brand-logo/brand-logo.component';
import { IconComponent } from '../shared/icon/icon.component';
import { FormBuilder, FormGroup, Validators, ReactiveFormsModule } from '@angular/forms';
import { Router, RouterModule } from '@angular/router';
import { AuthService, LoginRequest } from '../services/auth.service';
import { ErrorHandlerService } from '../services/error-handler.service';
import { parsePhoneNumber, phoneNumberValidator } from './phone-number';

@Component({
  selector: 'app-login',
  standalone: true,
  imports: [CommonModule, ReactiveFormsModule, RouterModule, BrandLogoComponent, IconComponent],
  templateUrl: './login.component.html',
  styleUrls: ['./auth.component.scss']
})
export class LoginComponent implements OnInit {
  @Output() switchMode = new EventEmitter<string>();

  private fb = inject(FormBuilder);
  private authService = inject(AuthService);
  private errorHandler = inject(ErrorHandlerService);
  private router = inject(Router);

  protected readonly brand = BRAND;

  loginForm: FormGroup;
  isLoading = false;
  showPassword = false;

  /** "Forgot password?" was pressed. There is no way to reset one yet, and it says so. */
  resetAsked = false;

  constructor() {
    this.loginForm = this.fb.group({
      phoneNumber: ['', [Validators.required, phoneNumberValidator]],
      password: ['', [Validators.required, Validators.minLength(6)]],
      rememberMe: [false]
    });
  }

  ngOnInit(): void {
    if (this.authService.isAuthenticated()) {
      this.router.navigate(['/game']);
    }
  }

  onLogin(): void {
    if (this.loginForm.invalid) {
      this.markFormGroupTouched();
      return;
    }

    this.isLoading = true;
    const loginRequest: LoginRequest = {
      phoneNumber: parsePhoneNumber(this.loginForm.value.phoneNumber) ?? this.loginForm.value.phoneNumber,
      password: this.loginForm.value.password
    };

    this.authService.login(loginRequest).subscribe({
      next: (response) => {
        this.isLoading = false;
        this.errorHandler.addSuccess('Login successful!', `Welcome back, ${response.username}!`);
        this.router.navigate(['/game']);
      },
      error: (error) => {
        this.isLoading = false;
        this.errorHandler.handleHttpError(error);


        this.loginForm.patchValue({ password: '' });
      }
    });
  }

  togglePassword(): void {
    this.showPassword = !this.showPassword;
  }

  switchToRegister(): void {
    this.switchMode.emit('register');
  }

  private markFormGroupTouched(): void {
    Object.keys(this.loginForm.controls).forEach(key => {
      const control = this.loginForm.get(key);
      if (control) {
        control.markAsTouched();
      }
    });
  }
}
