import { FormControl } from '@angular/forms';

import { parsePhoneNumber, phoneNumberValidator } from './phone-number';

describe('parsePhoneNumber', () => {
  // The same numbers the server's PhoneNumberTest reads, so the two agree.
  it.each([
    '0911234567', '911234567', '251911234567', '+251911234567', '00251911234567',
    '0911 234 567', ' 0911-23-45-67 ', '(0911) 234.567', '+251 911 234 567', '+251 0911 234 567',
    '+251\u00A0911\u00A0234\u00A0567', '\u202A+251 911 234 567\u202C', '0911\u2013234\u2013567',
  ])('reads %j as one Ethiopian mobile', typed => {
    expect(parsePhoneNumber(typed)).toBe('+251911234567');
  });

  it('reads both Ethiopian mobile networks', () => {
    expect(parsePhoneNumber('0711234567')).toBe('+251711234567');
  });

  it('reads a number from elsewhere by its country code, and not without one', () => {
    expect(parsePhoneNumber('+1 (415) 555-0123')).toBe('+14155550123');
    expect(parsePhoneNumber('0044 7911 123456')).toBe('+447911123456');
    expect(parsePhoneNumber('4155550123')).toBeNull();
  });

  it.each([
    null, undefined, '', '   ', 'abebe', 'abebe@example.com', '091123456', '09112345678', '0811234567',
    '0115517700', '+25191123456', '+2519112345678', '+251115517700', '+', '+0911234567',
    '+1234567890123456', '0911234567 ext 2',
  ])('refuses %j', typed => {
    expect(parsePhoneNumber(typed)).toBeNull();
  });
});

describe('phoneNumberValidator', () => {
  it('passes a number, and an empty field, which is for required to refuse', () => {
    expect(phoneNumberValidator(new FormControl('0911 234 567'))).toBeNull();
    expect(phoneNumberValidator(new FormControl(''))).toBeNull();
    expect(phoneNumberValidator(new FormControl(null))).toBeNull();
  });

  it('refuses anything else', () => {
    expect(phoneNumberValidator(new FormControl('abebe'))).toEqual({ phoneNumber: true });
  });
});
