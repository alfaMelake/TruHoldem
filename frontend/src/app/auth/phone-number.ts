import { AbstractControl, ValidationErrors } from '@angular/forms';

/** How people space a number out, and the invisible marks a contact list copies along with one. */
const SEPARATORS = /[\s().\-\u2010-\u2015\u200B-\u200F\u202A-\u202E\u2060\uFEFF]/g;

/** An Ethiopian mobile (09... or 07...), with or without its country code and leading zero. */
const ETHIOPIAN = /^(?:\+?251)?0?([79]\d{8})$/;

const INTERNATIONAL = /^\+[1-9]\d{7,14}$/;

/**
 * A phone number as the server keeps it (`+251911234567`), from however it was typed, or
 * null if it is not one. A number without a country code is taken to be an Ethiopian
 * mobile. The server reads numbers the same way (PhoneNumber.java) and has the last word;
 * this is so a mistyped one is caught before it is sent.
 */
export function parsePhoneNumber(typed: string | null | undefined): string | null {
  const number = (typed ?? '').replace(SEPARATORS, '').replace(/^00/, '+');
  const ethiopian = ETHIOPIAN.exec(number);
  if (ethiopian) return `+251${ethiopian[1]}`;
  return INTERNATIONAL.test(number) && !number.startsWith('+251') ? number : null;
}

/** Whether a field holds a phone number. An empty one is for `Validators.required` to refuse. */
export function phoneNumberValidator(control: AbstractControl<string | null>): ValidationErrors | null {
  const typed = control.value?.trim();
  return !typed || parsePhoneNumber(typed) ? null : { phoneNumber: true };
}
